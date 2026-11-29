package io.github.HanJason233.chimera.core.engine

import io.github.HanJason233.chimera.core.engine.singbox.SingBoxBackend
import io.github.HanJason233.chimera.core.engine.xray.XrayBackend

internal object CoreBackends {
    val registry = CoreRegistry(listOf(SingBoxBackend(), XrayBackend()))
}
