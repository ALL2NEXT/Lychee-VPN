package io.github.all2next.vpn.modules.home.data

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class IpWhoLookupTest {
    private fun ip(value: String) = checkNotNull(parseNumericAddress(value))

    @Test fun failureAndPartialResultsDoNotUseLocalData() = runBlocking {
        val missing = IpWhoLookup { throw IOException() }.lookup("8.8.8.8")
        assertEquals(IpMetadata(null, null, null), missing)
        val partial = IpWhoLookup { IpMetadata(null, 13335, null) }.lookup("1.1.1.1")
        assertEquals(IpMetadata(null, 13335, null), partial)
    }

    @Test fun cancellationDoesNotCacheFailure() = runBlocking {
        var calls = 0
        val client = IpWhoLookup {
            if (++calls == 1) awaitCancellation()
            IpMetadata("US", null, null)
        }
        val task = launch(start = CoroutineStart.UNDISPATCHED) { client.lookup("8.8.8.8") }
        task.cancelAndJoin()
        assertEquals("US", client.lookup("8.8.8.8").country)
    }

    @Test fun strictResponseValidationAndUnsignedAsn() {
        val addr = ip("2606:4700:4700::1111")
        val body = """{"success":true,"ip":"2606:4700:4700::1111","connection":{"asn":4294967295,"org":"Example"}}"""
        assertEquals(4294967295L, IpWhoLookup.parse(addr, body)?.asn)
        assertNull(IpWhoLookup.parse(addr, body.replace("4294967295", "4294967296"))?.asn)
        assertNull(IpWhoLookup.parse(ip("1.1.1.1"), body))
        assertNull(IpWhoLookup.parse(addr, "{"))
        assertNull(parseNumericAddress("example.com"))
    }

    @Test fun concurrentCacheAndFailureExpiry() = runBlocking {
        var now = 0L
        var calls = 0
        val client = IpWhoLookup({ now }) {
            delay(5)
            if (++calls == 1) throw IOException()
            IpMetadata("US", null, null)
        }
        for (addr in listOf("127.0.0.1", "10.1.2.3", "100.64.0.2", "fc00::1", "2001:db8::1")) {
            assertNull(client.get(ip(addr)))
        }
        val addr = ip("2606:4700:4700::1111")
        List(8) { async { client.get(addr) } }.awaitAll().forEach { assertNull(it) }
        assertEquals(1, calls)
        now = TimeUnit.SECONDS.toNanos(31)
        assertEquals("US", client.get(addr)?.country)
        assertEquals("US", client.get(ip("2606:4700:4700:0:0:0:0:1111"))?.country)
        assertEquals(2, calls)
    }
}
