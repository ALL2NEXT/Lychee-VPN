package io.github.all2next.vpn.shared.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppVersionComparatorTest {
    @Test
    fun comparesVersionComponentsNumerically() {
        assertEquals(0, compareAppVersions("1.0.0", "1.0.0"))
        assertTrue(compareAppVersions("2.0.0", "1.99.99")!! > 0)
        assertTrue(compareAppVersions("1.10.0", "1.2.0")!! > 0)
        assertTrue(compareAppVersions("1.2.100", "1.2.99")!! > 0)
        assertTrue(compareAppVersions("1.2.9", "1.2.10")!! < 0)
    }

    @Test
    fun rejectsSemVerPreReleaseSuffixes() {
        assertNull(compareAppVersions("2.0.0-rc.1", "2.0.0"))
    }

    @Test
    fun treatsMissingTrailingComponentsAsZero() {
        assertEquals(0, compareAppVersions("1.0", "1.0.0"))
    }
}
