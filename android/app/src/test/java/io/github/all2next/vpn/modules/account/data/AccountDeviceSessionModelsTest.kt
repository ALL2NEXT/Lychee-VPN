package io.github.all2next.vpn.modules.account.data

import com.google.gson.Gson
import io.github.all2next.vpn.modules.account.data.model.AccountDevicesResponse
import org.junit.Assert.assertEquals
import org.junit.Test

class AccountDeviceSessionModelsTest {
    private val gson = Gson()

    @Test
    fun currentDeviceSessionFieldsParse() {
        val response = gson.fromJson(
            """{"ok":true,"devices":[{"id":4,"brand":"Samsung","model":"S24","loginAt":"2026-12-01T00:00:00.000Z","lastActiveAt":"2026-12-06T22:00:00.000Z","isCurrentDevice":true}]}""",
            AccountDevicesResponse::class.java
        )

        assertEquals("2026-12-06T22:00:00.000Z", response.devices?.single()?.lastActiveAt)
    }
}
