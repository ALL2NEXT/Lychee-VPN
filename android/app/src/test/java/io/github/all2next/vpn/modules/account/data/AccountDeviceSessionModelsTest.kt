package io.github.all2next.vpn.modules.account.data

import com.google.gson.Gson
import io.github.all2next.vpn.modules.account.api.AccountDeviceInfo
import io.github.all2next.vpn.modules.account.data.model.AccountDevicesResponse
import io.github.all2next.vpn.modules.account.data.model.AccountLoginResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class AccountDeviceSessionModelsTest {
    private val gson = Gson()

    @Test
    fun loginLimitResponseParsesChallengeAndDeviceChoices() {
        val token = "a".repeat(43)
        val response = gson.fromJson(
            """{"ok":false,"error":"device_limit_reached","challengeToken":"$token","expiresAt":"2026-12-07T10:05:00.000Z","quota":{"enabled":true,"currentDevices":3,"maxDevices":3,"requiredSignOutCount":1},"devices":[{"id":12,"brand":"Google","model":"Pixel","androidVersion":"16","androidSdk":36,"appVersion":"4.1.0","loginAt":"2026-12-01T10:00:00.000Z","lastActiveAt":"2026-12-07T09:55:00.000Z","isCurrentDevice":false}]}""",
            AccountLoginResponse::class.java
        )

        assertEquals("device_limit_reached", response.error)
        assertEquals(token, response.challengeToken)
        assertEquals(1, response.quota?.requiredSignOutCount)
        val device = response.devices?.single()
        assertEquals(12L, device?.id)
        assertEquals("2026-12-01T10:00:00.000Z", device?.loginAt)
        assertEquals("2026-12-07T09:55:00.000Z", device?.lastActiveAt)
    }

    @Test
    fun deviceListQuotaAndRicherSessionFieldsParse() {
        val response = gson.fromJson(
            """{"ok":true,"quota":{"enabled":false,"currentDevices":7,"maxDevices":null,"requiredSignOutCount":0},"devices":[{"id":4,"brand":"Samsung","model":"S24","loginAt":"2026-12-01T00:00:00.000Z","lastActiveAt":"2026-12-06T22:00:00.000Z","isCurrentDevice":true}]}""",
            AccountDevicesResponse::class.java
        )

        assertEquals(7, response.quota?.currentDevices)
        assertNull(response.quota?.maxDevices)
        assertFalse(response.quota?.enabled ?: true)
        assertEquals("2026-12-06T22:00:00.000Z", response.devices?.single()?.lastActiveAt)
    }
}
