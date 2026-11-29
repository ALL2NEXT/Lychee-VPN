package io.github.HanJason233.chimera.feature.node.testing.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import io.github.HanJason233.chimera.R

internal fun unlockTestIconResource(id: String): Int = when (id) {
    "google_cn" -> R.drawable.ic_unlock_google
    "chatgpt" -> R.drawable.ic_unlock_chatgpt
    "copilot" -> R.drawable.ic_unlock_copilot
    "sora" -> R.drawable.ic_unlock_chatgpt
    "grok" -> R.drawable.ic_unlock_grok
    "llama" -> R.drawable.ic_unlock_meta
    "perplexity" -> R.drawable.ic_unlock_perplexity
    "claude" -> R.drawable.ic_unlock_anthropic
    "gemini" -> R.drawable.ic_unlock_gemini
    "netflix" -> R.drawable.ic_unlock_netflix
    "disney" -> R.drawable.ic_unlock_disney_plus
    "max" -> R.drawable.ic_unlock_max
    "prime" -> R.drawable.ic_unlock_prime_video
    "youtube" -> R.drawable.ic_unlock_youtube
    "tiktok" -> R.drawable.ic_unlock_tiktok
    "spotify" -> R.drawable.ic_unlock_spotify
    "wikipedia" -> R.drawable.ic_unlock_wikipedia
    "bilibili" -> R.drawable.ic_unlock_bilibili
    "dazn" -> R.drawable.ic_unlock_dazn
    "abema" -> R.drawable.ic_unlock_abema
    "bahamut" -> R.drawable.ic_unlock_bahamut
    "steam" -> R.drawable.ic_unlock_steam
    else -> R.drawable.ic_vpn_key
}
