package io.github.all2next.vpn.core.platform.process

import android.net.LocalSocket

/** One authenticated WATCH connection per runner, including temporary node-test runners. */
internal object NativeRunnerControl {
    fun watch(connection: LocalSocket) {
        connection.soTimeout = 0
        connection.inputStream.read()
    }
}
