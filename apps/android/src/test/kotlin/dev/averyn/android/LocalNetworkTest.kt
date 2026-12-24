package dev.averyn.android

import java.net.InetAddress
import kotlin.test.Test
import kotlin.test.assertEquals

class LocalNetworkTest {
    @Test
    fun onlyTheAddressesOfAHomeOrOfficeNetworkAreLocal() {
        val expected =
            mapOf(
                "192.168.1.20" to true,
                "10.0.2.2" to true,
                "172.16.0.1" to true,
                "172.32.0.1" to false,
                "169.254.3.4" to true,
                "100.64.0.1" to true,
                "100.128.0.1" to false,
                "fd12:3456::1" to true,
                "fe80::1" to true,
                "2a01:4f8::1" to false,
                "203.0.113.9" to false,
            )
        for ((address, local) in expected) {
            assertEquals(local, isLocalAddress(InetAddress.getByName(address)), address)
        }
    }
}
