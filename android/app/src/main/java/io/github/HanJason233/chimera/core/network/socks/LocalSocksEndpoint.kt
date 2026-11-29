package io.github.HanJason233.chimera.core.network.socks

data class SocksCredentials(val username: String, val password: String) {
    init {
        require(username.isNotEmpty() && password.isNotEmpty())
        require(username.toByteArray(Charsets.UTF_8).size <= 255)
        require(password.toByteArray(Charsets.UTF_8).size <= 255)
    }
}

data class LocalSocksEndpoint(
    val address: String,
    val port: Int,
    val credentials: SocksCredentials? = null
) {
    init {
        require(address == LOOPBACK) { "Only a loopback SOCKS endpoint is supported" }
        require(port in 1..65_535) { "Invalid local SOCKS port" }
    }

    companion object {
        const val LOOPBACK = "127.0.0.1"
        fun unauthenticated(port: Int) = LocalSocksEndpoint(LOOPBACK, port)
    }
}
