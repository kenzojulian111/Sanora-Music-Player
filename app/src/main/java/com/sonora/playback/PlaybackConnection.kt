package com.sonora.playback

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import android.os.Bundle
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.sonora.data.Track
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.collectLatest

internal fun nextRepeat(mode:Int)=when(mode) {
    Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
    Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
    else -> Player.REPEAT_MODE_OFF
}

class PlaybackConnection(context: Context) {
    private val mutableState = MutableStateFlow(PlaybackState())
    val state = mutableState.asStateFlow()
    private var controller: MediaController? = null
    private var closed = false
    private var keys = emptyList<String>()
    private var queue = emptyList<Track>()
    private val future = MediaController.Builder(context,
        SessionToken(context, ComponentName(context, PlaybackService::class.java))).buildAsync()
    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            if (events.contains(Player.EVENT_TIMELINE_CHANGED) || events.contains(Player.EVENT_MEDIA_METADATA_CHANGED)) refreshQueue(player)
            publish()
        }
        override fun onPlayerError(error: PlaybackException) {
            mutableState.value = mutableState.value.copy(error = "Unable to play this file: ${error.errorCodeName}. Select another track or retry.")
        }
        override fun onPlayerErrorChanged(error: PlaybackException?) {
            if (error == null) mutableState.value = mutableState.value.copy(error = null)
        }
    }
    suspend fun observeProgress(lifecycle: Lifecycle) = lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
        // Media3 publishes pause, seek and track changes through onEvents even while idle.
        publish()
        state.map { it.playing }.distinctUntilChanged().collectLatest { playing ->
            if (playing) while (true) {
                delay(100)
                val player = controller ?: break
                if (player.isPlaying) mutableState.value = mutableState.value.copy(positionMs = player.currentPosition.coerceAtLeast(0))
            }
        }
    }
    init {
        future.addListener({
            if (!closed) {
                try {
                    controller = future.get().also { it.addListener(listener) }
                    refreshQueue(requireNotNull(controller))
                    publish()
                } catch (e: Exception) {
                    mutableState.value = mutableState.value.copy(error = "Playback service unavailable. Reopen SONORA to reconnect.")
                }
            }
        }, ContextCompat.getMainExecutor(context))
    }
    private fun refreshQueue(p: Player) {
        keys = (0 until p.mediaItemCount).map { p.getMediaItemAt(it).entryKey(it) }
        queue = (0 until p.mediaItemCount).map { index ->
            val item = p.getMediaItemAt(index)
            Track(item.mediaId, item.localConfiguration?.uri?.toString().orEmpty(), item.mediaMetadata.title?.toString() ?: "Untitled",
                item.mediaMetadata.artist?.toString() ?: "", item.mediaMetadata.albumTitle?.toString() ?: "", 0,
                item.localConfiguration?.mimeType, item.mediaMetadata.artworkUri?.toString())
        }
    }
    private fun publish() {
        val p = controller ?: return
        mutableState.value = mutableState.value.copy(connected = true, playing = p.isPlaying,
            buffering = p.playbackState == Player.STATE_BUFFERING,
            currentId = p.currentMediaItem?.mediaId, queueIndex = p.currentMediaItemIndex,
            title = p.mediaMetadata.title?.toString() ?: "No track selected",
            artist = p.mediaMetadata.artist?.toString() ?: "",
            repeatMode = p.repeatMode, shuffle = p.shuffleModeEnabled, album = p.mediaMetadata.albumTitle?.toString() ?: "", artworkUri = p.mediaMetadata.artworkUri?.toString(),
            positionMs = p.currentPosition.coerceAtLeast(0), durationMs = p.duration.coerceAtLeast(0), queue = queue, entryKeys = keys)
    }
    fun play(tracks: List<Track>, id: String) {
        val index = QueueRules.selectedIndex(tracks.map { it.id }, id) ?: return
        val p = controller ?: return
        mutableState.value = mutableState.value.copy(error = null)
        val items = tracks.map(::mediaItem)
        p.setMediaItems(items, index, 0); p.prepare(); p.play()
    }
    private fun mediaItem(track: Track): MediaItem = MediaItem.Builder().setMediaId(track.id).setUri(track.uri).setMimeType(track.mimeType)
        .setMediaMetadata(MediaMetadata.Builder().setTitle(track.title).setArtist(track.artist).setAlbumTitle(track.album)
            .setArtworkUri(track.artworkUri?.let(Uri::parse)).setExtras(Bundle().apply {
                putString("queueEntry", java.util.UUID.randomUUID().toString())
                putString("genre", track.genre)
                putLong("startFrame",track.startFrame);putLong("endFrame",track.endFrame ?: -1);putInt("sourceRate",track.sampleRate)
                putLong("startMs",if(track.sampleRate>0) track.startFrame*1000/track.sampleRate else 0)
                putLong("endMs",if(track.sampleRate>0 && track.endFrame!=null) track.endFrame*1000/track.sampleRate else -1)
            }).build()).build()
    fun enqueue(track: Track, next: Boolean) {
        val p=controller ?: return
        if(p.mediaItemCount==0) {play(listOf(track),track.id);return}
        p.addMediaItem(if(next) (p.currentMediaItemIndex+1).coerceAtMost(p.mediaItemCount) else p.mediaItemCount,mediaItem(track))
    }
    /** Appends a whole batch at the end of the queue (similar-track autoplay fill). */
    fun enqueueAll(tracks: List<Track>) {
        val p=controller ?: return
        if(tracks.isEmpty()) return
        if(p.mediaItemCount==0) {play(tracks,tracks.first().id);return}
        p.addMediaItems(tracks.map(::mediaItem))
    }
    fun toggle() { controller?.let { if (it.playWhenReady) it.pause() else { if (it.playbackState == Player.STATE_IDLE) it.prepare(); it.play() } } }
    fun seek(position: Long) { controller?.let { it.seekTo(QueueRules.seekPosition(position, it.duration)) } }
    fun next() { controller?.let { if (it.hasNextMediaItem()) it.seekToNextMediaItem() } }
    fun previous() { controller?.seekToPrevious() }
    fun selectQueue(index: Int) { controller?.let { if (index in 0 until it.mediaItemCount) { it.seekToDefaultPosition(index); it.prepare(); it.play() } } }
    fun moveQueueItem(fromIndex: Int, toIndex: Int) {
        val player = controller ?: return
        val upcoming = (player.currentMediaItemIndex + 1) until player.mediaItemCount
        if (fromIndex in upcoming && toIndex in upcoming && fromIndex != toIndex &&
            keys.size == player.mediaItemCount && keys.indices.all { player.getMediaItemAt(it).entryKey(it) == keys[it] }) {
            player.moveMediaItem(fromIndex, toIndex)
        }
    }
    fun repeat() {controller?.let {it.repeatMode=nextRepeat(it.repeatMode)}}
    fun shuffle() {controller?.let {it.shuffleModeEnabled=!it.shuffleModeEnabled}}
    /** The artwork bytes the playback service published on the session, if any. */
    fun artworkData(): ByteArray? = controller?.mediaMetadata?.artworkData
    /** Toggles the library favorite through the playback service's custom command. */
    fun favorite() {
        controller?.sendCustomCommand(
            androidx.media3.session.SessionCommand("com.sonora.FAVORITE", Bundle.EMPTY), Bundle.EMPTY,
        )
    }
    fun close() { closed = true; controller?.removeListener(listener); MediaController.releaseFuture(future); controller = null }
}

internal fun MediaItem.entryKey(index: Int) = mediaMetadata.extras?.getString("queueEntry") ?: "$index:$mediaId"
