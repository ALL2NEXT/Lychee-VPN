package io.github.HanJason233.chimera.feature.node.testing.bandwidth

import android.util.Log
import io.github.HanJason233.chimera.feature.node.testing.bandwidth.SpeedTestService
import io.github.HanJason233.chimera.feature.settings.data.SettingsRepository
import kotlin.math.ceil
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

internal class HysteriaBandwidthAdaptation(
    private val scope: CoroutineScope,
    private val settingsRepository: SettingsRepository,
    private val durationMs: () -> Long,
    private val downloadUrl: () -> String
) {
    private val tag = "MainViewModel"

    private var hysteriaBandwidthAdaptiveJob: Job? = null
    @Volatile
    private var activeAdaptiveSpeedTestService: SpeedTestService? = null

    private val _isHysteriaBandwidthAdapting = MutableStateFlow(false)
    val isHysteriaBandwidthAdapting = _isHysteriaBandwidthAdapting.asStateFlow()

    private val _hysteriaBandwidthAdaptiveStatus = MutableStateFlow<String?>(null)
    val hysteriaBandwidthAdaptiveStatus = _hysteriaBandwidthAdaptiveStatus.asStateFlow()

    /**
     * 使用直连网络分别测试下行和上行带宽，并按 10 Mbps 档位向上取整后写入 Hy2 设置。
     */
    fun start() {
        if (_isHysteriaBandwidthAdapting.value) return
        _isHysteriaBandwidthAdapting.value = true
        val adaptiveJob = scope.launch(Dispatchers.IO, start = CoroutineStart.LAZY) {
            val testJob = currentCoroutineContext()[Job]
            var service: SpeedTestService? = null
            _hysteriaBandwidthAdaptiveStatus.value = "正在测试直连网络上下行..."

            try {
                currentCoroutineContext().ensureActive()
                val testService = SpeedTestService(
                    durationMs = durationMs(),
                    downloadUrl = downloadUrl()
                )
                service = testService
                activeAdaptiveSpeedTestService = testService
                currentCoroutineContext().ensureActive()
                val downloadResult = testService.startDownloadTest { _, _ -> }
                currentCoroutineContext().ensureActive()
                val uploadResult = testService.startUploadTest { _, _ -> }
                currentCoroutineContext().ensureActive()
                val downMbps = roundUpHysteriaBandwidth(downloadResult.avgSpeedMbps)
                val upMbps = roundUpHysteriaBandwidth(uploadResult.avgSpeedMbps)

                if (downMbps <= 0 || upMbps <= 0) {
                    throw IllegalStateException("测速结果无效")
                }

                settingsRepository.setHysteriaDownMbps(downMbps)
                settingsRepository.setHysteriaUpMbps(upMbps)
                _hysteriaBandwidthAdaptiveStatus.value =
                    "下行 ${formatMbps(downloadResult.avgSpeedMbps)} → ${downMbps} Mbps；" +
                        "上行 ${formatMbps(uploadResult.avgSpeedMbps)} → ${upMbps} Mbps"
            } catch (cancelled: CancellationException) {
                _hysteriaBandwidthAdaptiveStatus.value = "自适应测试已中断"
                throw cancelled
            } catch (e: Exception) {
                Log.e(tag, "Hy2 bandwidth adaptation failed", e)
                _hysteriaBandwidthAdaptiveStatus.value = "自适应失败：${e.message ?: "测速不可用"}"
            } finally {
                if (activeAdaptiveSpeedTestService === service) {
                    activeAdaptiveSpeedTestService = null
                }
                if (hysteriaBandwidthAdaptiveJob === testJob) {
                    hysteriaBandwidthAdaptiveJob = null
                }
                _isHysteriaBandwidthAdapting.value = false
            }
        }
        hysteriaBandwidthAdaptiveJob = adaptiveJob
        adaptiveJob.start()
    }

    private fun roundUpHysteriaBandwidth(speedMbps: Float): Int {
        if (!speedMbps.isFinite() || speedMbps <= 0f) return 0
        return (ceil(speedMbps / 10f).toInt() * 10).coerceIn(10, 100_000)
    }

    private fun formatMbps(speedMbps: Float): String {
        return "%.1f".format(java.util.Locale.US, speedMbps)
    }

    fun cancel() {
        hysteriaBandwidthAdaptiveJob?.takeIf { it.isActive }?.cancel(
            CancellationException("Tests forcibly interrupted by user")
        )
        activeAdaptiveSpeedTestService?.cancel()
    }
}
