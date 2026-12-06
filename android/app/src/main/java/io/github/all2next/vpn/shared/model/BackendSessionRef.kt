package io.github.all2next.vpn.shared.model

/** Identity of one local login. Refreshing credentials keeps this reference. */
internal class BackendSessionRef(val backendUrl: String, val uid: String)
