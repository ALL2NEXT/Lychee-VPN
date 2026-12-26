package io.github.all2next.vpn.modules.node.assembly

import androidx.datastore.preferences.core.Preferences
import io.github.all2next.vpn.modules.node.data.NodeSelectionPreferences

internal fun readPolicySnapshot(preferences: Preferences) = NodeSelectionPreferences.decodePolicy(preferences)
