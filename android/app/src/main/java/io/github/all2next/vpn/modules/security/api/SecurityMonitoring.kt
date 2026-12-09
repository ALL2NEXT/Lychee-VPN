package io.github.all2next.vpn.modules.security.api

import android.content.Context
import io.github.all2next.vpn.core.platform.security.NativeSecurityDetector

data class OfficialSecurityAssessment(val status: String, val codes: List<String>) {
    companion object {
        fun fromFindings(findings: Collection<String>): OfficialSecurityAssessment {
            val codes = findings.map(String::trim).filter(String::isNotEmpty).distinct().sorted()
            return OfficialSecurityAssessment(if (codes.isEmpty()) "clean" else "flagged", codes)
        }
    }
}

class OfficialSourceAccessDeniedException(
    val errorCode: String,
    val userMessage: String
) : IllegalStateException(userMessage)

/** Full device inspection is requested only by the official-source update flow. */
suspend fun assessOfficialSourceEnvironment(context: Context): OfficialSecurityAssessment =
    OfficialSecurityAssessment.fromFindings(NativeSecurityDetector.scanForOfficialSource(context))
