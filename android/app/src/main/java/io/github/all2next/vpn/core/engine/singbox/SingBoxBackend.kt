package io.github.all2next.vpn.core.engine.singbox

import android.content.Context
import io.github.all2next.vpn.core.engine.ConfigFailure
import org.json.JSONObject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import io.github.all2next.vpn.core.engine.CoreBackend
import io.github.all2next.vpn.core.engine.CoreCapabilities
import io.github.all2next.vpn.core.engine.generateChecked
import io.github.all2next.vpn.core.engine.CoreRequest
import io.github.all2next.vpn.core.engine.CoreSession
import io.github.all2next.vpn.core.engine.PreparedCore
import io.github.all2next.vpn.shared.model.NodeType
import io.github.all2next.vpn.shared.model.ProxyCore
import io.github.all2next.vpn.core.platform.vpn.TunProvider
import io.github.all2next.vpn.core.platform.process.CapturedProcess
import io.github.all2next.vpn.core.platform.process.startWithCapturedOutput
import io.github.all2next.vpn.core.platform.process.awaitExit
import io.github.all2next.vpn.core.platform.process.isRunningCompat
import io.github.all2next.vpn.core.platform.process.terminateCompat
import io.github.all2next.vpn.core.engine.assets.RuleManager
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit

internal class SingBoxBackend : CoreBackend {
    override val id = ProxyCore.SING_BOX
    override val capabilities = CoreCapabilities(
        NodeType.entries.filterNot { it == NodeType.UNKNOWN || it == NodeType.MASQUE }.toSet()
    )

    override suspend fun prepare(context: Context, request: CoreRequest): PreparedCore = withContext(Dispatchers.IO) {
        val config = generateChecked(id) {
            val generator = SingBoxConfigGenerator()
            if (request.isVpn) {
                RuleManager.ensureRuleSets(context)
                val settings = request.settings!!
                generator.generateConfig(
                    request.outboundNodes.ifEmpty { listOf(request.node) },
                    request.node.id,
                    settings.proxyMode,
                    ipFamilySettings = settings.ipFamilySettings,
                    internalSocksEndpoint = request.endpoint,
                    lanInbound = settings.lanInbound,
                    dnsSettings = settings.dnsSettings,
                    smartRoutingSettings = settings.smartRoutingSettings,
                    hysteriaUpMbps = request.hysteriaUpMbps,
                    hysteriaDownMbps = request.hysteriaDownMbps,
                    ruleSetDirectory = RuleManager.ruleSetDirectory(context),
                    ruleSetUrls = RuleManager.ruleSetUrls(),
                    failoverProbeEndpoints = request.failoverProbeEndpoints,
                    coreTun = request.coreTun(id),
                    coreTunStack = request.inboundMode(id).singBoxStack
                )
            } else {
                generator.generateTestConfig(
                    request.node, request.socksPort,
                    request.hysteriaUpMbps, request.hysteriaDownMbps
                )
            }
        }
        validate(context, config)
        PreparedCore(id, request, config)
    }

    override suspend fun start(
        context: Context,
        scope: CoroutineScope,
        prepared: PreparedCore,
        tunProvider: TunProvider?,
        onFailure: (String) -> Unit
    ): CoreSession = withContext(Dispatchers.IO) {
        require(prepared.core == id)
        SingBoxNativeSession(context, prepared.request.endpoint, onFailure)
            .start(prepared.config, tunProvider, prepared.coreTun)
    }

    override fun validate(context: Context, config: String) {
        val file = File(context.cacheDir, "sing-box-check-${UUID.randomUUID()}.json")
        val outputFile = File(context.cacheDir, "sing-box-check-${UUID.randomUUID()}.log")
        var captured: CapturedProcess? = null
        try {
            file.writeText(config, Charsets.UTF_8)
            val executable = File(context.applicationInfo.nativeLibraryDir, "libsingbox.so")
            if (!executable.isFile) throw ConfigFailure(id, "CORE_UNAVAILABLE", "not found")
            val checking = ProcessBuilder(
                executable.absolutePath,
                "--check",
                "--config", file.absolutePath,
                "--directory", context.filesDir.absolutePath
            ).directory(context.filesDir)
                .startWithCapturedOutput(outputFile)
            captured = checking
            val process = checking.process
            val finished = process.awaitExit(15, TimeUnit.SECONDS)
            if (finished) checking.awaitOutput()
            val exitCode = if (finished) process.exitValue() else null
            val output = outputFile.takeIf(File::isFile)
                ?.readText(Charsets.UTF_8)
                ?.trim()
                .orEmpty()
            if (!finished || exitCode != 0) {
                // 核心优先输出 JSON 日志，提取 message 后展示关键失败原因。
                val detail = output.lineSequence().mapNotNull { line ->
                    runCatching {
                        JSONObject(line).optString("message").takeIf(String::isNotBlank)
                    }.getOrNull()
                }.firstOrNull() ?: output.takeLast(2000).ifBlank { "<no runner output>" }
                throw ConfigFailure(id, "CONFIG_VALIDATION_FAILED", if (finished) detail else "timeout")
            }
        } finally {
            try {
                captured?.let { checking ->
                    val process = checking.process
                    if (process.isRunningCompat) {
                        process.terminateCompat(force = true)
                        process.awaitExit(3, TimeUnit.SECONDS)
                    }
                    checking.awaitOutput()
                }
            } finally {
                file.delete()
                outputFile.delete()
            }
        }
    }
}
