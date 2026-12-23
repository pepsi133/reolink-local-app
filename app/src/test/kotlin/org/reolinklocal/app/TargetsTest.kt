package org.reolinklocal.app

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TargetsTest {
    private fun hosts(text: String) = parseTargets(text).targets.map { it.label }

    @Test
    fun aListCanUseSpacesCommasAndLines() {
        assertEquals(
            listOf("192.0.2.10", "192.0.2.11", "camera.example"),
            hosts("192.0.2.10, 192.0.2.11\n camera.example;"),
        )
    }

    @Test
    fun aRangeGivesEveryAddress() {
        assertEquals(listOf("192.0.2.9", "192.0.2.10", "192.0.2.11"), hosts("192.0.2.9-11"))
        assertEquals(listOf(Target("192.0.2.9", 9001), Target("192.0.2.10", 9001)), parseTargets("192.0.2.9-10:9001").targets)
    }

    @Test
    fun aPortIsOptional() {
        assertEquals(listOf(Target("192.0.2.10", 9000), Target("cam-1.example", 1234)), parseTargets("192.0.2.10 cam-1.example:1234").targets)
        assertEquals(listOf(Target("2001:db8::1", 9000), Target("2001:db8::2", 9001)), parseTargets("2001:db8::1 [2001:db8::2]:9001").targets)
    }

    @Test
    fun theSameAddressIsListedOnce() {
        assertEquals(listOf("192.0.2.10", "192.0.2.11"), hosts("192.0.2.10 192.0.2.10-11"))
    }

    @Test
    fun wrongItemsAreReportedAndTheOthersStay() {
        val list = parseTargets("192.0.2.10 192.0.2.300 192.0.2 192.0.2.20-10 192.0.2.1-256 host:0 host:x http://camera -a [::1 zz::1")
        assertEquals(listOf("192.0.2.10"), list.targets.map { it.host })
        assertEquals(10, list.invalid.size)
    }

    @Test
    fun aSearchCoversTheNetworkOfThePhone() {
        val own = ipv4(byteArrayOf(10, 0, 0, 7))
        val hosts = subnetHosts(own, 24).map(::ipv4Text)
        assertEquals(253, hosts.size)
        assertEquals("10.0.0.1", hosts.first())
        assertEquals("10.0.0.254", hosts.last())
        assertTrue("10.0.0.7" !in hosts)
        assertEquals(
            listOf("10.0.0.1", "10.0.0.2", "10.0.0.3", "10.0.0.4", "10.0.0.6"),
            subnetHosts(ipv4(byteArrayOf(10, 0, 0, 5)), 29).map(::ipv4Text),
        )
    }

    @Test
    fun aSearchInALargeNetworkStaysNearThePhone() {
        val own = ipv4(byteArrayOf(10, 1, 2, 3))
        assertEquals(1021, subnetHosts(own, 22).size)
        val near = subnetHosts(own, 8).map(::ipv4Text)
        assertEquals(253, near.size)
        assertTrue(near.all { it.startsWith("10.1.2.") })
    }

    @Test
    fun aSearchNeverLeavesPrivateAddresses() {
        assertEquals(emptyList(), subnetHosts(ipv4(byteArrayOf(203.toByte(), 0, 113, 5)), 24))
        assertEquals(emptyList(), subnetHosts(ipv4(byteArrayOf(100, 64, 0, 5)), 24))
        assertEquals(emptyList(), subnetHosts(ipv4(byteArrayOf(172.toByte(), 32, 0, 5)), 24))
        assertEquals(253, subnetHosts(ipv4(byteArrayOf(172.toByte(), 31, 0, 5)), 24).size)
        assertEquals(253, subnetHosts(ipv4(byteArrayOf(192.toByte(), 168.toByte(), 1, 5)), 24).size)
        assertEquals(emptyList(), subnetHosts(ipv4(byteArrayOf(10, 0, 0, 5)), 32))
    }
}
