package com.example

import com.example.engine.GarenaProto
import com.example.engine.ProxyParser
import com.example.engine.ProxyRotationManager
import com.example.engine.ProxyType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProxyAndProtoUnitTest {

    @Test
    fun `proxy parser supports http socks5 user pass and host port shorthand`() {
        val p1 = ProxyParser.parseLine("103.10.10.5:8080")
        assertNotNull(p1)
        assertEquals(ProxyType.HTTP, p1!!.type)
        assertEquals("103.10.10.5", p1.host)
        assertEquals(8080, p1.port)

        val p2 = ProxyParser.parseLine("socks5://alice:s3cr3t@proxy.example.net:1080")
        assertNotNull(p2)
        assertEquals(ProxyType.SOCKS, p2!!.type)
        assertEquals("proxy.example.net", p2.host)
        assertEquals(1080, p2.port)
        assertEquals("alice", p2.username)
        assertEquals("s3cr3t", p2.password)
        assertEquals("socks://proxy.example.net:1080", p2.maskedDisplay())

        val p3 = ProxyParser.parseLine("192.168.1.50:3128:bob:pass99")
        assertNotNull(p3)
        assertEquals(ProxyType.HTTP, p3!!.type)
        assertEquals("bob", p3.username)
        assertEquals("pass99", p3.password)

        assertNull(ProxyParser.parseLine("off"))
        assertNull(ProxyParser.parseLine("direct"))
    }

    @Test
    fun `proxy rotation manager merges local and cloud with direct fallback`() {
        val mgr = ProxyRotationManager()
        assertEquals(listOf(null), mgr.candidateRoutes())
        assertEquals("Direct (Auto)", mgr.statusSummary())

        mgr.updateCloudConfig(true, "http://1.1.1.1:8080\nsocks5://2.2.2.2:1080")
        val routes = mgr.candidateRoutes()
        assertEquals(3, routes.size)
        assertNull(routes.last())
        assertEquals("2.2.2.2", mgr.preferredSocksProxyOrNull()?.host)

        mgr.updateLocalOverride("socks5://9.9.9.9:1080")
        assertEquals("Local (1) + Cloud (2)", mgr.statusSummary())
        assertEquals("9.9.9.9", mgr.preferredSocksProxyOrNull()?.host)

        mgr.updateLocalOverride("off")
        assertEquals(listOf(null), mgr.candidateRoutes())
        assertTrue(mgr.statusSummary().contains("Direct"))
    }

    @Test
    fun `garena proto field 102 uses wire type 0 varint and hmac works`() {
        val decoded = GarenaProto.decodeProtobufRaw(GarenaProto.FIELD_102_BYTES)
        assertEquals(3602980918476556118L, decoded[8]?.firstOrNull()?.varint)
        assertEquals(0x40, GarenaProto.FIELD_102_BYTES[0].toInt() and 0xFF)

        val sig = GarenaProto.hmacSha256Hex("{\"app_id\":100067}")
        assertEquals(64, sig.length)
    }
}
