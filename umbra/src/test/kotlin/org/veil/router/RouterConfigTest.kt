package org.veil.router

import org.i2pandroid.core.Suite
import org.i2pandroid.core.suite.GuardContract
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.veil.router.config.Protection
import org.veil.router.config.RouterConfig
import org.veil.router.config.TunnelSpec
import org.veil.router.runtime.ClientPolicy

class RouterConfigTest {
    private val b32 = "a".repeat(52) + ".b32.i2p"
    private val ports = mapOf("httpproxy" to 41000, "socksproxy" to 41001, "sam" to 41002, "sam.udp" to 41003, "i2cp" to 41004, "i2pcontrol" to 41005, "exit" to 41006)

    private fun rejects(changes: Map<String, String>) {
        try {
            RouterConfig.defaults().with(changes)
            throw AssertionError("accepted $changes")
        } catch (expected: IllegalArgumentException) {
        }
    }

    @Test
    fun defaultsAreHardened() {
        val c = RouterConfig.defaults()
        assertEquals(Protection.STRICT, c.protection)
        assertTrue(c.postQuantum)
        assertTrue(c.randomPorts)
        val ini = c.render(ports, 41010, "secret")
        assertTrue("i2cp.leaseSetEncType=6,4" in ini)
        assertTrue("[bob]\nenabled=false" in ini)
        assertTrue("notransit=true" in ini)
        assertTrue("[upnp]\nenabled=false" in ini)
        assertFalse(Regex("address=(?!127\\.0\\.0\\.1)").containsMatchIn(ini))
        assertTrue("senduseragent=false" in ini)
        assertTrue("verify=true" in ini)
    }

    @Test
    fun classicalModeWhenDisabled() {
        val ini = RouterConfig.defaults().with(mapOf("pq" to "false")).render(ports, 41010, "secret")
        assertTrue("i2cp.leaseSetEncType=4\n" in ini)
        assertFalse("6,4" in ini)
    }

    @Test
    fun rejectsInjectionAndInvalidValues() {
        rejects(mapOf("reseed.urls" to "https://a.example\n[sam]"))
        rejects(mapOf("bandwidth" to "1"))
        rejects(mapOf("protection" to "off"))
        rejects(mapOf("unknown" to "1"))
        rejects(mapOf("reseed.urls" to "http://plain.example"))
        rejects(mapOf("ipv4" to "false", "ipv6" to "false"))
        rejects(mapOf("i2pcontrol.enabled" to "true", "i2pcontrol.password" to "short"))
        rejects(mapOf("apps" to "org.veil.router"))
        rejects(mapOf("httpproxy.addresshelper" to "true"))
        rejects(mapOf("httpExit" to "true", "httpproxy.outproxy" to "http://exit.example.com"))
    }

    @Test
    fun exportNeverContainsPassword() {
        val c = RouterConfig.defaults().with(mapOf("i2pcontrol.enabled" to "true", "i2pcontrol.password" to "abcdefghijklmnop1234"))
        val text = c.export()
        assertFalse("abcdefghijklmnop1234" in text)
        assertEquals(c, RouterConfig.import(text, "abcdefghijklmnop1234"))
        try {
            RouterConfig.import(text + "i2pcontrol.password=x\n", "abcdefghijklmnop1234")
            throw AssertionError()
        } catch (expected: IllegalArgumentException) {
        }
    }

    @Test
    fun tunnelsAreValidated() {
        val specs = TunnelSpec.parse("irc,client,6668,$b32,6667,transient,3,3,2,2")
        assertEquals(1, specs.size)
        val ini = specs[0].ini(true)
        assertTrue("[user-irc]" in ini && "address=127.0.0.1" in ini && "i2cp.leaseSetEncType=6,4" in ini)
        for (bad in listOf(
            "umbra-exit,client,6668,$b32,6667,transient,3,3,2,2",
            "irc,client,80,$b32,6667,transient,3,3,2,2",
            "irc,client,6668,example.i2p,6667,transient,3,3,2,2",
            "irc,client,6668,$b32,6667,transient,9,3,2,2",
            "a,client,6668,$b32,1,transient,3,3,2,2;A,client,6669,$b32,1,transient,3,3,2,2",
        )) {
            try {
                TunnelSpec.parse(bad)
                throw AssertionError("accepted $bad")
            } catch (expected: IllegalArgumentException) {
            }
        }
        rejects(mapOf("tunnels" to "web,server,8080,-,0,persistent,3,3,2,2"))
    }

    @Test
    fun clientPolicyLimitsMethods() {
        assertTrue(ClientPolicy.allowed(Suite.VEIL, GuardContract.METHOD_ROTATE))
        assertTrue(ClientPolicy.allowed(Suite.HUSH, GuardContract.METHOD_VERIFY))
        assertFalse(ClientPolicy.allowed(Suite.HUSH, GuardContract.METHOD_DISCONNECT))
        assertFalse(ClientPolicy.allowed(Suite.SHADOWBOARD, GuardContract.METHOD_ROTATE))
        assertFalse(ClientPolicy.allowed("com.example", GuardContract.METHOD_STATUS))
        assertFalse(ClientPolicy.allowed(null, GuardContract.METHOD_STATUS))
    }
}
