package io.github.all2next.vpn.core.platform.process

import android.net.LocalSocket

/** One authenticated WATCH connection per runner, including temporary node-test runners. */
internal class NativeRunnerControl {
    private val writeLock = Any()
    @Volatile private var socket: LocalSocket? = null

    fun watch(connection: LocalSocket) {
        connection.soTimeout = 0
        socket = connection
        try {
            connection.inputStream.read()
        } finally {
            if (socket === connection) socket = null
        }
    }

    fun send(command: String): Boolean {
        if (command.isBlank() || command.any { it == '\n' || it == '\r' }) return false
        return synchronized(writeLock) {
            val connection = socket ?: return@synchronized false
            runCatching {
                connection.outputStream.write((command + "\n").toByteArray(Charsets.UTF_8))
            }.isSuccess
        }
    }
}
