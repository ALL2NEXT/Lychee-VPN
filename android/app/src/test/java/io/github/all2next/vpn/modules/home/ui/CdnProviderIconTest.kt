package io.github.all2next.vpn.modules.home.ui

import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CdnProviderIconTest {
    @Test fun everyBundledProviderHasItsOwnIcon() {
        val providers = checkNotNull(javaClass.getResourceAsStream("/cdn-ip-ranges.json")).bufferedReader().use {
            JsonParser.parseReader(it).asJsonObject.getAsJsonObject("providers").keySet()
        }
        val icons = providers.map { checkNotNull(cdnIconResource(it)) { it } }
        assertEquals(providers.size, icons.distinct().size)
        assertNull(cdnIconResource(null))
    }
}
