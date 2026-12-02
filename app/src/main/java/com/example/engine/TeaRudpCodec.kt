package com.example.engine

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

/**
 * Pure Kotlin TEA-CBC + CRC7 + RUDP transport codec matching br_engine.py & homor_rudp.py.
 */
object TeaRudpCodec {

    private const val DELTA = 0x9E3779B9L
    private const val ROUNDS = 16
    private const val MASK32 = 0xFFFFFFFFL

    private val FIELD_SIZES = intArrayOf(1, 2, 2, 1, 2)
    private val FIELD_NAMES = arrayOf("sendOption", "cmd", "orderId", "flags", "length")

    private val CRC7_TABLE = intArrayOf(
        0, 9, 18, 27, 36, 45, 54, 63, 72, 65, 90, 83, 108, 101, 126, 119, 25, 16, 11, 2, 61, 52, 47, 38,
        81, 88, 67, 74, 117, 124, 103, 110, 50, 59, 32, 41, 22, 31, 4, 13, 122, 115, 104, 97, 94, 87, 76, 69,
        43, 34, 57, 48, 15, 6, 29, 20, 99, 106, 113, 120, 71, 78, 85, 92, 100, 109, 118, 127, 64, 73, 82, 91,
        44, 37, 62, 55, 8, 1, 26, 19, 125, 116, 111, 102, 89, 80, 75, 66, 53, 60, 39, 46, 17, 24, 3, 10,
        86, 95, 68, 77, 114, 123, 96, 105, 30, 23, 12, 5, 58, 51, 40, 33, 79, 70, 93, 84, 107, 98, 121, 112,
        7, 14, 21, 28, 35, 42, 49, 56, 65, 72, 83, 90, 101, 108, 119, 126, 9, 0, 27, 18, 45, 36, 63, 54,
        88, 81, 74, 67, 124, 117, 110, 103, 16, 25, 2, 11, 52, 61, 38, 47, 115, 122, 97, 104, 87, 94, 69, 76,
        59, 50, 41, 32, 31, 22, 13, 4, 106, 99, 120, 113, 78, 71, 92, 85, 34, 43, 48, 57, 6, 15, 20, 29,
        37, 44, 55, 62, 1, 8, 19, 26, 109, 100, 127, 118, 73, 64, 91, 82, 60, 53, 46, 39, 24, 17, 10, 3,
        116, 125, 102, 111, 80, 89, 66, 75, 23, 30, 5, 12, 51, 58, 33, 40, 95, 86, 77, 68, 123, 114, 105, 96,
        14, 7, 28, 21, 42, 35, 56, 49, 70, 79, 84, 93, 98, 107, 112, 121
    )

    private val AUTO_MOVE_MSG_KEYS = intArrayOf(100, 101, 102, 103, 104, 105, 106, 107, 108, 109)

    data class RudpFrame(
        val kind: String,
        val layout: List<Int>,
        val headerLen: Int,
        val msgKey: Int,
        val cmd: Int,
        val flags: Int,
        val sendOption: Int,
        val orderId: Int?,
        val length: Int,
        val content: ByteArray,
        val crcOk: Boolean,
        val score: Int
    )

    private fun readLeUInt32(buf: ByteArray, offset: Int): Long {
        return ((buf[offset].toLong() and 0xFFL)) or
            ((buf[offset + 1].toLong() and 0xFFL) shl 8) or
            ((buf[offset + 2].toLong() and 0xFFL) shl 16) or
            ((buf[offset + 3].toLong() and 0xFFL) shl 24)
    }

    private fun writeLeUInt32(buf: ByteArray, offset: Int, value: Long) {
        buf[offset] = (value and 0xFFL).toByte()
        buf[offset + 1] = ((value ushr 8) and 0xFFL).toByte()
        buf[offset + 2] = ((value ushr 16) and 0xFFL).toByte()
        buf[offset + 3] = ((value ushr 24) and 0xFFL).toByte()
    }

    private fun teaEnc(v0In: Long, v1In: Long, k0: Long, k1: Long, k2: Long, k3: Long): Pair<Long, Long> {
        var v0 = v0In and MASK32
        var v1 = v1In and MASK32
        var s = 0L
        repeat(ROUNDS) {
            s = (s + DELTA) and MASK32
            val a0 = (((v1 shl 4) and MASK32) + k0) and MASK32
            val b0 = (v1 + s) and MASK32
            val c0 = ((v1 ushr 5) + k1) and MASK32
            v0 = (v0 + (a0 xor b0 xor c0)) and MASK32

            val a1 = (((v0 shl 4) and MASK32) + k2) and MASK32
            val b1 = (v0 + s) and MASK32
            val c1 = ((v0 ushr 5) + k3) and MASK32
            v1 = (v1 + (a1 xor b1 xor c1)) and MASK32
        }
        return v0 to v1
    }

    private fun teaDec(v0In: Long, v1In: Long, k0: Long, k1: Long, k2: Long, k3: Long): Pair<Long, Long> {
        var v0 = v0In and MASK32
        var v1 = v1In and MASK32
        var s = (DELTA * ROUNDS) and MASK32
        repeat(ROUNDS) {
            val a1 = (((v0 shl 4) and MASK32) + k2) and MASK32
            val b1 = (v0 + s) and MASK32
            val c1 = ((v0 ushr 5) + k3) and MASK32
            v1 = (v1 - (a1 xor b1 xor c1)) and MASK32

            val a0 = (((v1 shl 4) and MASK32) + k0) and MASK32
            val b0 = (v1 + s) and MASK32
            val c0 = ((v1 ushr 5) + k1) and MASK32
            v0 = (v0 - (a0 xor b0 xor c0)) and MASK32

            s = (s - DELTA) and MASK32
        }
        return v0 to v1
    }

    fun teaCbcEncrypt(paddedInput: ByteArray, keyBytes: ByteArray): ByteArray {
        val padded = if (paddedInput.size % 8 != 0) {
            paddedInput + ByteArray(8 - (paddedInput.size % 8))
        } else paddedInput

        val k0 = readLeUInt32(keyBytes, 0)
        val k1 = readLeUInt32(keyBytes, 4)
        val k2 = readLeUInt32(keyBytes, 8)
        val k3 = readLeUInt32(keyBytes, 12)

        val out = ByteArray(padded.size)
        val pc = ByteArray(8)
        val pi = ByteArray(8)
        val x = ByteArray(8)
        val enc = ByteArray(8)

        var i = 0
        while (i < padded.size) {
            for (j in 0 until 8) {
                x[j] = (padded[i + j].toInt() xor pc[j].toInt()).toByte()
            }
            val (e0, e1) = teaEnc(readLeUInt32(x, 0), readLeUInt32(x, 4), k0, k1, k2, k3)
            writeLeUInt32(enc, 0, e0)
            writeLeUInt32(enc, 4, e1)
            for (j in 0 until 8) {
                out[i + j] = (enc[j].toInt() xor pi[j].toInt()).toByte()
            }
            System.arraycopy(out, i, pc, 0, 8)
            System.arraycopy(x, 0, pi, 0, 8)
            i += 8
        }
        return out
    }

    fun teaCbcDecrypt(body: ByteArray, keyBytes: ByteArray): ByteArray {
        val k0 = readLeUInt32(keyBytes, 0)
        val k1 = readLeUInt32(keyBytes, 4)
        val k2 = readLeUInt32(keyBytes, 8)
        val k3 = readLeUInt32(keyBytes, 12)

        val out = ByteArray(body.size)
        val pi = ByteArray(8)
        val pc = ByteArray(8)
        val x = ByteArray(8)
        val dec = ByteArray(8)

        var i = 0
        while (i < body.size) {
            for (j in 0 until 8) {
                x[j] = (body[i + j].toInt() xor pi[j].toInt()).toByte()
            }
            val (d0, d1) = teaDec(readLeUInt32(x, 0), readLeUInt32(x, 4), k0, k1, k2, k3)
            writeLeUInt32(dec, 0, d0)
            writeLeUInt32(dec, 4, d1)
            for (j in 0 until 8) {
                out[i + j] = (dec[j].toInt() xor pc[j].toInt()).toByte()
            }
            System.arraycopy(body, i, pc, 0, 8)
            System.arraycopy(dec, 0, pi, 0, 8)
            i += 8
        }
        return out
    }

    fun oicqPad(content: ByteArray): ByteArray {
        val padLen = (8 - (content.size + 10) % 8) % 8
        val out = ByteArray(3 + padLen + content.size + 7)
        out[0] = padLen.toByte()
        out[1] = 0
        out[2] = 0
        System.arraycopy(content, 0, out, 3 + padLen, content.size)
        return out
    }

    fun oicqUnpad(padded: ByteArray): ByteArray? {
        if (padded.size < 8) return null
        for (i in 0 until 7) {
            if (padded[padded.size - 1 - i].toInt() != 0) return null
        }
        val padLen = padded[0].toInt() and 0x07
        val s = 3 + padLen
        val e = padded.size - 7
        return if (s < e) padded.copyOfRange(s, e) else ByteArray(0)
    }

    fun crc7Buff(buf: ByteArray, startOffset: Int = 0): Int {
        var c = 0
        for (i in startOffset until buf.size) {
            val b = buf[i].toInt() and 0xFF
            c = CRC7_TABLE[((2 * (c and 0xFF)) xor b) and 0xFF] and 0x7F
        }
        return c and 0x7F
    }

    fun ulebEncode(nIn: Long): ByteArray {
        val out = ByteArrayOutputStream()
        var n = nIn
        while (true) {
            val b = (n and 0x7FL).toInt()
            n = n ushr 7
            if (n != 0L) out.write(b or 0x80) else {
                out.write(b)
                break
            }
        }
        return out.toByteArray()
    }

    fun hasSsanZig(n: Long): ByteArray {
        var z = (n shl 1)
        val out = ByteArrayOutputStream()
        while ((z and -0x80L) != 0L) {
            out.write(((z and 0x7FL) or 0x80L).toInt())
            z = z ushr 7
        }
        out.write((z and 0x7FL).toInt())
        return out.toByteArray()
    }

    fun zigzagEncode(n: Long): ByteArray {
        val z = (n shl 1) xor (n shr 63)
        return ulebEncode(z)
    }

    fun zigzagDecode(n: Long): Long = (n ushr 1) xor -(n and 1L)

    fun floatToU32(f: Float): Long {
        val bb = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN)
        bb.putFloat(f + 0.0f)
        return bb.getInt(0).toLong() and 0xFFFFFFFFL
    }

    fun layoutsFromMask(mask: String): Pair<List<Int>, List<Int>> {
        val ru = mask.trim().mapNotNull { ch -> ch.digitToIntOrNull() }
        val nr = ru.filter { it != 2 }
        return ru to nr
    }

    private fun encodeHeader(
        layout: List<Int>,
        so: Int,
        cmd: Int,
        oid: Int,
        flags: Int,
        length: Int,
        k: Int,
        v80: Int
    ): ByteArray {
        val out = ByteArrayOutputStream()
        for (code in layout) {
            val valNum = when (code) {
                0 -> so
                1 -> cmd
                2 -> oid
                3 -> flags
                4 -> length
                else -> 0
            }
            if (FIELD_SIZES[code] == 1) {
                out.write((valNum and 0xFF) xor k)
            } else {
                val v = ((valNum and 0xFFFF) xor v80) and 0xFFFF
                out.write(v and 0xFF)
                out.write((v ushr 8) and 0xFF)
            }
        }
        return out.toByteArray()
    }

    fun svFrame(
        msgKey: Int,
        layout: List<Int>,
        so: Int,
        cmd: Int,
        oid: Int,
        flags: Int,
        content: ByteArray,
        key: ByteArray,
        encrypted: Boolean = true
    ): ByteArray {
        val k = key[0].toInt() and 0xFF
        val v80 = ((k shl 8) or k) and 0xFFFF
        val body = if (encrypted) teaCbcEncrypt(oicqPad(content), key) else content
        val hdr = encodeHeader(layout, so, cmd, oid, flags, body.size, k, v80)
        val pkt = ByteArray(2 + hdr.size + body.size)
        pkt[0] = (msgKey and 0xFF).toByte()
        pkt[1] = 0
        System.arraycopy(hdr, 0, pkt, 2, hdr.size)
        System.arraycopy(body, 0, pkt, 2 + hdr.size, body.size)
        pkt[1] = (crc7Buff(pkt, 2) and 0x7F).toByte()
        return pkt
    }

    fun buildPacket(
        msgKey: Int,
        layout: List<Int>,
        so: Int,
        cmd: Int,
        oid: Int?,
        flags: Int,
        content: ByteArray,
        key: ByteArray,
        encrypted: Boolean = true
    ): ByteArray = svFrame(msgKey, layout, so, cmd, oid ?: 0, flags, content, key, encrypted)

    fun buildHelloPacket(text: String, key: ByteArray, mask: String): ByteArray {
        val data = text.toByteArray(Charsets.UTF_8)
        val trimmed = if (data.size > 25) data.copyOfRange(0, 25) else data
        val content = ByteArray(29)
        content[0] = 0x10
        System.arraycopy(trimmed, 0, content, 4, trimmed.size)
        val k = key[0].toInt() and 0xFF
        val v80 = ((k shl 8) or k) and 0xFFFF
        val (ru, _) = layoutsFromMask(mask)
        val encBody = teaCbcEncrypt(oicqPad(content), key)
        val hdr = encodeHeader(ru, 1, 1, 0, 1, encBody.size, k, v80)
        val pkt = ByteArray(2 + hdr.size + encBody.size)
        pkt[0] = 0x63
        pkt[1] = 0
        System.arraycopy(hdr, 0, pkt, 2, hdr.size)
        System.arraycopy(encBody, 0, pkt, 2 + hdr.size, encBody.size)
        pkt[1] = (crc7Buff(pkt, 2) and 0x7F).toByte()
        return pkt
    }

    private fun tryHeader(buf: ByteArray, layout: List<Int>, k: Int, v80: Int): Map<String, Int>? {
        var off = 2
        val out = hashMapOf<String, Int>()
        for (code in layout) {
            if (code !in 0..4) return null
            val size = FIELD_SIZES[code]
            if (off + size > buf.size) return null
            val v = if (size == 1) {
                (buf[off].toInt() and 0xFF) xor k
            } else {
                (((buf[off].toInt() and 0xFF) or ((buf[off + 1].toInt() and 0xFF) shl 8)) xor v80) and 0xFFFF
            }
            out[FIELD_NAMES[code]] = v
            off += size
        }
        out["headerLen"] = off
        return out
    }

    fun decodePacket(data: ByteArray, key: ByteArray, mask: String? = null): RudpFrame? {
        if (data.size < 8 || key.size != 16) return null
        val k = key[0].toInt() and 0xFF
        val v80 = ((k shl 8) or k) and 0xFFFF
        val crcOk = (data[1].toInt() and 0x7F) == crc7Buff(data, 2)

        val layouts = mutableListOf<Pair<String, List<Int>>>()
        if (!mask.isNullOrBlank()) {
            val (ru, nr) = layoutsFromMask(mask)
            layouts.add("RUDP" to ru)
            layouts.add("nonRUDP" to nr)
        } else {
            return null
        }

        val candidates = mutableListOf<RudpFrame>()
        for ((kind, layout) in layouts) {
            val f = tryHeader(data, layout, k, v80) ?: continue
            val flags = f["flags"] ?: continue
            val sendOpt = f["sendOption"] ?: continue
            val bodyLen = f["length"] ?: continue
            val baseHdrLen = f["headerLen"] ?: continue
            if (flags > 7 || sendOpt > 7) continue
            val ackExt = if ((flags and 4) != 0) {
                if (baseHdrLen + 3 > data.size) continue
                3 + ((data[baseHdrLen + 2].toInt() and 0xFF) xor k)
            } else 0
            val hdrLen = baseHdrLen + ackExt
            if (hdrLen + bodyLen != data.size) continue
            val body = data.copyOfRange(hdrLen, hdrLen + bodyLen)
            val content: ByteArray = if ((flags and 1) != 0) {
                if (body.size < 8 || body.size % 8 != 0) continue
                oicqUnpad(teaCbcDecrypt(body, key)) ?: continue
            } else body
            val score = (if (crcOk) 1 else 0) + 1
            candidates.add(
                RudpFrame(
                    kind = kind,
                    layout = layout,
                    headerLen = hdrLen,
                    msgKey = data[0].toInt() and 0xFF,
                    cmd = f["cmd"] ?: 0,
                    flags = flags,
                    sendOption = sendOpt,
                    orderId = f["orderId"],
                    length = bodyLen,
                    content = content,
                    crcOk = crcOk,
                    score = score
                )
            )
        }
        return candidates.maxByOrNull { it.score }
    }

    fun classify(cmd: Int): String = when (cmd) {
        1 -> "HELLO"
        2 -> "ACK"
        3 -> "PING"
        100 -> "JOIN_MATCH"
        else -> "DATA"
    }

    fun replyFor(
        frame: RudpFrame,
        key: ByteArray,
        mask: String,
        ackKey: Int = 0x68,
        pingKey: Int = 0x6D,
        helloKey: Int = 0x5B,
        ackStyle: String = "short"
    ): Pair<String, ByteArray?> {
        val (_, nr) = layoutsFromMask(mask)
        val typ = classify(frame.cmd)
        return when (typ) {
            "HELLO" -> {
                if (ackStyle == "echo") {
                    val content = if (frame.content.isNotEmpty()) frame.content else byteArrayOf(0x10, 0, 0, 0)
                    typ to buildPacket(helloKey, nr, 1, 1, null, 1, content, key)
                } else {
                    typ to buildPacket(ackKey, nr, 0, 2, null, 1, byteArrayOf(0x01, 0x00), key)
                }
            }
            "ACK" -> {
                val content = if (frame.content.isNotEmpty()) frame.content else byteArrayOf(0x01, 0x00)
                typ to buildPacket(ackKey, nr, 0, 2, null, 1, content, key)
            }
            "PING" -> {
                val c = frame.content
                val counter = if (c.size >= 4) c.copyOfRange(0, 4) else c
                typ to buildPacket(pingKey, nr, 0, 3, null, 0, counter + byteArrayOf(0, 0, 0), key, encrypted = false)
            }
            "JOIN_MATCH" -> {
                typ to buildPacket(ackKey, nr, 0, 2, null, 1, byteArrayOf(0x02, 0x00), key)
            }
            else -> typ to null
        }
    }

    fun buildMatchStartupPackets(
        tokenInput: String,
        udpKeyHex: String,
        matchCodeStr: String,
        accountId: Long,
        blockVal: Long,
        serverIp: String = "",
        region: String = "ID",
        clientVersion: String = GarenaProto.DEFAULT_GAME_VERSION,
        clientVersionCode: String = GarenaProto.DEFAULT_VERSION_CODE,
        accessToken: String = "",
        modeId: Int = 1,
        mapId: Int = 1
    ): Pair<ByteArray, ByteArray> {
        val token = tokenInput.trim()
        val udpKey = GarenaProto.hexToBytes(udpKeyHex)
        val matchCode = matchCodeStr.trim().mapNotNull { it.digitToIntOrNull() }
        val thunderJwt = if (token.length > 660) token.substring(0, 660) else token
        val sharmaJwt = if (token.length > 660) token.substring(660) else ""
        val eth = thunderJwt.toByteArray(Charsets.UTF_8)
        val esh = sharmaJwt.toByteArray(Charsets.UTF_8)
        val garena420 = hasSsanZig(eth.size.toLong()) + eth
        val reg = region.uppercase().ifEmpty { "ID" }

        val launchSecs = (System.currentTimeMillis() / 1000.0) - Random.nextDouble(25.0, 90.0)
        val clientLaunchTicks = (launchSecs * 10_000_000.0).toLong() + 621355968000000000L

        val csOverseaPrefix = GarenaProto.hexToBytes(
            "ca0163736f7665727365612e7374726f6e67686f6c642e66726565666972656d6f62696c652e636f6d" +
                "3b302e302e302e303b33342e3132362e37362e34353b33342e38372e3137372e31343b33342e38372e" +
                "3137302e3233303b33352e3138352e3138332e35370000000000000100000000000000000000000001" +
                "00000000000100000000030200"
        )
        val csoverseaBlock = csOverseaPrefix + hasSsanZig(clientLaunchTicks) + byteArrayOf(0x02, 0x00)

        val midOut = ByteArrayOutputStream()
        midOut.write(GarenaProto.hexToBytes("0000000001010101030101"))
        val regBytes = reg.toByteArray(Charsets.UTF_8)
        midOut.write(hasSsanZig(regBytes.size.toLong()))
        midOut.write(regBytes)
        midOut.write(GarenaProto.hexToBytes("0001030001000004"))
        val cvBytes = clientVersion.toByteArray(Charsets.UTF_8)
        midOut.write(hasSsanZig(cvBytes.size.toLong()))
        midOut.write(cvBytes)
        val cvcBytes = clientVersionCode.toByteArray(Charsets.UTF_8)
        midOut.write(hasSsanZig(cvcBytes.size.toLong()))
        midOut.write(cvcBytes)
        midOut.write(csoverseaBlock)
        val cleanIp = (if (serverIp.isNotEmpty()) serverIp.substringBefore(":") else "0.0.0.0").toByteArray(Charsets.UTF_8)
        midOut.write(hasSsanZig(cleanIp.size.toLong()))
        midOut.write(cleanIp)
        if (accessToken.isNotBlank()) {
            val cleanAcc = accessToken.trim().toByteArray(Charsets.UTF_8)
            midOut.write(hasSsanZig(cleanAcc.size.toLong()))
            midOut.write(cleanAcc)
        }
        midOut.write(hasSsanZig(esh.size.toLong()))
        midOut.write(esh)

        val tgOut = ByteArrayOutputStream()
        tgOut.write(ulebEncode(accountId))
        tgOut.write(ulebEncode(blockVal))
        tgOut.write(ulebEncode(1L))
        tgOut.write(ulebEncode(modeId.toLong()))
        tgOut.write(ulebEncode(blockVal))
        tgOut.write(ulebEncode(mapId.toLong()))
        tgOut.write(midOut.toByteArray())

        val processPkt = svFrame(0x5E, matchCode, 2, 447, 0, 1, garena420, udpKey)
        val loadingPkt = svFrame(0x5A, matchCode, 2, 448, 1, 1, tgOut.toByteArray(), udpKey)
        return processPkt to loadingPkt
    }

    class MoveState {
        val sessionStartMs: Long = System.currentTimeMillis()

        @Volatile var slot: Long? = null
        @Volatile var serverPos: LongArray? = null
        @Volatile var serverPhysxState: Long? = null
        @Volatile var serverVelY: Long = 0L
        @Volatile var serverUpdateSeq: Int = 0
        @Volatile var pendingAck: Int? = null
        @Volatile var rttMs: Int? = null
        private val pingSent = mutableMapOf<Long, Long>()

        fun registerPingSent(counter: Long) {
            pingSent[counter] = System.currentTimeMillis()
        }

        fun onServerFrame(frame: RudpFrame) {
            if (frame.kind == "RUDP" && frame.orderId != null) {
                val oid = frame.orderId
                val cur = pendingAck
                if (cur == null || ((oid - cur) and 0xFFFF) < 0x8000) {
                    pendingAck = oid
                }
            }
            if (frame.cmd == 2001) {
                onOwnState(frame.content)
            } else if (frame.cmd == 3 && frame.content.size >= 4) {
                val counter = readLeUInt32(frame.content, 0)
                val sentAt = pingSent.remove(counter)
                if (sentAt != null) {
                    rttMs = (System.currentTimeMillis() - sentAt).toInt().coerceIn(10, 1000)
                }
            }
        }

        private fun onOwnState(content: ByteArray) {
            val varints = mutableListOf<Long>()
            var off = 0
            while (off < content.size) {
                val vp = GarenaProto.decodeVarint(content, off) ?: return
                varints.add(vp.first)
                off = vp.second
            }
            if (varints.size < 16 || varints[0] != 0L || varints[1] != 2L) return
            slot = varints[2]
            serverPos = longArrayOf(
                zigzagDecode(varints[3]),
                zigzagDecode(varints[4]),
                zigzagDecode(varints[5])
            )
            serverVelY = zigzagDecode(varints[12])
            serverPhysxState = varints[14]
            serverUpdateSeq += 1
        }
    }

    fun buildPhaseTick2000(
        keyBytes: ByteArray,
        mask: String,
        tickVal: Long,
        ackOrder: Int?
    ): ByteArray {
        val body = ulebEncode(tickVal)
        val flags = if (ackOrder != null) 4 else 0
        val k = keyBytes[0].toInt() and 0xFF
        val v80 = ((k shl 8) or k) and 0xFFFF
        val nr = layoutsFromMask(mask).second
        val msgKey = AUTO_MOVE_MSG_KEYS[Random.nextInt(AUTO_MOVE_MSG_KEYS.size)]
        val hdr = encodeHeader(nr, 0, 2000, 0, flags, body.size, k, v80)
        val extra = if (ackOrder != null) {
            val a = ((ackOrder and 0xFFFF) xor v80) and 0xFFFF
            byteArrayOf((a and 0xFF).toByte(), (a ushr 8).toByte(), k.toByte())
        } else ByteArray(0)
        val pkt = ByteArray(2 + hdr.size + extra.size + body.size)
        pkt[0] = msgKey.toByte()
        pkt[1] = 0
        System.arraycopy(hdr, 0, pkt, 2, hdr.size)
        if (extra.isNotEmpty()) System.arraycopy(extra, 0, pkt, 2 + hdr.size, extra.size)
        System.arraycopy(body, 0, pkt, 2 + hdr.size + extra.size, body.size)
        pkt[1] = (crc7Buff(pkt, 2) and 0x7F).toByte()
        return pkt
    }

    fun buildPlayerStateSync2001(
        keyBytes: ByteArray,
        mask: String,
        slot: Long,
        pos: DoubleArray,
        stick: DoubleArray,
        moveInput: DoubleArray,
        vel: DoubleArray,
        physxState: Long,
        physxPose: Long,
        facing: FloatArray,
        netTick: Long,
        counterMs: Long,
        ackOrder: Int?
    ): ByteArray {
        val bodyOut = ByteArrayOutputStream()
        bodyOut.write(ulebEncode((5L shl 24) or slot))
        for (v in pos) bodyOut.write(zigzagEncode(v.roundToInt().toLong()))
        for (v in stick) bodyOut.write(zigzagEncode(v.roundToInt().toLong()))
        for (v in moveInput) bodyOut.write(zigzagEncode(v.roundToInt().toLong()))
        for (v in vel) bodyOut.write(zigzagEncode(v.roundToInt().toLong()))
        bodyOut.write(ulebEncode(physxState))
        bodyOut.write(ulebEncode(physxPose))
        for (f in facing) bodyOut.write(ulebEncode(floatToU32(f)))
        bodyOut.write(byteArrayOf(0, 0))
        bodyOut.write(ulebEncode(netTick))
        bodyOut.write(byteArrayOf(0, 0, 0))
        bodyOut.write(ulebEncode(counterMs))
        val body = bodyOut.toByteArray()

        val k = keyBytes[0].toInt() and 0xFF
        val v80 = ((k shl 8) or k) and 0xFFFF
        val flags = if (ackOrder != null) 4 else 0
        val nr = layoutsFromMask(mask).second
        val msgKey = AUTO_MOVE_MSG_KEYS[Random.nextInt(AUTO_MOVE_MSG_KEYS.size)]
        val hdr = encodeHeader(nr, 0, 2001, 0, flags, body.size, k, v80)
        val extra = if (ackOrder != null) {
            val a = ((ackOrder and 0xFFFF) xor v80) and 0xFFFF
            byteArrayOf((a and 0xFF).toByte(), (a ushr 8).toByte(), k.toByte())
        } else ByteArray(0)
        val pkt = ByteArray(2 + hdr.size + extra.size + body.size)
        pkt[0] = msgKey.toByte()
        pkt[1] = 0
        System.arraycopy(hdr, 0, pkt, 2, hdr.size)
        if (extra.isNotEmpty()) System.arraycopy(extra, 0, pkt, 2 + hdr.size, extra.size)
        System.arraycopy(body, 0, pkt, 2 + hdr.size + extra.size, body.size)
        pkt[1] = (crc7Buff(pkt, 2) and 0x7F).toByte()
        return pkt
    }

    class AutoMovePilot(private val state: MoveState) {
        private var pos: DoubleArray? = null
        private var anchor: DoubleArray? = null
        private var target: DoubleArray? = null
        private var targetSetAtMs: Long = 0L
        private var seenSeq: Int = 0
        private var heading: Double = Random.nextDouble(-PI, PI)
        private var lastSendMs: Long = System.currentTimeMillis()

        fun buildNextPacketOrNull(keyBytes: ByteArray, mask: String): ByteArray? {
            val sSlot = state.slot ?: return null
            val sPos = state.serverPos ?: return null
            if (pos == null) {
                pos = doubleArrayOf(sPos[0].toDouble(), sPos[1].toDouble(), sPos[2].toDouble())
                anchor = pos!!.clone()
                seenSeq = state.serverUpdateSeq
            }
            val curPos = pos!!
            val nowMs = System.currentTimeMillis()
            val dtMs = (nowMs - lastSendMs).coerceAtLeast(10L).toDouble()
            lastSendMs = nowMs

            val pxState = state.serverPhysxState ?: 0L
            if (state.serverUpdateSeq != seenSeq) {
                seenSeq = state.serverUpdateSeq
                val sx = sPos[0].toDouble()
                val sy = sPos[1].toDouble()
                val sz = sPos[2].toDouble()
                if (pxState != 0L || hypot(sx - curPos[0], sz - curPos[2]) > 800.0 || kotlin.math.abs(sy - curPos[1]) > 300.0) {
                    curPos[0] = sx; curPos[1] = sy; curPos[2] = sz
                    if (pxState == 0L) anchor = curPos.clone()
                }
            }

            var ux = sin(heading)
            var uz = cos(heading)
            var stick = doubleArrayOf((ux * 100).roundToInt().toDouble(), 0.0, (uz * 100).roundToInt().toDouble())
            val moveInput: DoubleArray
            val vel: DoubleArray
            val pose: Long

            if (pxState != 0L) {
                moveInput = if (pxState == 2L || pxState == 4L) doubleArrayOf(-71.0, 71.0) else doubleArrayOf(0.0, 0.0)
                vel = doubleArrayOf(0.0, state.serverVelY.toDouble(), 0.0)
                pose = if (pxState == 4L) 5L else 0L
                heading += Random.nextDouble(-0.08, 0.08)
            } else {
                val anc = anchor ?: curPos
                if (target == null || (nowMs - targetSetAtMs) > 8000L) {
                    val ang = Random.nextDouble(-PI, PI)
                    val dist = Random.nextDouble(400.0, 2500.0)
                    target = doubleArrayOf(anc[0] + sin(ang) * dist, curPos[1], anc[2] + cos(ang) * dist)
                    targetSetAtMs = nowMs
                }
                val tgt = target!!
                val dx = tgt[0] - curPos[0]
                val dz = tgt[2] - curPos[2]
                if (hypot(dx, dz) < 120.0) {
                    target = null
                    moveInput = doubleArrayOf(0.0, 0.0)
                    vel = doubleArrayOf(0.0, 0.0, 0.0)
                    pose = 0L
                } else {
                    val want = atan2(dx, dz)
                    val diff = ((want - heading + PI) % (2.0 * PI) + 2.0 * PI) % (2.0 * PI) - PI
                    val maxTurn = Math.toRadians(18.0)
                    heading += diff.coerceIn(-maxTurn, maxTurn)
                    ux = sin(heading); uz = cos(heading)
                    stick = doubleArrayOf(ux * 100.0, 0.0, uz * 100.0)
                    moveInput = doubleArrayOf(stick[0], stick[2])
                    val speed = 450.0 * Random.nextDouble(0.85, 1.05)
                    val step = speed * dtMs / 100.0
                    vel = doubleArrayOf(ux * speed, 0.0, uz * speed)
                    pose = 2L
                    curPos[0] += ux * step
                    curPos[2] += uz * step
                }
            }

            val facing = floatArrayOf(sin(heading).toFloat(), 0f, cos(heading).toFloat())
            val rtt = state.rttMs ?: 45
            val ack = state.pendingAck?.also { state.pendingAck = null }
            return buildPlayerStateSync2001(
                keyBytes = keyBytes,
                mask = mask,
                slot = sSlot,
                pos = curPos,
                stick = stick,
                moveInput = moveInput,
                vel = vel,
                physxState = pxState,
                physxPose = pose,
                facing = facing,
                netTick = rtt.coerceIn(10, 1000).toLong(),
                counterMs = (nowMs - state.sessionStartMs).coerceAtLeast(0L),
                ackOrder = ack
            )
        }
    }
}
