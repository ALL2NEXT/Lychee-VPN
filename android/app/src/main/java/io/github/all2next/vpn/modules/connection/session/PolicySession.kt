package io.github.all2next.vpn.modules.connection.session

import io.github.all2next.vpn.core.engine.ClashEndpoint
import io.github.all2next.vpn.modules.connection.api.ConnectionProblem
import io.github.all2next.vpn.modules.node.api.ConnectionNodeInventory
import io.github.all2next.vpn.shared.model.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** One control channel per running process. Never infer a live choice from settings. */
internal class PolicySession(
    private val id: Long,
    private val api: ClashEndpoint,
    private val inventory: ConnectionNodeInventory,
    private val pool: PolicyPool,
    private val settings: PolicySettings,
    private val standaloneId: String?,
    private val connection: ConnectionLifecycle,
    private var modes: RoutingModes,
    private val saveModes: suspend (RoutingModes) -> Unit,
    private val onRoute: (String, ProxyMode) -> Unit
) {
    private val lock = Mutex()
    private var pending = false
    private var failed = emptySet<String>()
    private var previousDelays = emptySet<String>()

    suspend fun initialize(persist: Boolean): PolicyRuntime {
        api.awaitReady()
        if (api.modes(modes.lan != null) != modes) api.changeModes(modes)
        val state = api.select(pool, settings.saved)
        previousDelays = state.delays.keys
        if (persist) inventory.saveSelectors(state.selectors)
        return state
    }

    fun start(parent: CoroutineScope): Job {
        val job = SupervisorJob(parent.coroutineContext[Job])
        val scope = CoroutineScope(parent.coroutineContext + job)
        // UI and notification actions arrive on Main. Keep their order even on a multi-thread IO dispatcher.
        val changes = Channel<Pair<ProxyMode, Boolean>>(Channel.UNLIMITED)
        connection.changeMode = { mode, lan -> changes.trySend(mode to lan) }
        scope.launch {
            for ((mode, lan) in changes) lock.withLock {
                if (pool.nodes.isEmpty() && mode != ProxyMode.DIRECT) {
                    withContext(Dispatchers.Main) { connection.report(ConnectionProblem.NO_NODES) }
                    return@withLock
                }
                try {
                    val before = api.modes(modes.lan != null)
                    val desired = if (lan) before.copy(lan = mode) else before.copy(phone = mode)
                    val actual = if (before == desired) before else api.changeModes(desired)
                    syncModes(actual)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // A lost PATCH response can mean success. Never infer a rollback from an IO error.
                    reconcileModes()
                    withContext(Dispatchers.Main) { connection.report(ConnectionProblem.MODE_FAILED) }
                }
            }
        }
        connection.switch = { revision, target ->
            scope.launch {
                lock.withLock {
                    if (!withContext(Dispatchers.Main) { connection.revision == revision }) return@withLock
                    try {
                        val state = api.select(pool, pool.selection(target))
                        publish(state)
                        if (target.path.isNotEmpty()) inventory.saveSelectors(state.selectors)
                        if (target.group != null && target.node != null) inventory.saveDirect(target.node.id, target.group)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        refresh()
                        withContext(Dispatchers.Main) {
                            if (connection.revision == revision) connection.report(ConnectionProblem.SWITCH_FAILED)
                        }
                    }
                }
            }
        }
        scope.launch {
            inventory.observe(standaloneId).catch {
                lock.withLock {
                    pending = true
                    refresh()
                }
            }.collect { (updated, latest) ->
                val test = latest.test
                val changed = !pool.sameConfiguration(updated) ||
                    settings.test.urlTestUrl != test.urlTestUrl ||
                    settings.test.policyIntervalSeconds != test.policyIntervalSeconds ||
                    settings.test.policyIdleSeconds != test.policyIdleSeconds ||
                    settings.test.policyToleranceMs != test.policyToleranceMs
                lock.withLock {
                    if (pending != changed) {
                        pending = changed
                        refresh()
                    }
                }
            }
        }
        scope.launch {
            while (isActive) {
                delay(3000)
                lock.withLock {
                    reconcileModes()
                    refresh()
                }
            }
        }
        return job
    }

    private suspend fun reconcileModes() {
        try {
            syncModes(api.modes(modes.lan != null))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Keep the last confirmed state until the next poll succeeds.
        }
    }

    private suspend fun syncModes(actual: RoutingModes) {
        if (actual == modes) return
        currentCoroutineContext().ensureActive()
        saveModes(actual)
        modes = actual
        withContext(Dispatchers.Main) {
            onRoute(connection.runtime.value?.exit()?.name ?: "等待内核状态", actual.phone)
        }
    }

    private suspend fun refresh() {
        val state = runCatching { api.read(pool) }.getOrElse {
            PolicyRuntime(pool, emptyMap(), emptyMap(), emptyMap(), reachable = false)
        }
        publish(state)
    }

    private suspend fun publish(state: PolicyRuntime) {
        if (state.reachable) {
            // No history at startup means unknown. A deleted prior result indicates a failed probe.
            failed = (failed + previousDelays) - state.delays.keys
            previousDelays = state.delays.keys
        }
        val active = if (state.reachable) runCatching { api.activeExits(pool) }.getOrDefault(emptySet()) else emptySet()
        val result = state.copy(pending = pending, activeExits = active,
            unavailable = if (state.reachable) failed else emptySet())
        withContext(Dispatchers.Main) {
            connection.publish(id, result)
            onRoute(state.exit()?.name ?: "等待内核状态", modes.phone)
        }
    }
}
