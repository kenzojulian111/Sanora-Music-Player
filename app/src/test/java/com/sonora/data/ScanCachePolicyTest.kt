package com.sonora.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScanCachePolicyTest {
    private val cached = TrackEntity.from(
        Track("id","content://tree/id","title","artist","album",1000,"audio/flac",null,fileSize=512),
        modified=1_700_000_000_000,
    )

    @Test fun onlyStableNonzeroTimestampAndSameSizeReuseMetadata() {
        assertTrue(ScanCachePolicy.unchanged(cached,cached.modified,cached.fileSize))
        assertFalse(ScanCachePolicy.unchanged(cached,0,cached.fileSize))
        assertFalse(ScanCachePolicy.unchanged(cached,cached.modified+1,cached.fileSize))
        assertFalse(ScanCachePolicy.unchanged(cached,cached.modified,cached.fileSize+1))
        assertFalse(ScanCachePolicy.unchanged(null,cached.modified,cached.fileSize))
    }
}
