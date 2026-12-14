package io.github.all2next.vpn.modules.home.api

/** 首页模块的独立显示开关。 */
data class HomeModuleSettings(
    val showIpAddressTest: Boolean = true,
    val showSelectedGroup: Boolean = true,
    val showSelectedNode: Boolean = true,
    val showEntryTest: Boolean = true
) {
    companion object {
        val DEFAULT = HomeModuleSettings()
    }
}
