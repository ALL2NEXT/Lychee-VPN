package io.github.all2next.vpn.modules.connection.session

import io.github.all2next.vpn.core.engine.ClashEndpoint
import io.github.all2next.vpn.modules.connection.api.ConnectionProblem
import io.github.all2next.vpn.modules.node.api.ConnectionNodeInventory
import io.github.all2next.vpn.shared.model.ConnectionPool
import io.github.all2next.vpn.shared.model.ConnectionRuntime
import io.github.all2next.vpn.shared.model.ConnectionSettings
import io.github.all2next.vpn.shared.model.ConnectionTarget
import io.github.all2next.vpn.shared.model.NodeGroupKey
import io.github.all2next.vpn.shared.model.ProxyMode
import io.github.all2next.vpn.shared.model.RoutingModes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Owns the Clash API state for the single connection group loaded in the running core. */
internal class RuntimeSession(
    private val id: Long,
    private val api: ClashEndpoint,
    private val inventory: ConnectionNodeInventory,
    private val pool: ConnectionPool,
    private val settings: ConnectionSettings,
    private val activeGroup: NodeGroupKey,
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

    suspend fun initialize(persist: Boolean): ConnectionRuntime {
        api.awaitReady()
        if (api.modes(modes.lan != null) != modes) api.changeModes(modes)
        val state = if (pool.nodes.isEmpty()) {
            ConnectionRuntime(pool, selectorTarget = "")
        } else {
            api.select(pool, pool.defaultSelectorTarget)
        }
        previousDelays = state.delays.keys
        if (persist && pool.nodes.isNotEmpty()) saveConfirmed(state)
        return state
    }

    suspend fun select(target: ConnectionTarget): ConnectionRuntime = lock.withLock {
        if (pool.nodes.isEmpty()) error("当前分组没有可用节点")
        val selector = when {
            target.automatic == true || target.nodeId != null ->
                pool.resolveSelector(target)
            target.automatic == false -> {
                val currentExit = runCatching { api.read(pool).exit()?.id }.getOrNull()
                pool.resolveSelector(target, currentExit)
            }
            else -> pool.resolveSelector(target)
        }
        val state = api.select(pool, selector)
        publish(state)
        saveConfirmed(state)
        state
    }

    fun start(parent: CoroutineScope): Job {
        val job = SupervisorJob(parent.coroutineContext[Job])
        val scope = CoroutineScope(parent.coroutineContext + job)
        val changes = Channel<Pair<ProxyMode, Boolean>>(Channel.UNLIMITED)
        connection.changeMode = { mode, lan -> changes.trySend(mode to lan) }
        scope.launch {
            for ((mode, lan) in changes) lock.withLock {
                if (pool.nodes.isEmpty() && mode != ProxyMode.DIRECT) {
                    withContext(Dispatchers.Main) {
                        connection.report(ConnectionProblem.NO_NODES)
                    }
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
                    reconcileModes()
                    withContext(Dispatchers.Main) {
                        connection.report(ConnectionProblem.MODE_FAILED)
                    }
                }
            }
        }
        scope.launch {
            inventory.observe(activeGroup, standaloneId).catch {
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

    private suspend fun saveConfirmed(state: ConnectionRuntime) {
        val manualNodeId = if (state.automatic) pool.selectedNodeId else state.exit()?.id
        inventory.saveConnectionState(activeGroup, manualNodeId, state.automatic)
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
        val state = if (pool.nodes.isEmpty()) {
            ConnectionRuntime(pool, selectorTarget = "")
        } else runCatching { api.read(pool) }.getOrElse {
            ConnectionRuntime(pool, "", reachable = false)
        }
        publish(state)
    }

    private suspend fun publish(state: ConnectionRuntime) {
        if (state.reachable) {
            failed = (failed + previousDelays) - state.delays.keys
            previousDelays = state.delays.keys
        }
        val active = if (state.reachable) {
            runCatching { api.activeExits(pool) }.getOrDefault(emptySet())
        } else {
            emptySet()
        }
        val result = state.copy(
            pending = pending,
            activeExits = active,
            unavailable = if (state.reachable) failed else emptySet()
        )
        withContext(Dispatchers.Main) {
            connection.publish(id, result)
            onRoute(state.exit()?.name ?: "等待内核状态", modes.phone)
        }
    }
}
