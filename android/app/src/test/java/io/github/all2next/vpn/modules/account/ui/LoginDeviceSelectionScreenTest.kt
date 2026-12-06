package io.github.all2next.vpn.modules.account.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class LoginDeviceSelectionScreenTest {
    @Test
    fun updatedDeviceListRemovesSelectionsForUnavailableDevices() {
        val selected = setOf(11L, 12L, 13L)

        assertEquals(setOf(12L, 13L), retainAvailableDeviceSelections(selected, setOf(12L, 13L, 14L)))
        assertEquals(emptySet<Long>(), retainAvailableDeviceSelections(selected, emptySet()))
    }
}
