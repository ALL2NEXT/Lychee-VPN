package io.github.all2next.vpn.shared.model

/** Exit checks must use the selected proxy even when smart routing is enabled. */
internal object ExitIpTestTargets {
    val hosts = listOf("ipwho.is", "iplark.com", "6.iplark.com")
}
