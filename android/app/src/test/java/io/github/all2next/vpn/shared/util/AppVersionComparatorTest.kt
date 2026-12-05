package io.github.all2next.vpn.shared.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppVersionComparatorTest {
    @Test
    fun semverBaselineIsNewerThanLegacyCalVer() {
        assertTrue(compareAppVersions("1.0.0", "26.12.0")!! > 0)
        assertTrue(compareAppVersions("1.0.0", "26.12.999999")!! > 0)
        assertTrue(compareAppVersions("26.12.0", "1.0.0")!! < 0)
        assertTrue(compareAppVersions("1.0.0", "1.0.0") == 0)
    }

    @Test
    fun comparesLegacyAndSemanticComponentsNumerically() {
        assertTrue(compareAppVersions("27.1.0", "26.12.99")!! > 0)
        assertTrue(compareAppVersions("27.10.0", "27.2.0")!! > 0)
        assertTrue(compareAppVersions("26.12.10", "26.12.9")!! > 0)
        assertTrue(compareAppVersions("26.12.100", "26.12.99")!! > 0)
    }

    @Test
    fun rejectsSemVerPreReleaseSuffixes() {
        assertNull(compareAppVersions("27.0.0-rc.1", "27.0.0"))
    }

    @Test
    fun treatsMissingTrailingComponentsAsZero() {
        assertEquals(0, compareAppVersions("1.0", "1.0.0"))
    }
}
