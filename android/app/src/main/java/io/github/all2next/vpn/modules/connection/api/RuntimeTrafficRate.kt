package io.github.all2next.vpn.modules.connection.api

internal data class RuntimeTrafficRate(
    val uploadBytesPerSecond: Double,
    val downloadBytesPerSecond: Double
)
