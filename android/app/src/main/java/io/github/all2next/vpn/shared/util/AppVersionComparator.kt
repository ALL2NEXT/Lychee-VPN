package io.github.all2next.vpn.shared.util

import java.math.BigInteger

/** Compare numeric, dotted app versions, including historical CalVer and current SemVer values. */
fun compareAppVersions(left: String, right: String): Int? {
    val normalizedLeft = left.trim().removePrefix("v").removePrefix("V")
    val normalizedRight = right.trim().removePrefix("v").removePrefix("V")
    fun parse(value: String): List<BigInteger>? {
        if (value.isEmpty() || !value.matches(Regex("\\d+(?:\\.\\d+)*"))) return null
        return value.split('.').map { it.toBigIntegerOrNull() ?: return null }
    }

    val leftParts = parse(normalizedLeft) ?: return null
    val rightParts = parse(normalizedRight) ?: return null
    val leftIsLegacyCalVer = isLegacyCalVer(normalizedLeft)
    val rightIsLegacyCalVer = isLegacyCalVer(normalizedRight)
    if (leftIsLegacyCalVer != rightIsLegacyCalVer) {
        return if (leftIsLegacyCalVer) -1 else 1
    }
    val length = maxOf(leftParts.size, rightParts.size)
    for (index in 0 until length) {
        val comparison = leftParts.getOrElse(index) { BigInteger.ZERO }
            .compareTo(rightParts.getOrElse(index) { BigInteger.ZERO })
        if (comparison != 0) return comparison
    }
    return 0
}

private fun isLegacyCalVer(value: String): Boolean =
    value.matches(Regex("26\\.12\\.(?:0|[1-9]\\d*)"))
