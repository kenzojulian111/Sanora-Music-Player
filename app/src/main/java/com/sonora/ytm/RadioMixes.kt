package com.sonora.ytm

import com.sonora.data.Track
import com.sonora.data.PlayHistoryEntity
import com.sonora.player.LibraryState
import java.text.Normalizer

internal enum class MixSlot { Super, Discover, Release, Replay, Archive, Liked }
internal enum class Mood(vararg val aliases: String) {
    Romantic("romance", "romantic", "love songs", "romantis", "ロマンス", "로맨스", "浪漫"),
    Sleep("sleep", "tidur", "睡眠", "수면", "助眠"),
    Sad("sad", "sad songs", "sedih", "lagu sedih", "悲しい", "슬픔", "伤感"),
    Workout("workout", "exercise", "olahraga", "ワークアウト", "운동", "健身"),
    Focus("focus", "fokus", "集中", "집중", "专注"),
    Party("party", "pesta", "パーティー", "파티", "派对"),
    Energy("energy", "energize", "energise", "energy boosters", "energi", "エネルギー", "활력", "活力"),
    FeelGood("feel good", "feelgood", "bahagia", "気分上々", "기분 전환", "好心情"),
    Chill("chill", "relax", "relaxation", "santai", "リラックス", "휴식", "放松");
    companion object {
        fun from(text: String) = entries.firstOrNull { text.mixName() in it.aliases }
    }
}

internal data class RadioBrowse(val id: String, val params: String? = null)
internal data class Mix(
    val title: String, val subtitle: String = "", val image: String? = null,
    val browse: RadioBrowse? = null, val playlistId: String? = null, val seed: String? = null,
    val slot: MixSlot? = null, val mood: Mood? = null, val number: Int = 0,
    val local: List<Track> = emptyList(),
) {
    val key get() = playlistId?.removePrefix("VL") ?: browse?.id?.removePrefix("VL") ?: "local/" + slot
}
internal data class RadioFeed(val mixes: List<Mix> = emptyList(), val endpoints: Map<Mood, RadioBrowse> = emptyMap(),
                             val more: RadioBrowse? = null)

private val gaps = Regex("[\\s‐‑–-]+")
internal fun String.mixName() = Normalizer.normalize(trim(), Normalizer.Form.NFKC).lowercase().replace(gaps, " ")
private val sequence = Regex("(.*?)(?: )?(supermix|super mix|mix ?([0-9]+))")
private val direct = mapOf("my supermix" to MixSlot.Super, "my super mix" to MixSlot.Super,
    "discover mix" to MixSlot.Discover, "new release mix" to MixSlot.Release,
    "replay mix" to MixSlot.Replay, "archive mix" to MixSlot.Archive,
    "supermix saya" to MixSlot.Super, "マイ スーパーミックス" to MixSlot.Super,
    "mix rilis baru" to MixSlot.Release, "mix arsip" to MixSlot.Archive)

private val numberedPersonal = Regex("(?:my mix|mix saya|マイ ?ミックス|내 믹스|我的混音) ?([0-9]+)")

internal fun matchMix(card: Mix, context: Mood? = null): Mix? {
    if (card.title.isBlank() || card.key.isBlank()) return null
    if (card.playlistId.isNullOrBlank() && card.browse?.id?.startsWith("VL") != true) return null
    val name = card.title.mixName()
    val slot = if (card.key == "LM") MixSlot.Liked else direct[name]
    if (slot != null) return card.copy(slot = slot)
    numberedPersonal.matchEntire(name)?.let { match ->
        val index = match.groupValues[1].toIntOrNull()?.takeIf { it > 0 } ?: return null
        return card.copy(number = index)
    }
    val match = sequence.matchEntire(name) ?: return null
    val prefix = match.groupValues[1].trim()
    val mood = if (prefix.isBlank()) context else Mood.from(prefix)
    val number = if (match.groupValues[3].isEmpty()) 0 else match.groupValues[3].toIntOrNull()?.takeIf { it > 0 } ?: return null
    if (mood == null) return null
    return card.copy(mood = mood, number = number)
}

internal fun orderedMixes(items: List<Mix>, mood: Mood?) = items.filter { it.slot == null && it.mood == mood }
    .distinctBy { it.key }.sortedBy { it.number }

internal fun localRadio(library: LibraryState): Map<MixSlot, Mix> {
    val tracks = library.tracks.filter { it.uri.startsWith("content://") || it.uri.startsWith("file:/") || it.uri.startsWith('/') }
    val byId = tracks.associateBy { it.id }
    val top = library.history.filter { it.playCount > 0 }.sortedWith(compareByDescending<PlayHistoryEntity> { it.playCount }
        .thenByDescending { it.totalListenedMs }.thenByDescending { it.lastPlayedAt }).mapNotNull { byId[it.trackId] }.take(50)
    return buildMap {
        fun add(slot: MixSlot, rows: List<Track>) {
            if (rows.isNotEmpty()) put(slot, Mix("", slot = slot, local = rows))
        }
        add(MixSlot.Replay, top)
        add(MixSlot.Liked, tracks.filter { it.id in library.favorites })
    }
}

internal fun radioGrid(online: Boolean, remote: List<Mix>, local: Map<MixSlot, Mix>): Map<MixSlot, Mix> = buildMap {
    if (online) remote.distinctBy { it.key }.forEach { mix -> mix.slot?.let { putIfAbsent(it, mix) } }
    local.forEach { (slot, mix) -> putIfAbsent(slot, mix) }
}
