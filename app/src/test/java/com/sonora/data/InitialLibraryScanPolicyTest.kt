package com.sonora.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InitialLibraryScanPolicyTest {
    @Test fun scansAnEmptyCacheOnlyWhenAFolderIsSaved() {
        assertTrue(InitialLibraryScanPolicy.shouldRunInitialScan(trackCount = 0, savedFolderCount = 1))
        assertTrue(InitialLibraryScanPolicy.shouldRunInitialScan(trackCount = 0, savedFolderCount = 3))
        assertFalse(InitialLibraryScanPolicy.shouldRunInitialScan(trackCount = 0, savedFolderCount = 0))
    }

    @Test fun cachedTracksSuppressStartupScanEvenWhenFoldersExist() {
        assertFalse(InitialLibraryScanPolicy.shouldRunInitialScan(trackCount = 1, savedFolderCount = 1))
        assertFalse(InitialLibraryScanPolicy.shouldRunInitialScan(trackCount = 475, savedFolderCount = 2))
    }
}
