package com.sonora

import com.sonora.data.UpdateChecker
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateCheckerTest {
    @Test fun newerVersionsAreDetected() {
        assertTrue(UpdateChecker.isNewer("v1.2.4", "1.2.3"))
        assertTrue(UpdateChecker.isNewer("v1.3.0", "1.2.3"))
        assertTrue(UpdateChecker.isNewer("1.10.0", "1.2.3"))
        assertTrue(UpdateChecker.isNewer("v2", "1.9.9"))
    }

    @Test fun sameOrOlderVersionsAreNotUpdates() {
        assertFalse(UpdateChecker.isNewer("v1.2.3", "1.2.3"))
        assertFalse(UpdateChecker.isNewer("v1.2.2", "1.2.3"))
        assertFalse(UpdateChecker.isNewer("v1.2", "1.2.0"))
        assertFalse(UpdateChecker.isNewer("v1.2.3-beta", "1.2.3"))
    }
}
