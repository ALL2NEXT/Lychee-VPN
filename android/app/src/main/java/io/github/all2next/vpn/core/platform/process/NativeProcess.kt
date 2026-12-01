package io.github.all2next.vpn.core.platform.process

import android.os.Build
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** java.lang.Process timed wait/isAlive are API 26; the app also supports API 24/25. */
internal val Process.isRunningCompat: Boolean
    get() = try { exitValue(); false } catch (_: IllegalThreadStateException) { true }

internal fun Process.awaitExit(timeout: Long, unit: TimeUnit): Boolean {
    val deadline = System.nanoTime() + unit.toNanos(timeout)
    while (isRunningCompat) {
        val remaining = deadline - System.nanoTime()
        if (remaining <= 0) return false
        Thread.sleep(TimeUnit.NANOSECONDS.toMillis(remaining).coerceIn(1, 20))
    }
    return true
}

internal fun Process.terminateCompat(force: Boolean = false) {
    if (force && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) destroyForcibly() else destroy()
}

internal class CapturedProcess(val process: Process, private val pipeDrain: Thread? = null) {
    fun awaitOutput() {
        pipeDrain?.join(1_000)
    }
}

/** Redirect to a file while draining the pipe on Android versions without ProcessBuilder redirects. */
internal fun ProcessBuilder.startWithCapturedOutput(outputFile: File): CapturedProcess {
    redirectErrorStream(true)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        return CapturedProcess(redirectOutput(outputFile).start())
    }
    val output = outputFile.outputStream()
    val process = try {
        start()
    } catch (error: Exception) {
        output.close()
        throw error
    }
    val pipeDrain = thread(isDaemon = true, name = "vpn-core-check-output") {
        runCatching {
            output.use { destination ->
                process.inputStream.use { source -> source.copyTo(destination) }
            }
        }
    }
    return CapturedProcess(process, pipeDrain)
}
