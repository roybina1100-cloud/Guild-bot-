package com.example

import com.example.engine.AutoProxyHarvester
import com.example.engine.GarenaProto
import com.example.engine.ProxyParser
import com.example.engine.ProxyRotationManager
import com.example.engine.ProxyType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
    fun `proxy rotation manager merges local cloud auto pools and enforces failure cooldown`() {
        val mgr = ProxyRotationManager()
        assertEquals(listOf(null), mgr.candidateRoutes())
        assertTrue(mgr.statusSummary().contains("Auto-Country"))

        mgr.updateCloudConfig(true, "http://1.1.1.1:8080\nsocks5://2.2.2.2:1080", autoProxyEnabled = true, country = "BD")
        val pAuto = ProxyParser.parseLine("socks5://3.3.3.3:1080", "BD")!!
        mgr.updateAutoProxyPool(listOf(pAuto))

        val routes = mgr.candidateRoutes()
        assertEquals(4, routes.size)
        assertNull(routes.last())
        assertTrue(mgr.statusSummary().contains("Cloud (2) + BD (1)"))

        // Mark failing proxy on cooldown -> activePool skips it while healthy peers remain
        mgr.markProxyFailed(pAuto)
        val activeAfterFail = mgr.activePool()
        assertFalse(activeAfterFail.any { it.host == "3.3.3.3" })

        mgr.markProxySuccess(pAuto)
        assertTrue(mgr.activePool().any { it.host == "3.3.3.3" })

        mgr.updateLocalOverride("socks5://9.9.9.9:1080")
        assertTrue(mgr.statusSummary().startsWith("Local (1)"))

        mgr.updateLocalOverride("off")
        assertEquals(listOf(null), mgr.candidateRoutes())
        assertTrue(mgr.statusSummary().contains("Direct"))
    }

    @Test
    fun `country normalization and harvester country mapping resolve expected codes`() {
        assertEquals("AUTO", ProxyRotationManager.normalizeCountry(""))
        assertEquals("IN", ProxyRotationManager.normalizeCountry("india"))
        assertEquals("BD", ProxyRotationManager.normalizeCountry("Bangladesh"))
        assertEquals("ALL", ProxyRotationManager.normalizeCountry("global"))

        assertEquals(listOf("BD", "SG", "IN"), AutoProxyHarvester.resolveCountryCodes("AUTO", "BD"))
        assertEquals(listOf("IN", "SG", "ID"), AutoProxyHarvester.resolveCountryCodes("AUTO", "IND"))
        assertEquals(listOf("US", "SG", "all"), AutoProxyHarvester.resolveCountryCodes("us", "BD"))
        assertEquals(listOf("all"), AutoProxyHarvester.resolveCountryCodes("ALL", "IND"))
    }

    @Test
    fun `garena proto field 102 uses wire type 0 varint and hmac works`() {
        val decoded = GarenaProto.decodeProtobufRaw(GarenaProto.FIELD_102_BYTES)
        assertEquals(3602980918476556118L, decoded[8]?.firstOrNull()?.varint)
        assertEquals(0x40, GarenaProto.FIELD_102_BYTES[0].toInt() and 0xFF)

        val sig = GarenaProto.hmacSha256Hex("{\"app_id\":100067}")
        assertEquals(64, sig.length)
    }

    @Test
    fun `homer preset loadout and mini field 22 blob build valid payloads`() {
        val homerBytes = GarenaProto.buildHomerPresetLoadoutProto()
        assertTrue(homerBytes.isNotEmpty())
        val decoded = GarenaProto.decodeProtobufRaw(homerBytes)
        assertTrue(decoded.containsKey(1))
        assertTrue(decoded.containsKey(2))
        assertTrue(decoded.containsKey(6))
        assertEquals(1L, decoded[11]?.firstOrNull()?.varint)

        assertTrue(GarenaProto.MINI_FIELD_22_BLOB.size > 100)
        assertEquals("1.134.14", GarenaProto.DEFAULT_IND_GAME_VERSION)
    }
}
