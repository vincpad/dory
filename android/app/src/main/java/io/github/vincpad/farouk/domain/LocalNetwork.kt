package io.github.vincpad.farouk.domain

import java.net.URI

/**
 * Android 17 blocks local-network traffic for apps targeting API 37 unless
 * ACCESS_LOCAL_NETWORK is granted (docs: privacy-and-security/local-network-
 * permission). The app asks for it only when the server is on the LAN; an
 * Internet server (public HTTPS domain) needs nothing.
 */
object LocalNetwork {
    const val PERMISSION = "android.permission.ACCESS_LOCAL_NETWORK"
    const val SINCE_SDK = 37

    private val localSuffixes = listOf(".local", ".lan", ".home", ".internal", ".home.arpa")

    /** Whether [serverUrl] points to a local-network address. */
    fun isLocal(serverUrl: String): Boolean {
        val host =
            runCatching { URI(serverUrl.trim()).host }.getOrNull()?.lowercase()?.trim('[', ']')
                ?: return false
        if (localSuffixes.any { host.endsWith(it) }) return true
        val parts = host.split('.').map { it.toIntOrNull() ?: return isLocalIpv6(host) }
        if (parts.size != 4 || parts.any { it !in 0..255 }) return false
        val (a, b) = parts
        return a == 10 ||
            (a == 172 && b in 16..31) ||
            (a == 192 && b == 168) ||
            (a == 169 && b == 254) ||
            (a == 100 && b in 64..127)
    }

    private fun isLocalIpv6(host: String) = host.startsWith("fe80:") || host.startsWith("fd") || host.startsWith("fc")
}
