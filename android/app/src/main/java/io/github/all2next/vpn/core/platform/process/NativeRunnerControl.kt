package io.github.all2next.vpn.core.platform.process

import android.net.LocalSocket
import com.google.gson.JsonObject
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

internal data class NativeResourceSample(val cpuMillis: Long?, val pssKiB: Long?)

/** One authenticated WATCH connection per runner, including temporary node-test runners. */
internal class NativeRunnerControl {
    private val writeLock = Any()
    private val sequence = AtomicLong()
    private val pending = AtomicReference<Request?>()
    @Volatile private var socket: LocalSocket? = null

    fun started() { active.update { it + this } }

    fun exited() { active.update { it - this } }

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

    suspend fun sample(cpu: Boolean, pss: Boolean): NativeResourceSample? {
        val metrics = when {
            cpu && pss -> "BOTH"
            cpu -> "CPU"
            else -> "PSS"
        }
        val request = Request(sequence.incrementAndGet())
        if (!pending.compareAndSet(null, request)) return null
        return try {
            if (!send("RUNTIME ${request.id} $metrics")) null
            else withTimeoutOrNull(500) { request.result.await() }
        } finally {
            pending.compareAndSet(request, null)
        }
    }

    fun record(event: JsonObject) {
        val request = pending.get() ?: return
        if (event.longOrNull("request") != request.id) return
        request.result.complete(
            NativeResourceSample(
                cpuMillis = event.longOrNull("cpuMs")?.takeIf { it >= 0 },
                pssKiB = event.longOrNull("pssKiB")?.takeIf { it > 0 }
            )
        )
    }

    private fun JsonObject.longOrNull(key: String): Long? =
        runCatching { get(key)?.asLong }.getOrNull()

    private class Request(val id: Long, val result: CompletableDeferred<NativeResourceSample> = CompletableDeferred())

    companion object {
        private val active = MutableStateFlow<List<NativeRunnerControl>>(emptyList())
        val running = active.asStateFlow()
    }
}
