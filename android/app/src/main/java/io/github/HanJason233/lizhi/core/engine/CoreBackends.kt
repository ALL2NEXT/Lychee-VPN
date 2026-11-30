package io.github.HanJason233.lizhi.core.engine

import io.github.HanJason233.lizhi.core.engine.singbox.SingBoxBackend
import io.github.HanJason233.lizhi.core.engine.xray.XrayBackend

internal object CoreBackends {
    val registry = CoreRegistry(listOf(SingBoxBackend(), XrayBackend()))
}
