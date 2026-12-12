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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

class PlaybackConnection(context: Context, scope: CoroutineScope) {
    private val mutableState = MutableStateFlow(PlaybackState())
    val state = mutableState.asStateFlow()
    private var controller: MediaController? = null
    private var closed = false
    private val future = MediaController.Builder(context,
        SessionToken(context, ComponentName(context, PlaybackService::class.java))).buildAsync()
    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) = publish()
        override fun onPlayerError(error: PlaybackException) {
            mutableState.value = mutableState.value.copy(error = "Unable to play this file: ${error.errorCodeName}. Select another track or retry.")
        }
    }
    private val ticker = scope.launch {
        while (true) { publish(); delay(500) }
    }
    init {
        future.addListener({
            if (!closed) {
                try {
                    controller = future.get().also { it.addListener(listener) }
                    publish()
                } catch (e: Exception) {
                    mutableState.value = mutableState.value.copy(error = "Playback service unavailable. Reopen SONORA to reconnect.")
                }
            }
        }, ContextCompat.getMainExecutor(context))
    }
    private fun publish() {
        val p = controller ?: return
        val queue = (0 until p.mediaItemCount).map { index ->
            val item = p.getMediaItemAt(index)
            Track(item.mediaId, "", item.mediaMetadata.title?.toString() ?: "Untitled",
                item.mediaMetadata.artist?.toString() ?: "", item.mediaMetadata.albumTitle?.toString() ?: "", 0, null, null)
        }
        mutableState.value = mutableState.value.copy(connected = true, playing = p.isPlaying,
            buffering = p.playbackState == Player.STATE_BUFFERING,
            currentId = p.currentMediaItem?.mediaId,
            title = p.mediaMetadata.title?.toString() ?: "No track selected",
            artist = p.mediaMetadata.artist?.toString() ?: "",
            repeatMode = p.repeatMode, shuffle = p.shuffleModeEnabled, album = p.mediaMetadata.albumTitle?.toString() ?: "", artworkUri = p.mediaMetadata.artworkUri?.toString(),
            positionMs = p.currentPosition.coerceAtLeast(0), durationMs = p.duration.coerceAtLeast(0), queue = queue)
    }
    fun play(tracks: List<Track>, id: String) {
        val index = QueueRules.selectedIndex(tracks.map { it.id }, id) ?: return
        val p = controller ?: return
        mutableState.value = mutableState.value.copy(error = null)
        val items = tracks.map { track ->
            MediaItem.Builder().setMediaId(track.id).setUri(track.uri).setMimeType(track.mimeType)
                .setMediaMetadata(MediaMetadata.Builder().setTitle(track.title).setArtist(track.artist)
                    .setAlbumTitle(track.album).setExtras(Bundle().apply {putLong("startFrame",track.startFrame);putLong("endFrame",track.endFrame ?: -1);putInt("sourceRate",track.sampleRate);putLong("startMs",if(track.sampleRate>0) track.startFrame*1000/track.sampleRate else 0); putLong("endMs",if(track.sampleRate>0 && track.endFrame!=null) track.endFrame*1000/track.sampleRate else -1)}).setArtworkUri(track.artworkUri?.let(Uri::parse)).build()).build()
        }
        p.setMediaItems(items, index, 0); p.prepare(); p.play()
    }
    fun toggle() { controller?.let { if (it.playWhenReady) it.pause() else { if (it.playbackState == Player.STATE_IDLE) it.prepare(); it.play() } } }
    fun seek(position: Long) { controller?.let { it.seekTo(QueueRules.seekPosition(position, it.duration)) } }
    fun next() { controller?.let { if (it.hasNextMediaItem()) it.seekToNextMediaItem() } }
    fun previous() { controller?.seekToPrevious() }
    fun selectQueue(index: Int) { controller?.let { if (index in 0 until it.mediaItemCount) { it.seekToDefaultPosition(index); it.prepare(); it.play() } } }
    fun repeat() {controller?.let {it.repeatMode=(it.repeatMode+1)%3}}
    fun shuffle() {controller?.let {it.shuffleModeEnabled=!it.shuffleModeEnabled}}
    fun close() { closed = true; ticker.cancel(); controller?.removeListener(listener); MediaController.releaseFuture(future); controller = null }
}
