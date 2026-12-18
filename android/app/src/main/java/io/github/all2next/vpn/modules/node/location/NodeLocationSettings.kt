package io.github.all2next.vpn.modules.node.location

import android.content.Context
import io.github.all2next.vpn.core.engine.assets.RoutingAssetsRepository
import io.github.all2next.vpn.modules.node.data.NodeRepository
import java.io.File
import java.net.InetAddress
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

internal class NodeLocationSettings(
    private val context: Context,
    private val scope: CoroutineScope,
    private val repository: NodeRepository,
    private val resolve: suspend (String) -> List<InetAddress> = { resolveEntry(context, it) }
) {
    fun observeChanges() {
        scope.launch(Dispatchers.IO) {
            // 以数据库为唯一任务来源，避免部分订阅刷新取消其他来源的待分类节点。
            repository.all
                .map { nodes -> nodes.filter { it.country == null } }
                .distinctUntilChangedBy { nodes -> nodes.associate { it.id to it.server } }
                .conflate()
                .collect { pending ->
                    if (pending.isEmpty()) return@collect
                    delay(200)
                    // 写回期间合并通知，重新读取以排除已提交的节点。
                    val nodes = repository.all.first().filter { it.country == null }
                    if (nodes.isEmpty()) return@collect
                    val geo = File(RoutingAssetsRepository.assetDirectory(context), "geoip.dat")
                    if (!geo.isFile || geo.length() == 0L) {
                        RoutingAssetsRepository(context).initializeBundledAssets()
                    }
                    NodeLocationResolver.classify(
                        nodes,
                        resolve = resolve,
                        lookup = { XrayGeoIpDatabase.lookup(geo, it) },
                        write = repository::updateLocations
                    )
                }
        }
    }
}
