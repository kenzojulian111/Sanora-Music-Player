package com.sonora.ytm

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.sonora.data.Track
import java.util.Locale

/** One playable YouTube Music item (a catalogue song or a music video). */
data class YtmSong(
    val videoId: String,
    val title: String,
    val artist: String,
    val album: String = "",
    val durationMs: Long = 0,
    val artworkUrl: String? = null,
    /** Normalised music video type: "ATV" (official audio), "OMV" (music video), "PODCAST_EPISODE", … */
    val videoType: String = "ATV",
    val isVideo: Boolean = false,
    val isExplicit: Boolean = false,
) {
    fun toTrack(): Track = Track(
        id = "ytm:$videoId",
        uri = "ytm://watch/$videoId",
        title = title,
        artist = artist,
        album = album,
        durationMs = durationMs,
        mimeType = null,
        artworkUri = artworkUrl,
        videoUri = if (isVideo || videoType == "OMV" || videoType == "MUSIC_VIDEO_TYPE_OMV") "ytm://watch/$videoId" else null,
    )

    val isAudioTrack: Boolean get() = !isVideo && (videoType == "ATV" || videoType == "MUSIC_VIDEO_TYPE_ATV")
    internal val hasArtist: Boolean get() = artist.isArtistName()
}

private fun String.isArtistName() = isNotBlank() && !trim().equals(YtmParser.UNKNOWN_ARTIST, ignoreCase = true)

/** A playable card or a browsable card (album/playlist/artist) on a shelf. */
data class YtmShelfItem(
    val title: String,
    val subtitle: String = "",
    val artworkUrl: String? = null,
    val videoId: String? = null,
    val browseId: String? = null,
    val isVideo: Boolean = false,
) {
    fun toTrack(): Track? = videoId?.let {
        YtmSong(it, title, YtmParser.artistFromSubtitle(subtitle), artworkUrl = artworkUrl, isVideo = isVideo).toTrack()
    }
}

data class YtmHomeSection(
    val title: String,
    val strapline: String = "",
    val items: List<YtmShelfItem>,
)

data class YtmPlaylistPage(val songs: List<YtmSong>, val continuation: String?)

/** One mood/genre category button on the Explore page. */
data class YtmMoodItem(
    val label: String,
    val browseId: String,
    val params: String? = null,
    /** ARGB `leftStripeColor` as a signed long, when the button carries one. */
    val stripeColor: Long? = null,
    /** Cover of the category's first shelf item, fetched lazily for the tile artwork. */
    val artworkUrl: String? = null,
)

data class YtmMoodSection(val title: String, val items: List<YtmMoodItem>)

data class YtmChannel(
    val name: String,
    val subtitle: String = "",
    val artworkUrl: String? = null,
    val pageId: String?,
    val dataSyncId: String?,
    val activeOnWeb: Boolean = false,
    val handle: String = "",
)

data class YtmAccount(
    val name: String, val email: String = "", val artworkUrl: String? = null, val handle: String = "",
)

/**
 * Parses Innertube responses into SONORA models. Renderers are walked rather
 * than read off one fixed path wherever YouTube addresses them by shape, so a
 * shelf moving house does not empty a page; paths that are contractual
 * (continuations) are still read exactly.
 */
object YtmParser {

    // ---- Search / generic song rows ----------------------------------------

    internal const val UNKNOWN_ARTIST = "Unknown artist"

    /** Keep ALL order and row details. A filtered row can add collaborators to a card credit. */
    internal fun mergeSongs(songs: List<YtmSong>): List<YtmSong> {
        val unique = linkedMapOf<String, YtmSong>()
        for (song in songs) {
            val first = unique.putIfAbsent(song.videoId, song) ?: continue
            if (!song.hasArtist || first.artist == song.artist) continue
            if (!first.hasArtist || song.artist.startsWith("${first.artist}, ") || song.artist.startsWith("${first.artist} & ")) {
                unique[song.videoId] = first.copy(artist = song.artist)
            }
        }
        return unique.values.toList()
    }

    fun songsDeep(root: JsonElement): List<YtmSong> {
        val out = mutableListOf<YtmSong>()
        fun walk(node: JsonElement, artist: String? = null) {
            when (node) {
                is JsonObject -> {
                    parseResponsiveListItem(node.o("musicResponsiveListItemRenderer"), artist)?.let(out::add)
                    for ((key, value) in node.entrySet()) {
                        if (key == "musicCardShelfRenderer" && value is JsonObject) {
                            // Artist top hits omit the artist in their child rows ("Song • 3:45").
                            // Never inherit a song/album card title or leak it to a sibling shelf.
                            val title = value.o("title")
                            val owner = title.a("runs")?.firstNotNullOfOrNull { it.browse() }
                                ?: value.o("onTap").o("browseEndpoint")
                            val cardArtist = title.runs().trim().takeIf { owner.isArtist() && it.isArtistName() }
                            for ((field, child) in value.entrySet()) {
                                walk(child, if (field == "contents") cardArtist else null)
                            }
                        } else walk(value, artist)
                    }
                }
                is JsonArray -> node.forEach { walk(it, artist) }
                else -> Unit
            }
        }
        walk(root)
        return mergeSongs(out)
    }

    private fun JsonElement?.browse() = this.o("navigationEndpoint").o("browseEndpoint")

    private fun JsonObject?.pageType() = this.o("browseEndpointContextSupportedConfigs")
        .o("browseEndpointContextMusicConfig").s("pageType")

    private fun JsonObject?.isArtist() = pageType() in ARTIST_PAGES ||
        (pageType() == null && this.s("browseId")?.startsWith("UC") == true)

    private fun JsonObject?.isAlbum() = pageType() == "MUSIC_PAGE_TYPE_ALBUM" ||
        this.s("browseId")?.let { it.startsWith("MPRE") || it.startsWith("OLAK") } == true

    private fun String.segments() = split('•', '·').map(String::trim).filter(String::isNotEmpty)

    private fun String.isCredit() = isArtistName() && lowercase(Locale.ROOT) !in TYPE_WORDS &&
        !matches(DURATION) && !matches(TALLY) && !matches(YEAR)

    private enum class CreditSource { TEXT, CHANNEL_ID, PAGE_TYPE }
    private data class Credit(val name: String, val source: CreditSource)

    // Keep all collaborators in the same segment, including unlinked names.
    private fun creditSegments(text: JsonObject): List<Credit> {
        val credits = mutableListOf<Credit>()
        val names = mutableListOf<String>()
        var source = CreditSource.TEXT
        fun finish() {
            if (names.isNotEmpty()) credits += Credit(names.joinToString(", "), source)
            names.clear()
            source = CreditSource.TEXT
        }
        for (run in text.a("runs") ?: return emptyList()) {
            val raw = run.s("text") ?: continue
            val endpoint = run.browse()
            // A linked name is a complete credit, even when it resembles a year or a type.
            if (endpoint.isArtist()) {
                val name = raw.trim()
                if (name.isArtistName()) {
                    names += name
                    val linked = if (endpoint.pageType() in ARTIST_PAGES) CreditSource.PAGE_TYPE else CreditSource.CHANNEL_ID
                    source = maxOf(source, linked)
                }
                continue
            }
            if (endpoint.isAlbum()) {
                finish()
                continue
            }
            raw.split('•', '·').forEachIndexed { index, part ->
                if (index > 0) finish()
                val name = part.trim().trim(',').trim().removePrefix("& ").removeSuffix(" &").trim()
                if (name != "&" && name.isCredit()) names += name
            }
        }
        finish()
        return credits
    }

    fun parseResponsiveListItem(renderer: JsonObject?, cardArtist: String? = null): YtmSong? {
        if (renderer == null) return null
        val videoId = renderer.o("playlistItemData").s("videoId")
            ?: overlayWatch(renderer).s("videoId")
            ?: renderer.o("navigationEndpoint").o("watchEndpoint").s("videoId")
            ?: return null

        val columns = renderer.a("flexColumns") ?: JsonArray()
        val title = columns.getOrNull(0).o("musicResponsiveListItemFlexColumnRenderer").o("text").runs()
        if (title.isBlank()) return null

        val metadata = columns.drop(1).mapNotNull { it.o("musicResponsiveListItemFlexColumnRenderer").o("text") }
        val bylines = listOfNotNull(renderer.o("subtitle"), renderer.o("longBylineText"), renderer.o("shortBylineText"))
        val parts = (metadata + bylines).flatMap { it.runs().segments() }
        val durationText = parts.firstOrNull { it.matches(DURATION) }
            ?: renderer.a("fixedColumns")?.firstNotNullOfOrNull { column ->
                column.o("musicResponsiveListItemFixedColumnRenderer").o("text").runs().trim()
                    .takeIf { it.matches(DURATION) }
            }
        val rowType = parts.firstOrNull()?.lowercase(Locale.ROOT)
        val albumName = metadata.firstNotNullOfOrNull { text ->
            text.a("runs")?.firstOrNull { it.browse().isAlbum() }.s("text")
        }.orEmpty()
        // Later flex columns often contain only an album or a play count.
        val credits = (metadata.take(1) + bylines).flatMap(::creditSegments) +
            metadata.drop(1).flatMap(::creditSegments).filter { it.source != CreditSource.TEXT }
        val artist = credits.maxByOrNull { it.source }?.name ?: cardArtist.orEmpty()

        val thumbnails = renderer.o("thumbnail").o("musicThumbnailRenderer").o("thumbnail").a("thumbnails")
        val type = musicVideoType(renderer, videoId)
        val isVideo = type == "OMV" || (type == null && (rowType in VIDEO_TYPES || thumbnails.isNotSquare()))

        return YtmSong(
            videoId = videoId,
            title = title,
            artist = artist.ifBlank { UNKNOWN_ARTIST },
            album = albumName,
            durationMs = parseDurationText(durationText?.replace('.', ':')),
            artworkUrl = thumbnails.best(),
            videoType = type ?: if (isVideo) "OMV" else "ATV",
            isVideo = isVideo,
            isExplicit = renderer.hasExplicitBadge(),
        )
    }

    /** `MUSIC_VIDEO_TYPE_ATV` → `ATV`, from the row's watch endpoint config. */
    private fun musicVideoType(renderer: JsonObject, videoId: String): String? {
        fun type(watch: JsonObject?): String? {
            val id = watch.s("videoId")
            if (id != null && id != videoId) return null
            return watch.o("watchEndpointMusicSupportedConfigs").o("watchEndpointMusicConfig").s("musicVideoType")
                ?.removePrefix("MUSIC_VIDEO_TYPE_")?.takeIf { it.isNotBlank() }
        }
        return type(renderer.o("navigationEndpoint").o("watchEndpoint")) ?: type(overlayWatch(renderer))
    }

    private fun overlayWatch(renderer: JsonObject) = renderer.o("overlay")
        .o("musicItemThumbnailOverlayRenderer").o("content").o("musicPlayButtonRenderer")
        .o("playNavigationEndpoint").o("watchEndpoint")

    // ---- Playlists -----------------------------------------------------------

    /**
     * A playlist page's own tracks plus the token for the rest. Scoped to the
     * playlist shelf when one is present so the "Suggestions" shelf YouTube
     * appends below an owned playlist is not read as tracks the user added;
     * falls back to a deep walk for albums and plain pages.
     */
    fun parsePlaylistPage(root: JsonElement): YtmPlaylistPage {
        val scope = root.o("continuationContents")
            ?: root.o("contents").o("twoColumnBrowseResultsRenderer").o("secondaryContents")
        val shelf = scope?.o("musicPlaylistShelfContinuation")
            ?: scope?.let { collectRenderers(it, "musicPlaylistShelfRenderer").firstOrNull() }
        if (shelf != null) {
            val songs = collectRenderers(shelf, "musicResponsiveListItemRenderer")
                .mapNotNull { parseResponsiveListItem(it) }
                .distinctBy { it.videoId }
            return YtmPlaylistPage(songs, continuationToken(shelf))
        }
        return YtmPlaylistPage(songsDeep(root), continuationToken(root))
    }

    // ---- Library cards --------------------------------------------------------

    fun libraryCards(root: JsonElement): List<YtmShelfItem> {
        val out = LinkedHashMap<String, YtmShelfItem>()
        collectRenderers(root, "musicTwoRowItemRenderer").forEach { renderer ->
            parseTwoRowItem(renderer)?.let { item ->
                (item.browseId ?: item.videoId)?.let { out.putIfAbsent(it, item) }
            }
        }
        collectRenderers(root, "musicResponsiveListItemRenderer").forEach { renderer ->
            parseBrowseItem(renderer)?.let { out.putIfAbsent(it.browseId ?: "", it) }
        }
        return out.values.toList()
    }

    private fun parseBrowseItem(renderer: JsonObject?): YtmShelfItem? {
        val endpoint = renderer.o("navigationEndpoint").o("browseEndpoint") ?: return null
        val browseId = endpoint.s("browseId") ?: return null
        val columns = renderer.a("flexColumns") ?: return null
        val title = columns.getOrNull(0).o("musicResponsiveListItemFlexColumnRenderer").o("text").runs()
        if (title.isBlank()) return null
        val subtitle = columns.getOrNull(1).o("musicResponsiveListItemFlexColumnRenderer").o("text").runs()
        if (VIDEO_WORD.containsMatchIn(title) || VIDEO_WORD.containsMatchIn(subtitle)) return null
        return YtmShelfItem(
            title = title,
            subtitle = subtitle,
            artworkUrl = renderer.o("thumbnail").o("musicThumbnailRenderer").o("thumbnail").a("thumbnails").best(),
            browseId = browseId,
        )
    }

    // ---- Home feed --------------------------------------------------------------

    internal fun radio(root: JsonElement, category: Mood? = null): RadioFeed {
        val endpoints = linkedMapOf<Mood, RadioBrowse>()
        val cards = mutableListOf<Mix>()
        var more: RadioBrowse? = null
        fun JsonElement?.destination(): RadioBrowse? {
            val ep = this.o("browseEndpoint") ?: return null
            return RadioBrowse(ep.s("browseId")?.takeIf(String::isNotBlank) ?: return null, ep.s("params"))
        }
        fun chip(label: String, link: RadioBrowse?) {
            val mood = Mood.from(label) ?: return
            if (link != null && (link.id != "FEmusic_home" || !link.params.isNullOrBlank())) endpoints.putIfAbsent(mood, link)
        }
        collectRenderers(root, "chipCloudChipRenderer").forEach { chip(it.o("text").runs(), it.o("navigationEndpoint").destination()) }
        collectRenderers(root, "musicNavigationButtonRenderer").forEach {
            chip(it.o("buttonText").runs(), it.o("clickCommand").destination() ?: it.o("navigationEndpoint").destination())
        }
        fun collect(r: JsonObject, mood: Mood?, playlistWatch: JsonObject? = null) {
            fun column(i: Int) = r.a("flexColumns")?.getOrNull(i).o("musicResponsiveListItemFlexColumnRenderer").o("text").runs()
            val title = r.o("title").runs().ifBlank { column(0) }
            val nav = r.o("navigationEndpoint")
            val browse = nav.destination() ?: r.o("title").a("runs")?.firstOrNull().o("navigationEndpoint").destination()
            val play = r.o("overlay").o("musicItemThumbnailOverlayRenderer").o("content").o("musicPlayButtonRenderer").o("playNavigationEndpoint")
            val watch = playlistWatch ?: nav.o("watchPlaylistEndpoint") ?: nav.o("watchEndpoint") ?: play.o("watchPlaylistEndpoint") ?: play.o("watchEndpoint")
            val list = watch.s("playlistId")?.takeIf(String::isNotBlank)
            if (browse == null && list == null || title.isBlank()) return
            val image = (r.o("thumbnailRenderer") ?: r.o("thumbnail")).o("musicThumbnailRenderer").o("thumbnail")
                .a("thumbnails").best()?.trim()?.takeIf(String::isNotBlank)
            matchMix(Mix(title, r.o("subtitle").runs().ifBlank { column(1) }, image, browse, list, watch.s("videoId")), mood)?.let(cards::add)
        }
        // A category can also open a playlist directly. Only use its own track shelf as a seed.
        val columns = root.o("contents").o("twoColumnBrowseResultsRenderer")
        if (columns != null) {
            val header = columns.a("tabs")?.firstOrNull()?.let { collectRenderers(it, "musicResponsiveHeaderRenderer").firstOrNull() }
            val shelf = columns.o("secondaryContents")?.let { collectRenderers(it, "musicPlaylistShelfRenderer").firstOrNull() }
            val watch = shelf?.a("contents")?.firstOrNull().o("musicResponsiveListItemRenderer")
                .a("flexColumns")?.firstOrNull().o("musicResponsiveListItemFlexColumnRenderer").o("text")
                .a("runs")?.firstOrNull().o("navigationEndpoint").o("watchEndpoint")
            if (header != null && watch != null) collect(header, category, watch)
        }
        for (shelf in collectRenderers(root, "musicCarouselShelfRenderer")) {
            val header = shelf.o("header").o("musicCarouselShelfBasicHeaderRenderer")
            val title = header.o("title")
            val name = title.runs().mixName()
            val link = title.a("runs")?.firstOrNull().o("navigationEndpoint").destination()
                ?: header.o("moreContentButton").o("buttonRenderer").o("navigationEndpoint").destination()
            if (name in listOf("your mixes", "mixed for you", "mix anda", "mix untukmu", "あなたへのミックス", "나만의 믹스", "你的混音")) more = link ?: more
            val mood = Mood.from(name.removeSuffix(" mixes")) ?: category
            shelf.a("contents")?.forEach { row -> (row.o("musicTwoRowItemRenderer") ?: row.o("musicResponsiveListItemRenderer"))?.let { collect(it, mood) } }
        }
        for (type in listOf("musicTwoRowItemRenderer", "musicResponsiveListItemRenderer")) {
            collectRenderers(root, type).forEach { collect(it, category) }
        }
        return RadioFeed(cards.distinctBy { it.key }, endpoints, more)
    }
    fun homeSections(root: JsonElement): List<YtmHomeSection> {
        val sections = root.o("contents")
            .o("singleColumnBrowseResultsRenderer").a("tabs")?.firstOrNull()
            .o("tabRenderer").o("content").o("sectionListRenderer").a("contents")
        if (sections != null) {
            val parsed = sections.mapNotNull { section ->
                section.o("musicCarouselShelfRenderer")?.let(::carouselShelf)
                    ?: section.o("musicShelfRenderer")?.let(::plainShelf)
            }
            if (parsed.isNotEmpty()) return parsed
        }
        // Continuation-shaped responses carry no fixed wrapper; walk for shelves.
        val out = mutableListOf<YtmHomeSection>()
        fun walk(node: JsonElement) {
            when {
                node.isJsonObject -> {
                    node.asJsonObject.getAsJsonObject("musicCarouselShelfRenderer")?.let(::carouselShelf)?.let(out::add)
                    node.asJsonObject.getAsJsonObject("musicShelfRenderer")?.let(::plainShelf)?.let(out::add)
                    node.asJsonObject.entrySet().forEach { (_, v) -> walk(v) }
                }
                node.isJsonArray -> node.asJsonArray.forEach(::walk)
            }
        }
        walk(root)
        return out
    }

    private fun carouselShelf(carousel: JsonObject): YtmHomeSection? {
        val header = carousel.o("header").o("musicCarouselShelfBasicHeaderRenderer")
        val title = header.o("title").runs()
        val strapline = header.o("strapline").runs()
        val contents = carousel.a("contents") ?: JsonArray()
        val parsed = contents.mapNotNull { item ->
            parseTwoRowItem(item.o("musicTwoRowItemRenderer"))
                ?: parseResponsiveListItem(item.o("musicResponsiveListItemRenderer"))?.let { song ->
                    YtmShelfItem(song.title, song.artist, song.artworkUrl, song.videoId, isVideo = song.isVideo)
                }
        }
        // A shelf billed as videos keeps the playable videos and loses the
        // compilations, which open onto pages with nothing on them.
        val items = if (VIDEO_WORD.containsMatchIn(title)) parsed.filter { it.videoId != null } else parsed
        if (items.isEmpty()) return null
        return YtmHomeSection(title.ifBlank { "For you" }, strapline, items)
    }

    private fun plainShelf(shelf: JsonObject): YtmHomeSection? {
        val title = shelf.o("title").runs()
        val items = (shelf.a("contents") ?: JsonArray()).mapNotNull {
            parseResponsiveListItem(it.o("musicResponsiveListItemRenderer"))
        }.map { YtmShelfItem(it.title, it.artist, it.artworkUrl, it.videoId, isVideo = it.isVideo) }
        if (items.isEmpty()) return null
        return YtmHomeSection(title.ifBlank { "For you" }, "", items)
    }

    private fun parseTwoRowItem(renderer: JsonObject?): YtmShelfItem? {
        if (renderer == null) return null
        val title = renderer.o("title").runs()
        if (title.isBlank()) return null
        val endpoint = renderer.o("navigationEndpoint")
        val browseId = endpoint.o("browseEndpoint").s("browseId")
        // History/"Listen again" cards for tracks YouTube never catalogued
        // carry no watchEndpoint — just a browseId prefixed MPED<videoId>.
        val videoId = endpoint.o("watchEndpoint").s("videoId")
            ?: browseId?.takeIf { it.startsWith("MPED") }?.removePrefix("MPED")
            ?: overlayWatch(renderer).s("videoId")?.takeIf { browseId == null }
        val resolvedBrowseId = browseId?.takeUnless { it.startsWith("MPED") }
        val thumbnails = renderer.o("thumbnailRenderer").o("musicThumbnailRenderer")
            .o("thumbnail").a("thumbnails")
        val subtitle = renderer.o("subtitle").runs()
        val type = videoId?.let { musicVideoType(renderer, it) }
        val wide = thumbnails.isNotSquare() || renderer.s("aspectRatio")?.contains("16_9") == true
        val isVideo = resolvedBrowseId == null && videoId != null && (type == "OMV" || (type == null && wide))
        if (resolvedBrowseId != null &&
            !resolvedBrowseId.startsWith("VL") && !resolvedBrowseId.startsWith("PL") &&
            !resolvedBrowseId.startsWith("MPRE") && !resolvedBrowseId.startsWith("UC") &&
            (VIDEO_WORD.containsMatchIn(title) || VIDEO_WORD.containsMatchIn(subtitle))
        ) return null
        return YtmShelfItem(
            title = title,
            subtitle = subtitle,
            artworkUrl = thumbnails.best(),
            videoId = videoId,
            browseId = resolvedBrowseId,
            isVideo = isVideo,
        )
    }

    // ---- Watch queue --------------------------------------------------------------

    fun parseWatchQueue(root: JsonElement): List<YtmSong> {
        val out = LinkedHashMap<String, YtmSong>()
        collectRenderers(root, "playlistPanelVideoRenderer").forEach { renderer ->
            val videoId = renderer.s("videoId") ?: return@forEach
            val title = renderer.o("title").runs()
            if (title.isBlank()) return@forEach
            val bylineRuns = renderer.o("longBylineText").a("runs") ?: JsonArray()
            val artist = bylineRuns.map { it.s("text").orEmpty() }
                .takeWhile { !it.contains("•") }.joinToString("").trim()
            val type = musicVideoType(renderer, videoId)
            val isVideo = type == "OMV"
            out.putIfAbsent(
                videoId,
                YtmSong(
                    videoId = videoId,
                    title = title,
                    artist = artist.ifBlank { "Unknown artist" },
                    durationMs = parseDurationText(renderer.o("lengthText").runs().takeIf { it.isNotBlank() }),
                    artworkUrl = renderer.o("thumbnail").a("thumbnails").best(),
                    videoType = type ?: if (isVideo) "OMV" else "ATV",
                    isVideo = isVideo,
                )
            )
        }
        return out.values.toList()
    }

    // ---- Account -----------------------------------------------------------------

    private fun JsonObject.accountText(key: String): String {
        val field = get(key) as? JsonObject ?: return ""
        return field.runs().ifBlank { field.s("simpleText").orEmpty() }.trim()
    }

    // Older account menus sometimes place a public @handle in the email field.
    // Only the dedicated handle field can contain an unprefixed tag.
    private fun JsonObject.accountHandle(fallback: String): String = accountText("channelHandle")
        .ifBlank { fallback.takeIf { it.startsWith('@') }.orEmpty() }
        .takeIf { it.removePrefix("@").let { tag -> tag.isNotEmpty() && '@' !in tag && tag.none(Char::isWhitespace) } }
        .orEmpty()

    fun parseAccount(root: JsonElement): YtmAccount? {
        val header = collectRenderers(root, "activeAccountHeaderRenderer").firstOrNull() ?: return null
        val name = header.accountText("accountName")
        if (name.isBlank()) return null
        val email = header.accountText("email")
        return YtmAccount(
            name = name,
            email = email.takeUnless { it.startsWith('@') }.orEmpty(),
            artworkUrl = header.o("accountPhoto").a("thumbnails").best(),
            handle = header.accountHandle(email),
        )
    }

    /**
     * The channels a switcher response offers, in order. Scanned by renderer
     * name rather than by fixed path: both endpoints that produce this list
     * wrap the same item renderer in different envelopes. An entry with
     * neither token is dropped — there would be nothing to send for it.
     */
    fun parseAccountChannels(root: JsonElement): List<YtmChannel> =
        collectRenderers(root, "accountItem").mapNotNull { item ->
            val name = item.accountText("accountName")
            if (name.isBlank()) return@mapNotNull null
            val pageId = item.findString("pageId")
            val dataSyncId = normalizeDataSyncId(item.findString("datasyncIdToken"))
            if (pageId == null && dataSyncId == null) return@mapNotNull null
            val byline = item.accountText("accountByline")
            val handle = item.accountHandle(byline)
            YtmChannel(
                name = name,
                subtitle = handle.ifBlank { byline },
                handle = handle,
                artworkUrl = item.o("accountPhoto").a("thumbnails").best(),
                pageId = pageId,
                dataSyncId = dataSyncId,
                activeOnWeb = item.get("isSelected")?.let { !it.isJsonNull && it.asString == "true" } == true,
            )
        }.distinctBy { it.pageId ?: it.dataSyncId }

    /**
     * The Moods & genres browse page (`FEmusic_moods_and_genres`): navigation
     * button grids, kept with their browse params — those select the exact
     * category shelf. A signed-in page can lead with a personalised "For you"
     * shortcut grid repeating buttons the full grids already hold; it is
     * dropped (recognised by repetition, with the English title as backstop).
     */
    fun parseMoodAndGenres(root: JsonElement): List<YtmMoodSection> {
        val sections = root.o("contents")
            .o("singleColumnBrowseResultsRenderer").a("tabs")?.firstOrNull()
            .o("tabRenderer").o("content").o("sectionListRenderer").a("contents")
            ?: JsonArray()
        val parsed = sections.mapNotNull { section ->
            val grid = section.o("gridRenderer") ?: return@mapNotNull null
            val title = grid.o("header").o("gridHeaderRenderer").o("title").runs()
            val items = (grid.a("items") ?: JsonArray()).mapNotNull { item ->
                val button = item.o("musicNavigationButtonRenderer") ?: return@mapNotNull null
                val endpoint = button.o("clickCommand").o("browseEndpoint")
                    ?: button.o("navigationEndpoint").o("browseEndpoint")
                    ?: return@mapNotNull null
                val browseId = endpoint.s("browseId") ?: return@mapNotNull null
                val label = button.o("buttonText").runs().takeIf { it.isNotBlank() }
                    ?: return@mapNotNull null
                YtmMoodItem(
                    label = label,
                    browseId = browseId,
                    params = endpoint.s("params"),
                    stripeColor = button.o("solid")?.get("leftStripeColor")
                        ?.takeIf { it.isJsonPrimitive }?.asLong,
                )
            }
            if (title.isBlank() || items.isEmpty()) null else YtmMoodSection(title, items)
        }
        return parsed.filterIndexed { index, section ->
            val later = parsed.drop(index + 1)
                .flatMapTo(HashSet()) { it.items.map { item -> item.browseId to item.params } }
            val shortcuts = section.items.any { (it.browseId to it.params) in later }
            !shortcuts && !section.title.equals("For you", ignoreCase = true)
        }
    }

    /** Title of a browse page (playlist/album/artist), from its header renderer. */
    fun browseTitle(root: JsonElement): String =
        (collectRenderers(root, "musicResponsiveHeaderRenderer").firstOrNull()
            ?: collectRenderers(root, "musicDetailHeaderRenderer").firstOrNull()
            ?: collectRenderers(root, "musicImmersiveHeaderRenderer").firstOrNull())
            ?.o("title").runs().orEmpty()

    // ---- Continuations ------------------------------------------------------------

    /**
     * Token for the next page of a paged response. Only the first
     * continuation renderer's endpoint is read, at exactly the two depths in
     * circulation — a token deeper down may page a different shelf.
     */
    fun continuationToken(root: JsonElement): String? {
        val endpoint = collectRenderers(root, "continuationItemRenderer").firstOrNull()
            .o("continuationEndpoint")
        (endpoint.o("continuationCommand")
            ?: endpoint.o("commandExecutorCommand").a("commands")
                ?.firstNotNullOfOrNull { it.o("continuationCommand") })
            .s("token")?.let { return it }
        return collectRenderers(root, "nextContinuationData").firstOrNull().s("continuation")
    }

    // ---- Helpers -------------------------------------------------------------------

    fun artistFromSubtitle(subtitle: String): String {
        val parts = subtitle.split(" • ").map(String::trim).filter { it.isNotBlank() }
        return parts.firstOrNull {
            !it.equals("artist", ignoreCase = true) && it.isCredit()
        } ?: subtitle
    }

    fun parseDurationText(text: String?): Long {
        if (text.isNullOrBlank()) return 0
        val parts = text.trim().split(":")
        if (parts.size !in 2..3) return 0
        val values = parts.map { it.toLongOrNull() ?: return 0 }
        return when (values.size) {
            2 -> (values[0] * 60 + values[1]) * 1000
            else -> ((values[0] * 60 + values[1]) * 60 + values[2]) * 1000
        }
    }

    internal fun collectRenderers(root: JsonElement, name: String): List<JsonObject> {
        val out = mutableListOf<JsonObject>()
        fun walk(node: JsonElement) {
            when {
                node.isJsonObject -> {
                    node.asJsonObject.getAsJsonObject(name)?.let(out::add)
                    node.asJsonObject.entrySet().forEach { (_, v) -> walk(v) }
                }
                node.isJsonArray -> node.asJsonArray.forEach(::walk)
            }
        }
        walk(root)
        return out
    }

    private fun JsonElement?.hasExplicitBadge(): Boolean = when (this) {
        null -> false
        is JsonObject -> entrySet().any { (_, v) -> v.hasExplicitBadge() }
        is JsonArray -> any { it.hasExplicitBadge() }
        is com.google.gson.JsonPrimitive -> isString && asString == "MUSIC_EXPLICIT_BADGE"
        else -> false
    }

    private val ARTIST_PAGES = setOf("MUSIC_PAGE_TYPE_ARTIST", "MUSIC_PAGE_TYPE_USER_CHANNEL")
    private val YEAR = Regex("""(?:19|20)\d{2}""")
    private val DURATION = Regex("""\d+[:.]\d{2}([:.]\d{2})?""")

    /** A counted quantity rather than a name — narrow, so "21 Savage" survives. */
    private const val COUNT = """[\d.,]+[\s\p{Z}]*(?:[KMB万億亿천만억]|rb|jt)?[\s\p{Z}]*"""
    private val TALLY = Regex(
        """$COUNT(?:plays|views|likes|songs|tracks|subscribers|monthly audience|pemutaran|kali diputar|x ditonton|hours?|minutes?|seconds?)\b.*""" +
            """|(?:視聴回数|再生回数|조회수|재생 횟수)?[\s\p{Z}]*$COUNT(?:回(?:視聴|再生)?|次(?:观看|播放)|회)""",
        RegexOption.IGNORE_CASE,
    )

    private val VIDEO_TYPES = setOf("video", "動画", "ミュージック ビデオ", "동영상", "뮤직 비디오", "视频", "vídeo", "vidéo")
    private val TYPE_WORDS = VIDEO_TYPES + setOf(
        "song", "album", "single", "ep", "playlist", "podcast", "episode", "lagu", "singel",
        "曲", "楽曲", "アルバム", "シングル", "エピソード", "노래", "앨범", "싱글", "에피소드",
        "歌曲", "专辑", "单曲", "单集", "canción", "chanson",
    )

    private val VIDEO_WORD = Regex("""\bvideos?\b""", RegexOption.IGNORE_CASE)
}

// ---- Tiny JSON navigation helpers (null-safe, never throw) -----------------------

private fun JsonElement?.o(key: String): JsonObject? =
    (this as? JsonObject)?.get(key) as? JsonObject

private fun JsonElement?.a(key: String): JsonArray? =
    (this as? JsonObject)?.get(key) as? JsonArray

private fun JsonElement?.s(key: String): String? {
    val element = (this as? JsonObject)?.get(key) ?: return null
    return if (element.isJsonPrimitive && element.asJsonPrimitive.isString) element.asString else null
}

private fun JsonElement?.runs(): String =
    this.a("runs")?.joinToString("") { it.s("text").orEmpty() }.orEmpty()

/** Last thumbnail is the largest, taken exactly as offered. */
private fun JsonArray?.best(): String? = this?.let { if (it.size() == 0) null else it[it.size() - 1].s("url") }

private fun JsonArray.getOrNull(index: Int): JsonElement? =
    if (index in 0 until size()) get(index) else null

/** Widescreen art where a catalogue track has square cover art. */
private fun JsonArray?.isNotSquare(): Boolean {
    val last = this?.let { if (it.size() == 0) null else it[it.size() - 1] } ?: return false
    fun dimension(key: String): Int? =
        (last as? JsonObject)?.get(key)?.takeIf { it.isJsonPrimitive }?.asInt
    val width = dimension("width") ?: return false
    val height = dimension("height") ?: return false
    return width > 0 && height > 0 && width != height
}

private fun JsonElement?.findString(key: String): String? = when (this) {
    is JsonObject -> s(key) ?: entrySet().firstNotNullOfOrNull { (_, v) -> v.findString(key) }
    is JsonArray -> firstNotNullOfOrNull { it.findString(key) }
    else -> null
}
