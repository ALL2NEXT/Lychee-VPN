package io.github.all2next.vpn.core.engine.xray

import com.google.gson.JsonParser
import io.github.all2next.vpn.core.platform.process.isRunningCompat
import io.github.all2next.vpn.core.platform.process.CapturedProcess
import io.github.all2next.vpn.core.platform.process.startWithCapturedOutput
import io.github.all2next.vpn.core.platform.process.awaitExit
import io.github.all2next.vpn.core.platform.process.terminateCompat

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import io.github.all2next.vpn.core.engine.*
import io.github.all2next.vpn.shared.model.Node
import io.github.all2next.vpn.shared.model.ProtocolCoreSettings
import io.github.all2next.vpn.shared.model.ProxyCore
import io.github.all2next.vpn.core.engine.assets.RoutingAssetsRepository
import io.github.all2next.vpn.core.platform.vpn.TunProvider
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit

internal class XrayBackend : CoreBackend {
    override val id = ProxyCore.XRAY
    override val capabilities = CoreCapabilities(ProtocolCoreSettings.XRAY_CAPABLE_PROTOCOLS.toSet())

    override suspend fun prepare(context: Context, request: CoreRequest): PreparedCore = withContext(Dispatchers.IO) {
        val config = generateChecked(id) { XrayVpnConfig.generate(request) }
        validate(context, config)
        PreparedCore(id, request, config)
    }

    override fun validate(context: Context, config: String) {
        val assetRepository = RoutingAssetsRepository(context)
        assetRepository.initializeBundledAssets()
        val assetDirectory = assetRepository.directory
        val requiredAssets = buildList {
            if (config.contains("geosite:")) add("geosite.dat")
            if (config.contains("geoip:")) add("geoip.dat")
            if (config.contains("ext:geoip-only-cn-private.dat:")) {
                add(RoutingAssetsRepository.GEOIP_CN_PRIVATE)
            }
        }
        val missingAssets = requiredAssets.distinct().filterNot { name ->
            File(assetDirectory, name).let { it.isFile && it.length() > 0L }
        }
        check(missingAssets.isEmpty()) {
            "Xray 路由规则缺少 Geo 数据库：${missingAssets.joinToString()}，请到设置中的路由资源文件下载或导入"
        }
        val temporary = File(context.cacheDir, "xray-check-${UUID.randomUUID()}.json")
        val outputFile = File(context.cacheDir, "xray-check-${UUID.randomUUID()}.log")
        var captured: CapturedProcess? = null
        try {
            temporary.writeText(config, Charsets.UTF_8)
            val executable = File(context.applicationInfo.nativeLibraryDir, "libxray.so")
            if (!executable.isFile) throw ConfigFailure(id, "CORE_UNAVAILABLE", "not found")
            val processBuilder = ProcessBuilder(
                executable.absolutePath,
                "--check",
                "--config",
                temporary.absolutePath
            )
            processBuilder.environment()["XRAY_LOCATION_ASSET"] =
                assetDirectory.absolutePath
            val checking = processBuilder.startWithCapturedOutput(outputFile)
            captured = checking
            val process = checking.process
            val finished = process.awaitExit(15, TimeUnit.SECONDS)
            if (finished) checking.awaitOutput()
            val exitCode = if (finished) process.exitValue() else null
            if (!finished || exitCode != 0) {
                val output = outputFile.takeIf(File::isFile)
                    ?.readText(Charsets.UTF_8)
                    ?.trim()
                    .orEmpty()
                // Xray runner 会把核心输出封装成 JSON 事件，优先展示其中真正的错误消息。
                val detail = output.lineSequence().mapNotNull { line ->
                    runCatching {
                        JsonParser.parseString(line).asJsonObject
                            .get("message")?.takeIf { it.isJsonPrimitive }?.asString
                            ?.takeIf(String::isNotBlank)
                    }.getOrNull()
                }.firstOrNull() ?: output.ifBlank { "Xray 未提供错误详情" }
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
                temporary.delete()
                outputFile.delete()
            }
        }
    }

    override suspend fun start(context: Context, scope: CoroutineScope, prepared: PreparedCore,
        tunProvider: TunProvider?, onFailure: (String) -> Unit): CoreSession {
        require(prepared.core == id)
        return XrayNativeSession(context, prepared.request.endpoint, onFailure)
            .start(prepared.config, tunProvider, prepared.coreTun)
    }
}
