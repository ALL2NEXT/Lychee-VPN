package io.github.all2next.vpn.core.engine

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.util.concurrent.atomic.AtomicLong

/** Serializes native ownership and invalidates work as soon as stop is requested. */
internal class CoreSessionController {
    private val mutex = Mutex()
    private val generation = AtomicLong()
    @Volatile private var running: CoreSession? = null

    val current: CoreSession? get() = running

    fun invalidate(): Long = generation.incrementAndGet()
    fun isCurrent(ticket: Long): Boolean = generation.get() == ticket

    suspend fun replace(ticket: Long, start: suspend () -> CoreSession): CoreSession = mutex.withLock {
        checkCurrent(ticket)
        closeCurrent()
        val session = start()
        running = session
        try {
            currentCoroutineContext().ensureActive()
            checkCurrent(ticket)
        } catch (cancelled: CancellationException) {
            withContext(NonCancellable) {
                try {
                    closeCurrent()
                } catch (error: Exception) {
                    cancelled.addSuppressed(error)
                }
            }
            throw cancelled
        }
        session
    }

    suspend fun stop() = mutex.withLock { closeCurrent() }

    private fun closeCurrent() {
        val previous = running
        previous?.close()
        running = null
    }

    private fun checkCurrent(ticket: Long) {
        if (!isCurrent(ticket)) throw CancellationException("连接请求已取消")
    }
}
