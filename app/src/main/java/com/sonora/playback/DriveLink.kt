package com.sonora.playback

/**
 * Google Drive shared-file links pasted into search. The file id is lifted
 * out of the common Drive URL shapes and turned into the direct-download
 * URL Media3 can stream. The file must be shared as "anyone with the link".
 */
object DriveLink {
    private val FILE_ID = Regex("/file/d/([A-Za-z0-9_-]{10,})")
    private val QUERY_ID = Regex("[?&]id=([A-Za-z0-9_-]{10,})")
    private val BARE_ID = Regex("^([A-Za-z0-9_-]{20,})$")

    fun parseId(input: String): String? {
        val text = input.trim()
        if (text.isEmpty()) return null
        FILE_ID.find(text)?.let { return it.groupValues[1] }
        if (text.contains("drive.google.com") || text.contains("drive.usercontent.google.com")) {
            QUERY_ID.find(text)?.let { return it.groupValues[1] }
        }
        return BARE_ID.matchEntire(text)?.groupValues?.get(1)
    }

    private val FOLDER_ID = Regex("/drive/folders/([A-Za-z0-9_-]{10,})")

    /** Folder id from a `/drive/folders/<id>` link, or null for file links/text. */
    fun parseFolderId(input: String): String? =
        FOLDER_ID.find(input.trim())?.groupValues?.get(1)

    fun downloadUrl(id: String): String =
        "https://drive.usercontent.google.com/download?id=$id&export=download&confirm=t"

    fun trackUri(id: String): String = "drive://$id"
}
