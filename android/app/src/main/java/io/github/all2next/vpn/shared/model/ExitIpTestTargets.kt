package io.github.all2next.vpn.shared.model

/** Exit checks must use the selected proxy even when rule routing is enabled. */
internal object ExitIpTestTargets {
    const val HOST = "ipwho.is"
    val hosts = listOf(HOST)
}
