package io.github.all2next.vpn.shared.util

import java.math.BigInteger

/** Compare dotted app versions numerically, one segment at a time. */
fun compareAppVersions(left: String, right: String): Int? {
    val normalizedLeft = left.trim().removePrefix("v").removePrefix("V")
    val normalizedRight = right.trim().removePrefix("v").removePrefix("V")
    fun parse(value: String): List<BigInteger>? {
        if (value.isEmpty() || !value.matches(Regex("\\d+(?:\\.\\d+)*"))) return null
        return value.split('.').map { it.toBigIntegerOrNull() ?: return null }
    }

    val leftParts = parse(normalizedLeft) ?: return null
    val rightParts = parse(normalizedRight) ?: return null
    val length = maxOf(leftParts.size, rightParts.size)
    for (index in 0 until length) {
        val comparison = leftParts.getOrElse(index) { BigInteger.ZERO }
            .compareTo(rightParts.getOrElse(index) { BigInteger.ZERO })
        if (comparison != 0) return comparison
    }
    return 0
}
