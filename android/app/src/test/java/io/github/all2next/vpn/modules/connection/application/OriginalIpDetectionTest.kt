package io.github.all2next.vpn.modules.connection.application

import io.github.all2next.vpn.modules.connection.api.IpAddressDetectionStatus
import io.github.all2next.vpn.modules.connection.api.IpAddressProbeResult
import io.github.all2next.vpn.modules.connection.api.IpAddressSnapshot
import io.github.all2next.vpn.shared.model.IpAddressTestSettings
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class OriginalIpDetectionTest {
    @Test fun warmedCacheAddsZeroWaitAndReusesOneProbe() = runTest {
        var lookups = 0
        val detector = OriginalIpDetection<String>(backgroundScope, { true }) { _, _ ->
            lookups++
            delay(25)
            wifiResult
        }
        detector.refresh("wifi", settings)
        advanceTimeBy(25)
        runCurrent()
        val clickedAt = testScheduler.currentTime
        detector.await("wifi", settings)
        assertEquals(wifiResult, detector.snapshot.value)
        assertEquals(0L, testScheduler.currentTime - clickedAt)
        assertEquals(1, lookups)
    }

    @Test fun slowWarmupAddsOnly300msAndFinishesForTheDisplay() = runTest {
        var lookups = 0
        val detector = OriginalIpDetection<String>(backgroundScope, { true }) { _, _ ->
            lookups++
            delay(1_000)
            wifiResult
        }
        detector.refresh("wifi", settings)
        var readyAt: Long? = null
        launch {
            detector.await("wifi", settings)
            readyAt = testScheduler.currentTime
        }
        advanceTimeBy(299)
        runCurrent()
        assertNull(readyAt)
        advanceTimeBy(1)
        runCurrent()
        assertEquals(300L, readyAt)
        assertEquals(IpAddressDetectionStatus.CHECKING, detector.snapshot.value.status)
        advanceTimeBy(700)
        runCurrent()
        assertEquals(wifiResult, detector.snapshot.value)
        assertEquals(1, lookups)
    }

    @Test fun wifiToMobileRejectsOldResultsEvenWhenProbeCompletesAfterCancellation() = runTest {
        var network = "wifi"
        val detector = OriginalIpDetection<String>(backgroundScope, { it == network }) { link, _ ->
            if (link == "wifi") withContext(NonCancellable) { delay(100); wifiResult }
            else { delay(10); mobileResult }
        }
        detector.refresh("wifi", settings)
        runCurrent()
        network = "mobile"
        detector.invalidateIfChanged(settings)
        assertEquals(IpAddressDetectionStatus.NOT_CHECKED, detector.snapshot.value.status)
        detector.refresh("mobile", settings)
        advanceTimeBy(100)
        runCurrent()
        assertEquals(mobileResult, detector.snapshot.value)
    }

    @Test fun returningToForegroundAfterExpiryRefreshesTheSamePhysicalLink() = runTest {
        var lookups = 0
        val detector = OriginalIpDetection<String>(backgroundScope, { true }, { testScheduler.currentTime }) { _, _ ->
            lookups++
            wifiResult
        }
        detector.refresh("wifi", settings)
        runCurrent()
        advanceTimeBy(299_999)
        assertNull(detector.refresh("wifi", settings))
        advanceTimeBy(1)
        assertNotNull(detector.refresh("wifi", settings))
        runCurrent()
        assertEquals(2, lookups)
        assertEquals(wifiResult, detector.snapshot.value)
    }

    private val settings = IpAddressTestSettings.DEFAULT
    private val wifiResult = IpAddressSnapshot(
        IpAddressDetectionStatus.COMPLETE, listOf(IpAddressProbeResult("probe", "192.0.2.1"))
    )
    private val mobileResult = IpAddressSnapshot(
        IpAddressDetectionStatus.COMPLETE, listOf(IpAddressProbeResult("probe", "192.0.2.2"))
    )
}
