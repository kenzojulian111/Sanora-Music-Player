package com.sonora.data

data class Track(val id: String, val uri: String, val title: String, val artist: String, val album: String,
 val durationMs: Long, val mimeType: String?, val artworkUri: String?, val sampleRate: Int=0,
 val bitDepth: Int?=null, val channelCount: Int=0, val folder: String="", val startFrame: Long=0,
 val endFrame: Long?=null, val lyrics: String?=null, val pictureOffset: Long?=null, val pictureLength: Int=0,
 val totalSamples: Long=0, val fileSize: Long=0, val albumArtist: String="", val trackNumber: Int?=null,val genre: String="",val year: String?=null,
 val modified: Long=0,val discNumber: Int?=null,val discTotal: Int?=null,val replayGainTrack: String?=null,val replayGainAlbum: String?=null,val addedAt: Long=0,
 val videoUri: String?=null, val isDownloaded: Boolean=false) {
 val bitrate: Long? get()=if(fileSize>0 && durationMs>0 && startFrame==0L && endFrame==null) fileSize*8/durationMs else null
 val hasVideo: Boolean get() = isYtmMusicVideo()
}

/** Only an explicit marker for this exact stream can enable video. Downloaded files may reuse its ID. */
internal fun Track.isYtmMusicVideo(): Boolean =
    !isDownloaded && videoUri == uri && uri.isYtmSourceFor(id)

internal fun String.isYtmSourceFor(trackId: String): Boolean =
    trackId.startsWith("ytm:") && trackId.length > 4 && this == "ytm://watch/${trackId.substring(4)}"
