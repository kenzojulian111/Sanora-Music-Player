package com.sonora.data

internal object InitialLibraryScanPolicy {
    fun shouldRunInitialScan(trackCount: Int, savedFolderCount: Int): Boolean =
        trackCount == 0 && savedFolderCount > 0
}
