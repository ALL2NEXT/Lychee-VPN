package io.github.all2next.vpn.modules.home.ui

import com.google.gson.JsonParser
import io.github.all2next.vpn.modules.node.api.cdnNetworkBrand
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CdnProviderIconTest {
    @Test fun everyBundledProviderHasItsOwnIcon() {
        val providers = checkNotNull(javaClass.getResourceAsStream("/cdn-ip-ranges.json")).bufferedReader().use {
            JsonParser.parseReader(it).asJsonObject.getAsJsonObject("providers").keySet()
        }
        val icons = providers.map { checkNotNull(cdnNetworkBrand(it)?.logo) { it } }
        assertEquals(providers.size, icons.distinct().size)
        assertNull(cdnNetworkBrand(null))
    }
}
