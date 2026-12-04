package com.example.engine

import java.io.ByteArrayOutputStream
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

object GarenaProto {

    const val APP_ID = 100067
    const val RELEASE_VERSION = "OB55"
    const val DEFAULT_GAME_VERSION = "1.132.21"
    const val DEFAULT_IND_GAME_VERSION = "1.134.14"
    const val DEFAULT_VERSION_CODE = "2019121229"
    const val GA_SV = "1794926872"
    const val UNITY_VERSION = "2018.4.12f1"
    const val UNITY_CLIENT_VERSION = "2022.3.47f1"
    const val SKILL_HOMOR = 5506
    const val DEFAULT_BIO = "SRx \nFREE GLORY BOT TELIGRAM\n@SR GAMER"
    const val DEFAULT_NICK_PREFIX = "SRx"
    const val DEFAULT_VERCFG_SIGN = "1.ca0297f5195a4bdf"

    const val HEX_KEY = "2ee44819e9b4598845141067b281621874d0d5d7af9d8f7e00c1e54715b7d1e3"
    val AES_KEY: ByteArray = "Yg&tc%DEuh6%Zc^8".toByteArray(Charsets.US_ASCII)
    val AES_IV: ByteArray = "6oyZDr22E3ychjM%".toByteArray(Charsets.US_ASCII)

    val KEYSTREAM = byteArrayOf(
        0x30, 0x30, 0x30, 0x32, 0x30, 0x31, 0x37, 0x30,
        0x30, 0x30, 0x30, 0x30, 0x32, 0x30, 0x31, 0x37,
        0x30, 0x30, 0x30, 0x30, 0x30, 0x32, 0x30, 0x31,
        0x37, 0x30, 0x30, 0x30, 0x30, 0x30, 0x32, 0x30
    )

    val FIELD_102_BYTES: ByteArray by lazy {
        createProto(mapOf(8 to 3602980918476556118L))
    }

    val FIELD_102_BD_BYTES: ByteArray = hexToBytes("4a00124f025c0f0231")

    val CLAIM_AVATAR_BYTES: ByteArray = hexToBytes("27D278C557914A29991290FC2DC8F6D2")
    val CHOOSE_PIC_BYTES: ByteArray = hexToBytes("9BB7A317CD235254FED71EC2EBA1E718")

    fun buildHomerPresetLoadoutProto(): ByteArray {
        val fields = linkedMapOf<Int, Any>(
            1 to linkedMapOf(1 to 102000037),
            2 to linkedMapOf(1 to 102000037, 2 to 50462976, 3 to 414929892933512066L, 4 to 0),
            6 to linkedMapOf(
                1 to linkedMapOf(
                    1 to 1,
                    2 to 102000037,
                    3 to linkedMapOf(1 to 3, 2 to SKILL_HOMOR),
                    6 to "PRESET 1",
                    7 to 1
                )
            ),
            11 to 1
        )
        return createProto(fields)
    }

    val MINI_FIELD_22_BLOB: ByteArray = hexToBytes(
        "4747524501010100620200001052aa0d669c6a368f08338060d2ee0690053af84a41edcd3558556ec10f24f4" +
            "6c93ac64ca41a16732c46a2cb071246a79b8929032f9e1b6f4ef331bd53cabf29b09b97349a46e9863c0314e" +
            "1a0d80819fef8aabf03876b3d037db354a7ccb5c1bce96411fb3753f6f50e44c69c4ed617fa30efb8ffc0517" +
            "ff2f636739be1f304d999cfd6fd48bf69454199794c3dc88f55a4bdbd66534d5a061359cdfd1fb680cd37918" +
            "df9fdb3cf7d80067b0a3506c90063cf62b2ccec11e23913a2fd7c4ef091331967bb518a5ad1e551146b90821" +
            "be800883abadde39d6c80a5d798611466c748f075481806c5842ce45e6bd4e3368ec08fe2ec41ceb880cd862" +
            "49eb71693f79f0bccf9e590c3fae12519fe08c7a1905d0927690109e0df28574bb14847225db1a59230e6662" +
            "ed7730e15ff9a6c815cb41b420edeada735a4b03e181037c37c2c850257311df2f07b0a56e759372cbd0268e" +
            "3f13a292ee4373e38ab5096e0342a5e0d7fec6da2bbc265d74baadd2b24ee4f74862f82c21d6694bac53f8ce" +
            "80312a30068a6276a641c19b11d0305c6fe2f531ac7de578b29f543697f5c73663e6f23aa15277b6122dcd4d" +
            "4171e38f9ac0b173f39c58416a16c5c1f4a35acd065ce78f449cf538a249339e763272d458e4ed86c976591a" +
            "9c066b3a37111e44091eb6b5a795249f3e5145db022a6055f2cc675936391312f688f89627845df222a91156" +
            "555225be36f9714a0ba50246d0f003bda3c9c1292ab73b4f79635ddd023218eda93a302d79e023404c143965" +
            "44a930b98ed54771aca7fec10d095587685b473e81a9619764fad9256529dcd6e911f4f4629612287d4ee3ec" +
            "5389f6ec4ec020b0e2aac017232a9197be9e46239ce690fe5d4872b2e98e651510c971667f3aca8b59f3e9d5" +
            "0e43"
    )

    val FIELD_22_BLOB: ByteArray = hexToBytes(
        "47475245010101006d020000b260ee08e1f86b4c57f9c70f86bba26ed5d1436bcf52e142db3249d905eded757764991ca31a8373cdd26eab" +
            "91b80f3f1f6f262f4f10b895d7b6937ddba30a27197453890e9da49373f736c679b8254e2f8e1623e91084a5fdd5374fe478ff99e010834553fddeb" +
            "0bec4018d142e49df9bb236675b67e852f92a43586f7a7d4d0d7a197a1d4da32714dab4d069ad53214e2c33b3877420a12459738c4c619cbd815fa8" +
            "78bbd104776bb3e1ac7818d5397b04a666ac57f682763ff2df31bc2f846ddc7904f3dce1bda0c4b01f9698e9166f98c84f92640abe3f6317834a42e" +
            "5c12573b46842c1a6ea8fe6ca9c006dca48a2087e1f983dfb5692771e4a0b15b337ad669b1d08b40862b176bace5331b49a767375b1a8469012aa70" +
            "a67b55fe71b72478201d0b3ac7269c064c960361e92ee7ba8a42cc6b582bf9b965fb388fa9172ad44c4b073ac23c02080a6bcd106b691ffdf4c7cf7" +
            "1e42f2063fcf196e9bddc5e85be1fe5048eb1b31b460efbb46d76195eef9904c4cba326f2e17ff51fec17dd965aa06dadd4ab07d6966e4a7c38e8af" +
            "d66dfde56c872bb87516a8f7313c797e4d80e5ad4a5f7afad95c1e0449254adae052e71a3fb98399f93ab30848e0d23252dd45e6fd41bc5fa7303df" +
            "b846a8fd713a0032a0b0ae96dfba1bbe41d20abd8099e2cb7fccc329d25bd153029139ef05d090a5093ea557693c0a8d491395b8a23ca844b3887dd" +
            "5dfc29ac06f4b9be87883a793211b973465e2644c4f5de02b8ab01571401203fc2740423826858cc6da0194c195d27aac4ec4b9d23d506c1501d064" +
            "40aca3fc180926d75d4a004d3dff21eb4ea1e8c86e6c9627248eff953e1d192d5c8efc006a7e512388ef2ebdb72ee3ad42d719f28e8f994e12ebf4c" +
            "79f2ffe3abd7408ccd2236a7b89b2606247a732c10c4"
    )

    private val BR_HEX_BYTES: ByteArray = hexToBytes(
        "080112800a0a010110013a110a044944433110aa011a064555524f50453a100a044944433210311a064555524f5045" +
            "40014a0801090a0b1219202758016291090a80013038384638324246303241393637363730323031303130303030" +
            "3030303030303030303031363030303130303135303030323232463937454545304630303030303034363736323531" +
            "3430303030303030303030303030303030303030303030303030303030303030303030303030306666303030303030" +
            "3030636163666131366410241afb02735d5e571400024a775d45414d1a041b1c001f11010449715f4243481a001e" +
            "1d071c1703004b1a4066785c524570735c51486775421b5c5a4c07504042685a63610816054e19025e7519600147" +
            "7c015165406370195f5547404e4550640103020f1304064863754268676c755f65576e40467e5f0a417a4701026d" +
            "675d6e73670b1108495a4c6a0b78470b740065645e525a057258425f584a447d4e6759440c11044e7c596d7f4b62" +
            "5f7d04055a47505c4e1d6b5b4107447d7201057d7f0f14084e430457674f7e517d72015172415d027473577c4d61" +
            "5f79535256780911030f4d5e027a797f614165067806505d53777750475e75064257076500460817014e741e7e50" +
            "78487e7a7c465e7669767153497064605a7376677773550d160148037e18675966787f4c42607a645f577e7b44" +
            "1b460776026b18685d0b110205490060020f70676175654674706671797f41067346677c4e06585e780f15074c57" +
            "047b40517075415f6364027259674b5b0166407f7340600407770a22047a5d5c52300b3a0a167305067162727516" +
            "134208312e3133302e3232480350015ae90403626253513635686e556f4e36416456324b796f566c636f47777648" +
            "4f624e56526c4d727073504b4f43654177616848494176795556497273743752737149734a7a786b324752526837" +
            "7a2f637664626d504f6a73552f79626d38547a4c69586d2f474351696d494b53486833447955726f39515152756c" +
            "34545350626d6d624b7949565937545671577059455372323646572f59624578507338514f706d317372785455736c" +
            "30796a434144444d4f34616a654b615753366361496c554b4963797a494e396d52516f715277687939797257476d" +
            "337a644345337a6a61436f492f5a585233656f65365a42647a64677654636b6b665733356e4d4c6a6a56507256" +
            "4b6433523172756174394e50514150724a5546627859696c4c5a3859707336654d5447666b6649793574666a526c" +
            "314d4648706b51774c6373374439656378566c41636f374e664f6d2b30654756466c443474447870677138553359" +
            "5973587645384842502f70666c767a737138316a32524f4d7857437556445442492f684735625462773166456e42" +
            "49725162762b636144775147696f74554e316d4c4b77734379456f4766706746614251457645672b736a764c4c78" +
            "704743334c304a5344532f74526169504354553344374e6249306547516651622f5a466f4c36455630775a324d6f" +
            "583932414c572f5049752f56634663584e70596b356f7966326151416a536971486a2f363276354843644f525551" +
            "303578754e6171795251625653704654303137655237675255636b4966366c6f447476342b514e4a4670766d7475" +
            "7077707774396a5a5974437a4b56743657726d6e36785837706658456251555434684f3758a201050803108703a2" +
            "01050804108103a20105080510c001a20105081d10cc01a2010408161078a20105080e10af01a201020815"
    )

    private val OB55_MAP_RESOURCES: List<Map<Int, Any>> = listOf(
        mapOf(1 to 3, 2 to 394),
        mapOf(1 to 4, 2 to 391),
        mapOf(1 to 5, 2 to 192),
        mapOf(1 to 29, 2 to 204),
        mapOf(1 to 22, 2 to 120),
        mapOf(1 to 14, 2 to 175),
        mapOf(1 to 21)
    )

    data class DecodedField(
        val wireType: Int,
        val varint: Long? = null,
        val bytes: ByteArray? = null
    ) {
        fun asString(): String? = bytes?.let {
            val s = it.toString(Charsets.UTF_8)
            if (s.isNotEmpty()) s else null
        }

        fun asPrintableString(): String? = bytes?.let {
            val s = it.toString(Charsets.UTF_8)
            if (s.isNotEmpty() && s.all { ch -> ch.code in 32..126 || ch == '\n' || ch == '\r' || ch == '\t' }) {
                s
            } else null
        }

        fun asNested(): Map<Int, List<DecodedField>> =
            bytes?.let { decodeProtobufRaw(it) } ?: emptyMap()
    }

    fun hexToBytes(hex: String): ByteArray {
        val clean = hex.trim()
        val len = clean.length
        val out = ByteArray(len / 2)
        var i = 0
        while (i + 1 < len) {
            out[i / 2] = ((Character.digit(clean[i], 16) shl 4) + Character.digit(clean[i + 1], 16)).toByte()
            i += 2
        }
        return out
    }

    fun bytesToHex(bytes: ByteArray): String {
        val sb = StringBuilder(bytes.size * 2)
        for (b in bytes) {
            val v = b.toInt() and 0xFF
            sb.append(Character.forDigit(v ushr 4, 16))
            sb.append(Character.forDigit(v and 0x0F, 16))
        }
        return sb.toString()
    }

    fun aesEncrypt(plain: ByteArray, key: ByteArray = AES_KEY, iv: ByteArray = AES_IV): ByteArray {
        val k = if (key.size == 16) key else AES_KEY
        val v = if (iv.size == 16) iv else AES_IV
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(k, "AES"), IvParameterSpec(v))
        return cipher.doFinal(plain)
    }

    fun hmacSha256Hex(payload: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(HEX_KEY.toByteArray(Charsets.UTF_8), "HmacSHA256"))
        return bytesToHex(mac.doFinal(payload.toByteArray(Charsets.UTF_8)))
    }

    fun encodeOpenIdKeystream(openId: String): ByteArray {
        val out = ByteArray(openId.length)
        for (i in openId.indices) {
            out[i] = ((openId[i].code xor (KEYSTREAM[i % KEYSTREAM.size].toInt() and 0xFF)) and 0xFF).toByte()
        }
        return out
    }

    fun encodeVarint(n: Long): ByteArray {
        if (n < 0) return ByteArray(0)
        val out = ByteArrayOutputStream()
        var v = n
        while (true) {
            val b = (v and 0x7FL).toInt()
            v = v ushr 7
            if (v != 0L) {
                out.write(b or 0x80)
            } else {
                out.write(b)
                break
            }
        }
        return out.toByteArray()
    }

    fun encodeVarintUnsigned(n: Long): ByteArray {
        val out = ByteArrayOutputStream()
        var v = n
        while (true) {
            val b = (v and 0x7FL).toInt()
            v = v ushr 7
            if (v != 0L) {
                out.write(b or 0x80)
            } else {
                out.write(b)
                break
            }
        }
        return out.toByteArray()
    }

    fun decodeVarint(data: ByteArray, startOffset: Int): Pair<Long, Int>? {
        var result = 0L
        var shift = 0
        var offset = startOffset
        while (offset < data.size) {
            val b = data[offset].toInt() and 0xFF
            offset++
            result = result or ((b.toLong() and 0x7FL) shl shift)
            if ((b and 0x80) == 0) {
                return result to offset
            }
            shift += 7
            if (shift > 63) return null
        }
        return null
    }

    fun decodeProtobufRaw(data: ByteArray): Map<Int, List<DecodedField>> {
        val map = linkedMapOf<Int, MutableList<DecodedField>>()
        var offset = 0
        while (offset < data.size) {
            val tagPair = decodeVarint(data, offset) ?: break
            val tag = tagPair.first
            offset = tagPair.second
            if (tag == 0L) break
            val fn = (tag ushr 3).toInt()
            val wt = (tag and 0x7L).toInt()
            if (fn <= 0) break
            when (wt) {
                0 -> {
                    val vp = decodeVarint(data, offset) ?: break
                    offset = vp.second
                    map.getOrPut(fn) { mutableListOf() }.add(DecodedField(0, varint = vp.first))
                }
                2 -> {
                    val lp = decodeVarint(data, offset) ?: break
                    val len = lp.first.toInt()
                    offset = lp.second
                    if (len < 0 || offset + len > data.size) break
                    val sub = data.copyOfRange(offset, offset + len)
                    offset += len
                    map.getOrPut(fn) { mutableListOf() }.add(DecodedField(2, bytes = sub))
                }
                5 -> {
                    if (offset + 4 > data.size) break
                    offset += 4
                }
                1 -> {
                    if (offset + 8 > data.size) break
                    offset += 8
                }
                else -> break
            }
        }
        return map
    }

    fun createProto(fields: Map<Int, Any>, sortKeys: Boolean = false): ByteArray {
        val out = ByteArrayOutputStream()
        val keys = if (sortKeys) fields.keys.sorted() else fields.keys.toList()
        for (fn in keys) {
            val v = fields[fn] ?: continue
            writeProtoEntry(out, fn, v, sortKeys)
        }
        return out.toByteArray()
    }

    @Suppress("UNCHECKED_CAST")
    private fun writeProtoEntry(out: ByteArrayOutputStream, fn: Int, value: Any, sortKeys: Boolean) {
        when (value) {
            is Boolean -> {
                out.write(encodeVarint(((fn.toLong()) shl 3) or 0L))
                out.write(encodeVarint(if (value) 1L else 0L))
            }
            is Int -> {
                out.write(encodeVarint(((fn.toLong()) shl 3) or 0L))
                out.write(encodeVarint(value.toLong()))
            }
            is Long -> {
                out.write(encodeVarint(((fn.toLong()) shl 3) or 0L))
                out.write(encodeVarintUnsigned(value))
            }
            is String -> {
                val enc = value.toByteArray(Charsets.UTF_8)
                out.write(encodeVarint(((fn.toLong()) shl 3) or 2L))
                out.write(encodeVarint(enc.size.toLong()))
                out.write(enc)
            }
            is ByteArray -> {
                out.write(encodeVarint(((fn.toLong()) shl 3) or 2L))
                out.write(encodeVarint(value.size.toLong()))
                out.write(value)
            }
            is Map<*, *> -> {
                val nestedMap = value.entries.associate { (k, v) ->
                    k.toString().toInt() to (v as Any)
                }
                val sub = createProto(nestedMap, sortKeys)
                out.write(encodeVarint(((fn.toLong()) shl 3) or 2L))
                out.write(encodeVarint(sub.size.toLong()))
                out.write(sub)
            }
            is List<*> -> {
                for (item in value) {
                    if (item != null) writeProtoEntry(out, fn, item, sortKeys)
                }
            }
        }
    }

    fun sqPrefix(base: String, region: String): String {
        val reg = region.uppercase()
        return when {
            reg == "ID" || reg == "BD" -> base + "19"
            reg == "IND" -> base + "14"
            else -> base + "15"
        }
    }

    fun createPacket(protoBytes: ByteArray, prefixHex: String, key: ByteArray, iv: ByteArray): ByteArray {
        val encHex = bytesToHex(aesEncrypt(protoBytes, key, iv))
        val byteLen = encHex.length / 2
        var hexLen = byteLen.toString(16)
        if (hexLen.length % 2 != 0) hexLen = "0$hexLen"
        val padLen = (12 - prefixHex.length - hexLen.length).coerceAtLeast(0)
        return hexToBytes(prefixHex + "0".repeat(padLen) + hexLen + encHex)
    }

    fun buildTcpStartupPacket(
        accountId: Long,
        jwtToken: String,
        serverTime: Long,
        key: ByteArray,
        iv: ByteArray,
        region: String = "BD",
        typ: String = "OnLine"
    ): ByteArray {
        val uidHex = accountId.toString(16).padStart(16, '0')
        val tsHex = (serverTime and 0xFFFFFFFFL).toString(16).padStart(8, '0')
        val encHex = bytesToHex(aesEncrypt(jwtToken.toByteArray(Charsets.UTF_8), key, iv))
        val encLenHex = (encHex.length / 2).toString(16).padStart(8, '0')
        val reg = region.uppercase()
        return if (typ == "OnLine") {
            val pfx = when (reg) {
                "ID", "BD" -> "7219"
                "IND" -> "7214"
                else -> "7215"
            }
            hexToBytes("$pfx$uidHex${tsHex}00000000$encLenHex$encHex")
        } else {
            val pfx = when (reg) {
                "ID", "BD" -> "9219"
                "IND" -> "9214"
                else -> "9215"
            }
            hexToBytes("$pfx$uidHex$tsHex$encLenHex$encHex")
        }
    }

    fun keepAliveBytes(region: String = "BD"): ByteArray {
        val reg = region.uppercase()
        val hex = when {
            reg == "ID" || reg == "BD" -> "0219"
            reg == "IND" -> "0214"
            else -> "0215"
        }
        return hexToBytes(hex)
    }

    fun createTeamPacket(
        key: ByteArray,
        iv: ByteArray,
        region: String = "BD",
        gameVersion: String = DEFAULT_GAME_VERSION,
        mode: Int = 1,
        matchMode: Int = 1
    ): ByteArray {
        val reg = region.uppercase()
        val cmd = sqPrefix("05", reg)
        val fields = linkedMapOf<Int, Any>(
            1 to 1,
            2 to linkedMapOf(
                2 to hexToBytes("01"),
                3 to mode,
                4 to 3,
                5 to "en",
                8 to linkedMapOf(1 to "IDC3", 2 to 123, 3 to reg),
                9 to 2,
                10 to hexToBytes("01090a0b1219202729"),
                11 to 1,
                13 to matchMode,
                14 to linkedMapOf(
                    1 to "08FBA33B4BABE2790205390333330000009700050092005F72697EB2134DCBB2467625142201040e38e848dc0e748c3f6aa04d81000000ff1113090dcacfa16d",
                    2 to 478,
                    3 to "7e585d55",
                    4 to "y[Z]",
                    6 to 12,
                    7 to "15686677735a7506101c",
                    8 to gameVersion,
                    9 to 3,
                    10 to 1,
                    11 to "03626253513637754174"
                ),
                19 to 329,
                21 to hexToBytes("374f521955"),
                24 to OB55_MAP_RESOURCES,
                27 to "a_6534489873065906362"
            )
        )
        return createPacket(createProto(fields), cmd, key, iv)
    }

    fun teamFreshPacket(accountId: Long, key: ByteArray, iv: ByteArray, region: String = "BD"): ByteArray {
        val cmd = sqPrefix("05", region)
        val fields = mapOf(1 to 72, 2 to mapOf(1 to accountId))
        return createPacket(createProto(fields), cmd, key, iv)
    }

    fun invitePlayerPacket(targetUid: Long, key: ByteArray, iv: ByteArray, region: String = "BD"): ByteArray {
        val reg = region.uppercase()
        val fields = mapOf(1 to 2, 2 to mapOf(1 to targetUid, 2 to reg, 4 to 1))
        return createPacket(createProto(fields), sqPrefix("05", reg), key, iv)
    }

    fun acceptTeamInvitePacket(
        inviterUid: Long,
        groupId: String,
        key: ByteArray,
        iv: ByteArray,
        region: String = "BD",
        gameVersion: String = DEFAULT_GAME_VERSION
    ): ByteArray {
        val reg = region.uppercase()
        val fields = linkedMapOf<Int, Any>(
            1 to 4,
            2 to linkedMapOf(
                1 to inviterUid,
                3 to inviterUid,
                4 to hexToBytes("0107090a0b120f19202729"),
                8 to 1,
                9 to linkedMapOf(
                    1 to "08FBA33B0522052002041B0222220007000C00010004000547E265AE1080779546762514110104076fa2e8770e748c3f6a68ed75000000ff08080500cacfa16d",
                    2 to 235,
                    3 to linkedMapOf(14 to 80, 11 to 86),
                    4 to "{Y\\R",
                    6 to 13,
                    7 to linkedMapOf(2 to 4),
                    8 to gameVersion,
                    9 to 2,
                    10 to 1,
                    11 to "0362625351"
                ),
                10 to groupId,
                11 to linkedMapOf(1 to "IDC3", 2 to 107, 3 to reg),
                13 to "en",
                16 to "374f5219",
                20 to linkedMapOf(1 to 21),
                23 to "a_6534489873065906362",
                24 to "https://dl-sg-production.freefiremobile.com/",
                27 to linkedMapOf(1 to 2, 2 to 4)
            )
        )
        return createPacket(createProto(fields), sqPrefix("05", reg), key, iv)
    }

    fun readyForGamePacket(uid: Long, key: ByteArray, iv: ByteArray, region: String = "BD"): ByteArray {
        val cmd = sqPrefix("05", region)
        val fields = mapOf(1 to 15, 2 to mapOf(1 to uid, 2 to 1))
        return createPacket(createProto(fields), cmd, key, iv)
    }

    fun startMatchTeamPacket(
        accountId: Long,
        key: ByteArray,
        iv: ByteArray,
        region: String = "BD",
        mode: Int = 1,
        matchMode: Int = 1
    ): ByteArray {
        val reg = region.uppercase()
        val cmd = sqPrefix("05", reg)
        val fields = linkedMapOf<Int, Any>(
            1 to 9,
            2 to linkedMapOf(
                1 to accountId,
                3 to mode,
                4 to 3,
                7 to linkedMapOf(1 to "IDC3", 2 to 410, 3 to reg),
                8 to matchMode,
                13 to matchMode,
                14 to matchMode
            )
        )
        return createPacket(createProto(fields), cmd, key, iv)
    }

    fun startGameBattleRoyalePacket(region: String, key: ByteArray, iv: ByteArray): ByteArray {
        val enc = aesEncrypt(BR_HEX_BYTES, key, iv)
        val plen = enc.size
        var hl = plen.toString(16)
        if (hl.length == 1) hl = "0$hl"
        val reg = region.uppercase()
        val pfx = when {
            reg == "BD" || reg == "ID" -> "031900"
            reg == "IND" -> "031400"
            else -> "031500"
        }
        val finalHex = pfx + "0".repeat((6 - hl.length).coerceAtLeast(0)) + hl + bytesToHex(enc)
        return hexToBytes(finalHex)
    }

    fun parseTeamRoster(inner: ByteArray): Pair<String?, Set<String>> {
        var teamCode: String? = null
        val uids = linkedSetOf<String>()
        try {
            val top = decodeProtobufRaw(inner)
            val subcmd = top[4]?.firstOrNull()?.varint
            val teamObjs = mutableListOf<Map<Int, List<DecodedField>>>()
            for (f5 in top[5].orEmpty()) {
                val b = f5.bytes ?: continue
                val mf = decodeProtobufRaw(b)
                teamObjs.add(mf)
                for (f1 in mf[1].orEmpty()) {
                    val fb = f1.bytes ?: continue
                    val subF1 = decodeProtobufRaw(fb)
                    if (subcmd == 12L) {
                        for (v in subF1[1].orEmpty()) {
                            val num = v.varint ?: continue
                            if (num > 100000L) uids.add(num.toString())
                        }
                    } else {
                        teamObjs.add(subF1)
                    }
                }
            }
            for (obj in teamObjs) {
                for (codeF in obj[11].orEmpty()) {
                    val s = codeF.asString()?.trim() ?: continue
                    if (s.length == 7 && s.all { it.isDigit() }) {
                        teamCode = s
                    }
                }
                for (m in obj[6].orEmpty()) {
                    val mb = m.bytes ?: continue
                    val mm = decodeProtobufRaw(mb)
                    val uidVal = mm[1]?.firstOrNull()?.varint
                    if (uidVal != null && uidVal > 100000L) {
                        uids.add(uidVal.toString())
                    }
                }
            }
        } catch (_: Exception) {
        }
        return teamCode to uids
    }

    data class InviteParseResult(
        val groupId: String?,
        val teamCode: String?,
        val candidateUids: List<String>
    )

    fun parseInvitePacket(raw: ByteArray, ownUid: String, ownAccId: String?): InviteParseResult {
        var bestMap: Map<Int, List<DecodedField>> = emptyMap()
        var bestScore = 0
        for (byteOff in listOf(5, 4, 3, 6, 7, 2, 8, 0, 10, 1)) {
            if (byteOff >= raw.size || raw.size - byteOff < 2) continue
            val cand = decodeProtobufRaw(raw.copyOfRange(byteOff, raw.size))
            if (cand.size > bestScore) {
                bestScore = cand.size
                bestMap = cand
            }
        }
        if (bestMap.isEmpty()) return InviteParseResult(null, null, emptyList())

        var targetMap: Map<Int, List<DecodedField>> = bestMap
        for (kp in listOf(5, 4, 6, 2, 1)) {
            val nested = bestMap[kp]?.firstOrNull()?.asNested()
            if (nested != null && nested.size >= 3) {
                targetMap = nested
                break
            }
        }

        fun extractCandidates(m: Map<Int, List<DecodedField>>): List<String> {
            val out = mutableListOf<String>()
            m.values.flatten().forEach { df ->
                df.asString()?.let { out.add(it) }
                df.varint?.let { out.add(it.toString()) }
                val sub = df.asNested()
                for (kk in 1..8) {
                    sub[kk]?.firstOrNull()?.let { sf ->
                        sf.asString()?.let { out.add(it) }
                        sf.varint?.let { out.add(it.toString()) }
                    }
                }
            }
            return out
        }

        val allStrings = extractCandidates(targetMap) + extractCandidates(bestMap)

        fun isValidGroupId(valStr: String): Boolean {
            val s = valStr.trim()
            if (s.length !in 16..48) return false
            if (s.startsWith("a_") || s.startsWith("http") || s.startsWith("OB") ||
                s.startsWith("IDC") || s.startsWith("com.")
            ) return false
            return s.all { it.code in 33..126 }
        }

        val groupId = allStrings.firstOrNull { isValidGroupId(it) }
        val teamCode = allStrings.firstOrNull { it.length == 7 && it.all { c -> c.isDigit() } }
        val uidCandidates = allStrings.filter { cs ->
            cs.length in 8..15 && cs.all { it.isDigit() } &&
                cs != ownUid && cs != ownAccId && cs != teamCode
        }.distinct()

        return InviteParseResult(groupId, teamCode, uidCandidates)
    }

    data class MatchFoundInfo(
        val accountId: Long,
        val serverIpPort: String,
        val udpKey: String,
        val token: String,
        val matchCode: String,
        val blockVal: Long
    )

    fun parseMatchFound(raw: ByteArray): MatchFoundInfo? {
        for (byteOff in listOf(5, 4, 3, 6, 2, 0)) {
            if (byteOff >= raw.size) continue
            val res = decodeProtobufRaw(raw.copyOfRange(byteOff, raw.size))
            if (!res.containsKey(5) && !res.containsKey(42)) continue

            var matchCode = res[42]?.firstOrNull()?.let {
                it.asString() ?: it.varint?.toString()
            }
            val r5 = res[5]?.firstOrNull()?.asNested() ?: emptyMap()
            val serverIpPort = r5[2]?.firstOrNull()?.asString()
            val udpKey = r5[3]?.firstOrNull()?.asString()
            val token = r5[4]?.firstOrNull()?.asString()
            r5[42]?.firstOrNull()?.let {
                matchCode = it.asString() ?: it.varint?.toString() ?: matchCode
            }
            val blockVal = r5[1]?.firstOrNull()?.varint ?: 0L
            val accId = res[1]?.firstOrNull()?.varint ?: 0L
            if (!token.isNullOrBlank() && !udpKey.isNullOrBlank() && !matchCode.isNullOrBlank() && !serverIpPort.isNullOrBlank()) {
                return MatchFoundInfo(accId, serverIpPort, udpKey, token, matchCode!!, blockVal)
            }
        }
        return null
    }
}
