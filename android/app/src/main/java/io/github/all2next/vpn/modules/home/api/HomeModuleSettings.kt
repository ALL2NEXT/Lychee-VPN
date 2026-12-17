package io.github.all2next.vpn.modules.home.api

import io.github.all2next.vpn.shared.model.SpeedTestCategory
import io.github.all2next.vpn.shared.model.SpeedTestStage

/** 首页模块的显示和自动测试开关。 */
data class HomeModuleSettings(
    val showIpAddressTest: Boolean = true,
    val showEntryTest: Boolean = true,
    val autoLinkTest: Boolean = false,
    val autoIpTest: Boolean = false
) {
    internal fun automaticStages(displayed: List<SpeedTestStage>, hasUnlockServices: Boolean) =
        displayed.filter { stage ->
            when (stage.category) {
                SpeedTestCategory.LINK_QUALITY -> autoLinkTest
                SpeedTestCategory.IP_QUALITY -> autoIpTest && hasUnlockServices
            }
        }

    companion object {
        val DEFAULT = HomeModuleSettings()
    }
}
