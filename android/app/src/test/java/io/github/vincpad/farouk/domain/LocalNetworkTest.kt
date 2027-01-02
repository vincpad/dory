package io.github.vincpad.farouk.domain

import org.junit.Assert.assertEquals
import org.junit.Test

class LocalNetworkTest {
    @Test
    fun localAddresses() {
        val cases =
            mapOf(
                "http://10.0.2.2:8090" to true, // emulator -> host
                "http://192.168.1.20:8090" to true, // NAS on the LAN
                "http://172.20.0.5" to true,
                "http://172.32.0.5" to false,
                "http://169.254.10.1" to true,
                "http://100.100.1.1" to true, // CGNAT (Tailscale…)
                "http://nas.local:8090" to true,
                "https://taches.example.com" to false,
                "https://8.8.8.8" to false,
                "http://127.0.0.1:8090" to false, // loopback is not "local network"
                "http://[fd12::1]:8090" to true,
                "pas une url" to false,
            )
        for ((url, local) in cases) assertEquals(url, local, LocalNetwork.isLocal(url))
    }
}
