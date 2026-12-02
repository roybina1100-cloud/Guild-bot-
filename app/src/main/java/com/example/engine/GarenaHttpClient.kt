package com.example.engine

import android.content.Context
import com.example.security.CryptoVault
import okhttp3.Dns
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.net.Inet4Address
import java.net.InetAddress
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.random.Random

class GarenaHttpClient(private val context: Context) {

    data class VersionConfig(
        val releaseVersion: String,
        val remoteVersion: String,
        val serverUrl: String,
        val gopUrl: String,
        val appVersion: String
    )

    sealed class GrantOutcome {
        data class Ok(val openId: String, val accessToken: String, val platform: String) : GrantOutcome()
        data object Banned : GrantOutcome()
        data object Failed : GrantOutcome()
    }

    sealed class LoginOutcome {
        data class Ok(val session: BotSession) : LoginOutcome()
        data object Banned : LoginOutcome()
        data object Failed : LoginOutcome()
    }

    private val dnsCache = ConcurrentHashMap<String, Pair<List<InetAddress>, Long>>()
    private val versionCache = ConcurrentHashMap<String, Pair<VersionConfig, Long>>()
    private val verCfgSignCache = ConcurrentHashMap<String, String>()
    private val rng = SecureRandom()

    private val dohLookupClient = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        .build()

    private val cloudflareDns = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            val cached = dnsCache[hostname]
            val now = System.currentTimeMillis()
            if (cached != null && now < cached.second) {
                return cached.first
            }
            val dohIps = resolveViaCloudflare(hostname)
            if (dohIps.isNotEmpty()) {
                dnsCache[hostname] = dohIps to (now + 300_000L)
                return dohIps
            }
            return try {
                Dns.SYSTEM.lookup(hostname)
            } catch (_: Exception) {
                listOf(InetAddress.getByName("202.81.106.94"))
            }
        }
    }

    val httpClient: OkHttpClient = OkHttpClient.Builder()
        .dns(cloudflareDns)
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    fun resolveHostIp(host: String): String {
        val parts = host.split(".")
        if (parts.size == 4 && parts.all { p -> p.toIntOrNull() in 0..255 }) {
            return host
        }
        return try {
            cloudflareDns.lookup(host)
                .firstOrNull { it is Inet4Address }?.hostAddress
                ?: cloudflareDns.lookup(host).firstOrNull()?.hostAddress
                ?: "202.81.106.94"
        } catch (_: Exception) {
            "202.81.106.94"
        }
    }

    private fun resolveViaCloudflare(hostname: String): List<InetAddress> {
        val parts = hostname.split(".")
        if (parts.size == 4 && parts.all { p -> p.toIntOrNull() in 0..255 }) {
            return listOf(InetAddress.getByName(hostname))
        }
        return try {
            val req = Request.Builder()
                .url("https://cloudflare-dns.com/dns-query?name=$hostname&type=A")
                .header("Accept", "application/dns-json")
                .get()
                .build()
            dohLookupClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return emptyList()
                val body = resp.body?.string() ?: return emptyList()
                val json = JSONObject(body)
                val answers = json.optJSONArray("Answer") ?: return emptyList()
                val out = mutableListOf<InetAddress>()
                for (i in 0 until answers.length()) {
                    val item = answers.optJSONObject(i) ?: continue
                    if (item.optInt("type", 0) == 1) {
                        val ip = item.optString("data", "").trim()
                        if (ip.isNotEmpty()) {
                            out.add(InetAddress.getByName(ip))
                        }
                    }
                }
                out
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun regionLang(region: String): String = when (region.uppercase()) {
        "BD" -> "bn"
        "IND" -> "hi"
        "PK" -> "ur"
        "ID" -> "id"
        "ME" -> "ar"
        "TH" -> "th"
        "VN" -> "vi"
        "BR" -> "pt"
        "SAC" -> "es"
        "RU", "CIS" -> "ru"
        else -> "en"
    }

    private val regionalIps = mapOf(
        "BD" to listOf("103.145.210.140", "103.191.178.178", "103.191.179.228", "103.205.180.12", "103.108.144.50"),
        "IND" to listOf("103.212.144.10", "49.36.128.45", "106.51.72.18", "117.211.89.20"),
        "SG" to listOf("103.252.112.5", "118.189.15.22", "165.225.112.44"),
        "ID" to listOf("103.10.66.12", "180.252.88.19", "114.124.200.55")
    )

    private val regionalAreas = mapOf(
        "BD" to listOf("Dhaka" to "A", "Chittagong" to "B", "Rajshahi" to "C", "Sylhet" to "E", "Khulna" to "D"),
        "IND" to listOf("Mumbai" to "A", "Delhi" to "B", "Bangalore" to "C", "Kolkata" to "D")
    )

    private data class DeviceTemplate(
        val brand: String,
        val model: String,
        val gpuRenderer: String,
        val gpuVersion: String,
        val systemSoftware: String,
        val screenW: Int,
        val screenH: Int,
        val screenDpi: String,
        val memoryMb: Int,
        val proc: String
    )

    private val deviceTemplates = listOf(
        DeviceTemplate("Xiaomi", "Xiaomi POCO X3", "Adreno (TM) 618", "OpenGL ES 3.2 V@415.0", "Android OS 12 / API-31 (SP1A.210812.016.C2)", 1666, 750, "400", 5602, "ARM64 FP ASIMD AES | 2304 | 8"),
        DeviceTemplate("Redmi", "Redmi Note 12 Pro", "Adreno (TM) 618", "OpenGL ES 3.2", "Android OS 13 / API-33 (TP1A.220624.014)", 2400, 1080, "400", 6144, "ARM64 FP ASIMD AES | 2400 | 8"),
        DeviceTemplate("Samsung", "samsung SM-M135F", "Mali-G68", "OpenGL ES 3.2", "Android OS 13 / API-33 (TP1A.220624.014)", 2340, 1080, "395", 5500, "ARM64 FP ASIMD AES | 2200 | 8"),
        DeviceTemplate("Realme", "Realme RMX3630", "Adreno (TM) 610", "OpenGL ES 3.2", "Android OS 12 / API-31 (SP1A.210812.016)", 1672, 750, "338", 4096, "ARM64 FP ASIMD AES | 2002 | 8"),
        DeviceTemplate("OnePlus", "OnePlus CPH2411", "Adreno (TM) 730", "OpenGL ES 3.2", "Android OS 13 / API-33 (TP1A.220624.014)", 2400, 1080, "410", 6400, "ARM64 FP ASIMD AES | 2840 | 8"),
        DeviceTemplate("Samsung", "samsung SM-A155F", "Mali-G57 MC2", "OpenGL ES 3.2 v1.r38p1", "Android OS 14 / API-34 (UP1A.231005.007)", 2340, 1080, "295", 5586, "ARM64 FP ASIMD AES | 2200 | 8")
    )

    private val userAgents = listOf(
        "GarenaMSDK/4.0.44(Redmi Note 12 Pro;Android 13;bn;BD;app 1.132.21 2019121229;)",
        "GarenaMSDK/4.0.44(Samsung SM-M135F;Android 13;bn;BD;app 1.132.21 2019121229;)",
        "GarenaMSDK/4.0.44(Realme RMX3630;Android 12;bn;BD;app 1.132.21 2019121229;)",
        "GarenaMSDK/4.0.44(OnePlus CPH2411;Android 13;en;BD;app 1.132.21 2019121229;)"
    )

    fun fetchVersionConfig(region: String): VersionConfig {
        val reg = region.uppercase().ifBlank { "BD" }
        val now = System.currentTimeMillis()
        versionCache[reg]?.let { (cfg, exp) ->
            if (now < exp) return cfg
        }
        val appVer = if (reg == "IND") "1.134.14" else GarenaProto.DEFAULT_GAME_VERSION
        val lang = regionLang(reg)
        val url = "https://version.ggwhitehawk.com/live/ver.php?version=$appVer" +
            "&lang=$lang&device=android&channel=android&appstore=googleplay" +
            "&region=$reg&whitelist_version=1.3.0&whitelist_sp_version=1.0.0"

        var result = VersionConfig(
            releaseVersion = GarenaProto.RELEASE_VERSION,
            remoteVersion = appVer,
            serverUrl = "https://loginbp.ppmainecoonghj.com/",
            gopUrl = "https://ffmconnect.ppmainecoonghj.com",
            appVersion = appVer
        )
        try {
            val req = Request.Builder().url(url).get().build()
            httpClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    val body = resp.body?.string()
                    if (!body.isNullOrBlank()) {
                        val json = JSONObject(body)
                        val su = json.optString("server_url", "").ifBlank { result.serverUrl }
                        val rv = json.optString("remote_version", "").ifBlank { result.remoteVersion }
                        val lr = json.optString("latest_release_version", "").ifBlank { result.releaseVersion }
                        val gops = json.optString("gop_url", "")
                            .split(";")
                            .map { it.trim() }
                            .filter { it.isNotEmpty() }
                        val gop1 = gops.firstOrNull() ?: result.gopUrl
                        val sign = json.optString("vercfg_sign", "")
                        if (sign.isNotBlank()) {
                            verCfgSignCache[reg] = sign
                        }
                        result = VersionConfig(lr, rv, su, gop1, appVer)
                    }
                }
            }
        } catch (_: Exception) {
        }
        versionCache[reg] = result to (now + 7_200_000L)
        return result
    }

    private fun getOrCreateDeviceProfile(uidKey: String, region: String): JSONObject {
        val allDevices = CryptoVault.loadDevices(context)
        val existing = allDevices.optJSONObject(uidKey)
        if (existing != null && existing.optString("unique_device_id", "").isNotBlank()) {
            return existing
        }
        val tpl = deviceTemplates[rng.nextInt(deviceTemplates.size)]
        val ipPool = regionalIps[region.uppercase()] ?: regionalIps["BD"]!!
        val obj = JSONObject().apply {
            put("unique_device_id", "Google|${UUID.randomUUID()}")
            put("client_ip", ipPool[rng.nextInt(ipPool.size)])
            put("brand", tpl.brand)
            put("model", tpl.model)
            put("gpu_renderer", tpl.gpuRenderer)
            put("gpu_version", tpl.gpuVersion)
            put("system_software", tpl.systemSoftware)
            put("screen_width", tpl.screenW)
            put("screen_height", tpl.screenH)
            put("screen_dpi", tpl.screenDpi)
            put("memory", tpl.memoryMb)
            put("processor_details", tpl.proc)
        }
        allDevices.put(uidKey, obj)
        CryptoVault.saveDevices(context, allDevices)
        return obj
    }

    private fun buildLoginPayloads(
        accessToken: String,
        openId: String,
        platform: String,
        gameVersion: String,
        langCode: String,
        region: String,
        devProfile: JSONObject
    ): Pair<ByteArray, ByteArray> {
        val regUpper = region.uppercase().ifBlank { "BD" }
        val platInt = platform.toIntOrNull() ?: 4
        val utcFmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        val nowStr = utcFmt.format(Date())
        val areas = regionalAreas[regUpper] ?: regionalAreas["BD"]!!
        val (city, state) = areas[rng.nextInt(areas.size)]
        val isInd = regUpper == "IND"
        val isArm64 = devProfile.optString("processor_details", "ARM64").contains("ARM64", ignoreCase = true)

        val f = linkedMapOf<Int, Any>(
            3 to nowStr,
            4 to "free fire",
            5 to if (platform == "1" || platform == "4") 1 else platInt,
            7 to gameVersion,
            8 to devProfile.optString("system_software", "Android OS 13 / API-33 (TP1A.220624.014)"),
            9 to "Handheld",
            11 to "WIFI",
            12 to devProfile.optInt("screen_width", 2340),
            13 to devProfile.optInt("screen_height", 1080),
            14 to devProfile.optString("screen_dpi", "400"),
            15 to devProfile.optString("processor_details", "ARM64 FP ASIMD AES | 2304 | 8"),
            16 to devProfile.optInt("memory", 5602),
            17 to devProfile.optString("gpu_renderer", "Adreno (TM) 618"),
            18 to devProfile.optString("gpu_version", "OpenGL ES 3.2"),
            19 to devProfile.optString("unique_device_id", "Google|${UUID.randomUUID()}"),
            20 to devProfile.optString("client_ip", "103.145.210.140"),
            21 to langCode,
            22 to openId,
            23 to platform,
            24 to "Handheld",
            25 to devProfile.optString("model", "Xiaomi POCO X3"),
            26 to regUpper,
            29 to accessToken,
            30 to 1,
            42 to "WIFI",
            57 to "7428b253defc164018c604a1ebbfebdf",
            60 to if (isInd) 108009 else 107339,
            61 to if (isInd) 3859 else 98183,
            62 to if (isInd) 5023 else 2477,
            63 to 673,
            64 to if (isInd) 3987 else 98311,
            65 to if (isInd) 108009 else 107339,
            66 to if (isInd) 3987 else 98311,
            67 to if (isInd) 108009 else 107339,
            73 to if (isArm64) 3 else 2,
            74 to if (isInd) "/data/app/com.garena.game.ffi/lib/arm64" else "/data/app/com.dts.freefireth/lib/arm64",
            76 to if (isInd) 3 else 1,
            77 to "b8e0cd5e295eee42f5860d3c86e483dd|/data/app/com.dts.freefireth/base.apk",
            78 to 3,
            79 to if (isArm64) 2 else 1,
            81 to if (isArm64) "64" else "32",
            83 to if (isInd) "2019121269" else GarenaProto.DEFAULT_VERSION_CODE,
            85 to 3,
            86 to "OpenGLES2",
            87 to 4095,
            88 to platInt,
            90 to city,
            91 to state,
            92 to Random.nextInt(5000, 9500),
            93 to "android",
            94 to "KqsHTwUcsotzm7T5wpHoa7zprR/0nb96MPMDflVhet3xaqMVtM9nR8cyff0bn0DL/AqN+M57YFwW+60+kUocBgoAwICMqslgRX9NHghmHqoVcF9O",
            95 to 111207,
            96 to "{\"cur_rate\":[50,30,60,90,120],\"support_etc2\":false}",
            97 to 1,
            98 to 1,
            99 to platform,
            100 to platform,
            102 to GarenaProto.FIELD_102_BYTES,
            104 to if (isInd) 11921 else 25589,
            105 to 1,
            106 to if (isInd) {
                "https://dl-tata.freefireind.in/live/ABHotUpdates/|https://core-tata.freefireind.in/live/ABHotUpdates/|dff941d41e6e3a9e76f05ed71fdc8d87"
            } else {
                "https://dl-bs.ggpolarbear.com/live/ABHotUpdates/|https://core-bs.ggpolarbear.com/live/ABHotUpdates/|a4332cb1c1a84e51dd77441e4856ed5a"
            },
            107 to (verCfgSignCache[regUpper] ?: GarenaProto.DEFAULT_VERCFG_SIGN)
        )
        val majorLoginBytes = GarenaProto.aesEncrypt(GarenaProto.createProto(f, sortKeys = true))

        f[99] = "0"
        f[103] = 1
        val getLoginDataBytes = GarenaProto.aesEncrypt(GarenaProto.createProto(f, sortKeys = true))
        return majorLoginBytes to getLoginDataBytes
    }

    fun getAccessToken(uid: String, password: String): GrantOutcome {
        val url = "https://100067.connect.garena.com/oauth/guest/token/grant"
        val banCodes = setOf(1013, 1014, 1015, 10013, 10014, 10015, 4026531857L)
        val banWords = listOf("ban", "suspend", "frozen", "freeze", "terminated", "blocked", "disabled")
        for (attempt in 0 until 4) {
            try {
                val form = FormBody.Builder()
                    .add("uid", uid)
                    .add("password", password)
                    .add("response_type", "token")
                    .add("client_type", "2")
                    .add("client_secret", GarenaProto.HEX_KEY)
                    .add("client_id", GarenaProto.APP_ID.toString())
                    .build()
                val req = Request.Builder()
                    .url(url)
                    .header("User-Agent", "Dalvik/2.1.0 (Linux; U; Android 12; SM-G998B Build/SP1A.210812.016)")
                    .header("Accept-Encoding", "gzip, deflate")
                    .post(form)
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (resp.code == 403) return GrantOutcome.Banned
                    if (resp.code == 429) {
                        Thread.sleep(1800L + attempt * 1000L)
                        return@use
                    }
                    if (resp.isSuccessful) {
                        val body = resp.body?.string() ?: ""
                        val json = JSONObject(body)
                        val oid = json.optString("open_id", "")
                        val at = json.optString("access_token", "")
                        val pf = json.opt("platform")?.toString() ?: "4"
                        if (oid.isNotBlank() && at.isNotBlank()) {
                            return GrantOutcome.Ok(oid, at, pf)
                        }
                        val ec = json.optLong("error_code", json.optLong("code", json.optLong("errno", 0L)))
                        val em = (json.optString("error_message", json.optString("msg", ""))).lowercase()
                        if (ec in banCodes || banWords.any { em.contains(it) }) {
                            return GrantOutcome.Banned
                        }
                    }
                }
            } catch (_: Exception) {
            }
            try {
                Thread.sleep(400L)
            } catch (_: InterruptedException) {
                return GrantOutcome.Failed
            }
        }
        return GrantOutcome.Failed
    }

    private fun registerGuestUid(password: String): String? {
        val url = "https://100067.connect.garena.com/api/v2/oauth/guest:register"
        val jsonPayload = """{"app_id":100067,"client_type":2,"password":"$password","source":2}"""
        val sig = GarenaProto.hmacSha256Hex(jsonPayload)
        repeat(3) {
            try {
                val req = Request.Builder()
                    .url(url)
                    .header("Accept", "application/json")
                    .header("User-Agent", userAgents[rng.nextInt(userAgents.size)])
                    .header("X-GA-SV", GarenaProto.GA_SV)
                    .header("ReleaseVersion", GarenaProto.RELEASE_VERSION)
                    .header("Authorization", "Signature $sig")
                    .post(jsonPayload.toRequestBody("application/json; charset=utf-8".toMediaType()))
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val j = JSONObject(resp.body?.string() ?: "{}")
                        val uid = j.optJSONObject("data")?.opt("uid")?.toString()
                            ?: j.opt("uid")?.toString()
                        if (!uid.isNullOrBlank() && uid != "null") return uid
                    }
                }
            } catch (_: Exception) {
                Thread.sleep(150L)
            }
        }
        return null
    }

    private fun grantTokenV2(uid: Long, password: String): GrantOutcome.Ok? {
        val url = "https://100067.connect.garena.com/api/v2/oauth/guest/token:grant"
        val jsonPayload = JSONObject().apply {
            put("uid", uid)
            put("password", password)
            put("client_id", GarenaProto.APP_ID)
            put("client_secret", GarenaProto.HEX_KEY)
            put("client_type", 2)
            put("response_type", "token")
        }.toString()
        repeat(3) {
            try {
                val req = Request.Builder()
                    .url(url)
                    .header("Accept", "application/json")
                    .header("User-Agent", userAgents[rng.nextInt(userAgents.size)])
                    .header("X-GA-SV", GarenaProto.GA_SV)
                    .header("ReleaseVersion", GarenaProto.RELEASE_VERSION)
                    .post(jsonPayload.toRequestBody("application/json; charset=utf-8".toMediaType()))
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val j = JSONObject(resp.body?.string() ?: "{}")
                        val data = j.optJSONObject("data") ?: JSONObject()
                        val oid = data.optString("open_id", "")
                        val at = data.optString("access_token", "")
                        val pf = data.opt("platform")?.toString() ?: "4"
                        if (oid.isNotBlank() && at.isNotBlank()) {
                            return GrantOutcome.Ok(oid, at, pf)
                        }
                    }
                }
            } catch (_: Exception) {
                Thread.sleep(150L)
            }
        }
        return null
    }

    private fun majorRegister(
        releaseVersion: String,
        accessToken: String,
        openId: String,
        name: String,
        gameVersion: String,
        loginUrl: String,
        lang: String
    ): Boolean {
        val url = "${loginUrl.trimEnd('/')}/MajorRegister"
        val fields = linkedMapOf<Int, Any>(
            1 to name,
            2 to accessToken,
            3 to openId,
            5 to 102000007,
            6 to 4,
            7 to 1,
            13 to 1,
            14 to GarenaProto.encodeOpenIdKeystream(openId),
            15 to lang,
            16 to 2,
            20 to gameVersion,
            21 to 1,
            22 to GarenaProto.FIELD_22_BLOB
        )
        val payload = GarenaProto.aesEncrypt(GarenaProto.createProto(fields, sortKeys = true))
        repeat(2) {
            try {
                val req = Request.Builder()
                    .url(url)
                    .header("Accept", "*/*")
                    .header("Authorization", "Bearer ")
                    .header("ReleaseVersion", releaseVersion)
                    .header("User-Agent", "UnityPlayer/${GarenaProto.UNITY_VERSION} (UnityWebRequest/1.0, libcurl/8.5.0-DEV)")
                    .header("X-GA", "v1 1")
                    .header("X-GA-SV", (System.currentTimeMillis() / 1000L).toString())
                    .header("X-Unity-Version", GarenaProto.UNITY_VERSION)
                    .post(payload.toRequestBody("application/x-www-form-urlencoded".toMediaType()))
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) return true
                }
            } catch (_: Exception) {
                Thread.sleep(150L)
            }
        }
        return false
    }

    private data class MajorLoginParsed(
        val accountId: Long,
        val jwtToken: String,
        val serverUrl: String,
        val region: String,
        val serverTime: Long,
        val aesKey: ByteArray,
        val iv: ByteArray,
        val banned: Boolean = false
    )

    private fun sendMajorLogin(payload: ByteArray, loginUrl: String, releaseVersion: String): MajorLoginParsed? {
        val url = "${loginUrl.trimEnd('/')}/MajorLogin"
        val offsets = listOf(0, 64, 48, 32, 80, 16, 128, 8, 96, 60, 56, 40, 24, 20, 12, 4)
        repeat(3) {
            try {
                val req = Request.Builder()
                    .url(url)
                    .header("Accept", "*/*")
                    .header("Authorization", "Bearer ")
                    .header("ReleaseVersion", releaseVersion)
                    .header("User-Agent", "UnityPlayer/${GarenaProto.UNITY_VERSION} (UnityWebRequest/1.0, libcurl/8.5.0-DEV)")
                    .header("X-GA", "v1 1")
                    .header("X-GA-SV", (System.currentTimeMillis() / 1000L).toString())
                    .header("X-Unity-Version", GarenaProto.UNITY_VERSION)
                    .post(payload.toRequestBody("application/x-www-form-urlencoded".toMediaType()))
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    val raw = resp.body?.bytes() ?: ByteArray(0)
                    val latin = raw.toString(Charsets.ISO_8859_1).lowercase()
                    if (latin.contains("protection bypass") || latin.contains("account banned") || latin.contains("suspended")) {
                        return MajorLoginParsed(0L, "", "", "", 0L, GarenaProto.AES_KEY, GarenaProto.AES_IV, banned = true)
                    }
                    if (!resp.isSuccessful || raw.size < 40) return@use

                    var best: Map<Int, List<GarenaProto.DecodedField>>? = null
                    var bestScore = -1
                    for (off in offsets) {
                        if (off >= raw.size) continue
                        val cand = GarenaProto.decodeProtobufRaw(raw.copyOfRange(off, raw.size))
                        if (cand.isEmpty()) continue
                        val hasJwt = cand.containsKey(8)
                        val hasUrl = cand.containsKey(10)
                        val score = cand.size + (if (hasJwt) 100 else 0) + (if (hasUrl) 50 else 0)
                        if (score > bestScore) {
                            bestScore = score
                            best = cand
                        }
                        if (hasJwt && hasUrl) break
                    }
                    if (best != null && best.containsKey(8)) {
                        val jwt = best[8]?.firstOrNull()?.asString().orEmpty()
                        if (jwt.isNotBlank()) {
                            val accId = best[1]?.firstOrNull()?.varint ?: 0L
                            val srvUrl = best[10]?.firstOrNull()?.asString().orEmpty()
                            val reg = best[2]?.firstOrNull()?.asString().orEmpty()
                            val st = best[21]?.firstOrNull()?.varint ?: (System.currentTimeMillis() / 1000L)
                            val akRaw = best[22]?.firstOrNull()?.bytes
                            val ivRaw = best[23]?.firstOrNull()?.bytes
                            val ak = if (akRaw != null && akRaw.size == 16) akRaw else GarenaProto.AES_KEY
                            val iv = if (ivRaw != null && ivRaw.size == 16) ivRaw else GarenaProto.AES_IV
                            return MajorLoginParsed(accId, jwt, srvUrl, reg, st, ak, iv)
                        }
                    }
                }
            } catch (_: Exception) {
                Thread.sleep(100L)
            }
        }
        return null
    }

    private fun chooseRegion(region: String, jwtToken: String, loginUrl: String, releaseVersion: String): Boolean {
        val url = "${loginUrl.trimEnd('/')}/ChooseRegion"
        val payload = GarenaProto.aesEncrypt(GarenaProto.createProto(mapOf(1 to region.uppercase())))
        return try {
            val req = Request.Builder()
                .url(url)
                .header("Authorization", "Bearer $jwtToken")
                .header("ReleaseVersion", releaseVersion)
                .header("User-Agent", "UnityPlayer/${GarenaProto.UNITY_VERSION} (UnityWebRequest/1.0, libcurl/8.5.0-DEV)")
                .header("X-GA", "v1 1")
                .header("X-GA-SV", (System.currentTimeMillis() / 1000L).toString())
                .header("X-Unity-Version", GarenaProto.UNITY_VERSION)
                .post(payload.toRequestBody("application/x-www-form-urlencoded".toMediaType()))
                .build()
            httpClient.newCall(req).execute().use { it.isSuccessful }
        } catch (_: Exception) {
            false
        }
    }

    private fun sendPostProto(url: String, jwtToken: String, releaseVersion: String, protoMap: Map<Int, Any>): Boolean {
        val payload = GarenaProto.aesEncrypt(GarenaProto.createProto(protoMap))
        return try {
            val req = Request.Builder()
                .url(url)
                .header("Authorization", "Bearer $jwtToken")
                .header("ReleaseVersion", releaseVersion)
                .header("User-Agent", "UnityPlayer/${GarenaProto.UNITY_VERSION} (UnityWebRequest/1.0, libcurl/8.5.0-DEV)")
                .header("X-GA", "v1 1")
                .header("X-GA-SV", (System.currentTimeMillis() / 1000L).toString())
                .header("X-Unity-Version", GarenaProto.UNITY_VERSION)
                .post(payload.toRequestBody("application/x-www-form-urlencoded".toMediaType()))
                .build()
            httpClient.newCall(req).execute().use { it.isSuccessful }
        } catch (_: Exception) {
            false
        }
    }

    data class LoginDataParsed(
        val nickname: String,
        val level: Int,
        val exp: Int,
        val likes: Int,
        val functionalAddrs: String,
        val informationalAddrs: String
    )

    fun getLoginData(
        payload: ByteArray,
        jwtToken: String,
        serverUrl: String,
        releaseVersion: String
    ): LoginDataParsed? {
        val url = "${serverUrl.trimEnd('/')}/GetLoginData"
        val offsets = listOf(0, 64, 48, 32, 80, 16, 128, 8, 96, 4)
        return try {
            val req = Request.Builder()
                .url(url)
                .header("Accept", "*/*")
                .header("Authorization", "Bearer $jwtToken")
                .header("ReleaseVersion", releaseVersion)
                .header("User-Agent", "UnityPlayer/${GarenaProto.UNITY_VERSION} (UnityWebRequest/1.0, libcurl/8.5.0-DEV)")
                .header("X-GA", "v1 1")
                .header("X-GA-SV", (System.currentTimeMillis() / 1000L).toString())
                .header("X-Unity-Version", GarenaProto.UNITY_VERSION)
                .header("X-EP-Counter", "1")
                .post(payload.toRequestBody("application/x-www-form-urlencoded".toMediaType()))
                .build()
            httpClient.newCall(req).execute().use { resp ->
                val raw = resp.body?.bytes() ?: return null
                if (!resp.isSuccessful || raw.size < 40) return null
                for (off in offsets) {
                    if (off >= raw.size) continue
                    val cand = GarenaProto.decodeProtobufRaw(raw.copyOfRange(off, raw.size))
                    val hasStats = cand.containsKey(6) || cand.containsKey(7) || cand.containsKey(14)
                    if (cand.size >= 3 && hasStats) {
                        val nick = cand[4]?.firstOrNull()?.asPrintableString().orEmpty()
                        val lvl = (cand[6]?.firstOrNull()?.varint ?: 2L).toInt().coerceAtLeast(1)
                        val exp = (cand[7]?.firstOrNull()?.varint ?: 0L).toInt().coerceAtLeast(0)
                        val likes = (cand[8]?.firstOrNull()?.varint ?: 0L).toInt().coerceAtLeast(0)
                        val funcAddr = cand[14]?.firstOrNull()?.asPrintableString()?.ifBlank { null }
                            ?: "202.81.106.94:39699"
                        val infoAddr = cand[32]?.firstOrNull()?.asPrintableString()?.ifBlank { null }
                            ?: "202.81.106.13:39801"
                        return LoginDataParsed(nick, lvl, exp, likes, funcAddr, infoAddr)
                    }
                }
                null
            }
        } catch (_: Exception) {
            null
        }
    }

    fun registerAndActivateNewAccount(region: String, clanId: String?): BotAccountRecord? {
        val reg = region.uppercase().ifBlank { "BD" }
        val lang = regionLang(reg)
        val vc = fetchVersionConfig(reg)

        repeat(3) {
            val password = MessageDigest.getInstance("SHA-256")
                .digest("${UUID.randomUUID()}-${System.nanoTime()}".toByteArray())
                .joinToString("") { "%02X".format(it) }
            val uidStr = registerGuestUid(password) ?: return@repeat
            val uidNum = uidStr.toLongOrNull() ?: return@repeat
            val tok = grantTokenV2(uidNum, password) ?: return@repeat

            val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789"
            val nickCandidates = listOf(
                "SR_" + buildString(5) { repeat(5) { append(alphabet[rng.nextInt(alphabet.length)]) } },
                "SR" + buildString(5) { repeat(5) { append(alphabet[rng.nextInt(alphabet.length)]) } },
                "sr_" + buildString(4) { repeat(4) { append(alphabet.lowercase()[rng.nextInt(alphabet.length)]) } }
            )
            var chosenNick = nickCandidates.first()
            var regOk = false
            for (cand in nickCandidates) {
                if (majorRegister(vc.releaseVersion, tok.accessToken, tok.openId, cand, vc.remoteVersion, vc.serverUrl, lang)) {
                    chosenNick = cand
                    regOk = true
                    break
                }
            }
            if (!regOk) return@repeat

            val devProfile = getOrCreateDeviceProfile(uidStr, reg)
            val (mlPayload, ldPayload) = buildLoginPayloads(
                tok.accessToken, tok.openId, tok.platform, vc.remoteVersion, lang, reg, devProfile
            )
            var ml = sendMajorLogin(mlPayload, vc.serverUrl, vc.releaseVersion) ?: return@repeat
            if (ml.banned) return@repeat

            if (ml.serverUrl.isBlank()) {
                chooseRegion(reg, ml.jwtToken, vc.serverUrl, vc.releaseVersion)
                Thread.sleep(100L)
                val (ml2, _) = buildLoginPayloads(
                    tok.accessToken, tok.openId, tok.platform, vc.remoteVersion, lang, reg, devProfile
                )
                ml = sendMajorLogin(ml2, vc.serverUrl, vc.releaseVersion) ?: return@repeat
            }
            val srvUrl = ml.serverUrl.ifBlank { "https://clientbp.ppmainecoonghj.com" }
            val ld = getLoginData(ldPayload, ml.jwtToken, srvUrl, vc.releaseVersion)

            // Initialize newbie defaults & bio
            sendPostProto("${vc.serverUrl.trimEnd('/')}/ChooseNewbieChoice", ml.jwtToken, vc.releaseVersion, mapOf(1 to 1, 2 to 1, 3 to 1))
            sendPostProto("${srvUrl.trimEnd('/')}/GiveAccountNewbieRoles", ml.jwtToken, vc.releaseVersion, mapOf(1 to 1))
            sendPostProto(
                "${srvUrl.trimEnd('/')}/UpdateSocialBasicInfo",
                ml.jwtToken,
                vc.releaseVersion,
                mapOf(2 to 17, 8 to GarenaProto.DEFAULT_BIO, 9 to 1)
            )
            if (!clanId.isNullOrBlank() && clanId.all { it.isDigit() }) {
                joinClan(ml.jwtToken, reg, clanId)
            }

            return BotAccountRecord(
                uid = uidStr,
                password = password,
                accountId = if (ml.accountId > 0L) ml.accountId.toString() else uidStr,
                name = ld?.nickname?.ifBlank { chosenNick } ?: chosenNick,
                region = ml.region.ifBlank { reg },
                level = ld?.level ?: 2,
                exp = ld?.exp ?: 48,
                deviceId = devProfile.optString("unique_device_id", ""),
                clientIp = devProfile.optString("client_ip", ""),
                clanId = clanId.orEmpty(),
                jwtToken = ml.jwtToken,
                accessToken = tok.accessToken,
                serverUrl = srvUrl,
                functionalAddrs = ld?.functionalAddrs ?: "202.81.106.94:39699",
                informationalAddrs = ld?.informationalAddrs ?: "202.81.106.13:39801",
                serverTime = ml.serverTime,
                aesAkHex = GarenaProto.bytesToHex(ml.aesKey),
                ivIHex = GarenaProto.bytesToHex(ml.iv)
            )
        }
        return null
    }

    fun loginAccount(record: BotAccountRecord, regionOverride: String? = null): LoginOutcome {
        val reg = (regionOverride ?: record.region).uppercase().ifBlank { "BD" }
        val lang = regionLang(reg)
        val vc = fetchVersionConfig(reg)

        val grant = getAccessToken(record.uid, record.password)
        if (grant is GrantOutcome.Banned) return LoginOutcome.Banned
        if (grant !is GrantOutcome.Ok) return LoginOutcome.Failed

        val devProfile = getOrCreateDeviceProfile(record.uid, reg)
        val (mlPayload, ldPayload) = buildLoginPayloads(
            grant.accessToken, grant.openId, grant.platform, vc.remoteVersion, lang, reg, devProfile
        )
        var ml = sendMajorLogin(mlPayload, vc.serverUrl, vc.releaseVersion) ?: return LoginOutcome.Failed
        if (ml.banned) return LoginOutcome.Banned
        if (ml.serverUrl.isBlank()) {
            chooseRegion(reg, ml.jwtToken, vc.serverUrl, vc.releaseVersion)
            Thread.sleep(100L)
            val (ml2, _) = buildLoginPayloads(
                grant.accessToken, grant.openId, grant.platform, vc.remoteVersion, lang, reg, devProfile
            )
            ml = sendMajorLogin(ml2, vc.serverUrl, vc.releaseVersion) ?: return LoginOutcome.Failed
        }

        val srvUrl = ml.serverUrl.ifBlank { "https://clientbp.ppmainecoonghj.com" }
        val ld = getLoginData(ldPayload, ml.jwtToken, srvUrl, vc.releaseVersion)
        val accId = if (ml.accountId > 0L) ml.accountId else (record.accountId.toLongOrNull() ?: record.uid.toLongOrNull() ?: 0L)
        val finalSession = BotSession(
            authUid = record.uid,
            password = record.password,
            accountId = accId,
            nickname = ld?.nickname?.ifBlank { record.name } ?: record.name,
            region = ml.region.ifBlank { reg },
            level = ld?.level ?: record.level,
            exp = ld?.exp ?: record.exp,
            likes = ld?.likes ?: 0,
            openId = grant.openId,
            accessToken = grant.accessToken,
            platform = grant.platform,
            jwtToken = ml.jwtToken,
            serverTime = ml.serverTime,
            aesKey = ml.aesKey,
            iv = ml.iv,
            functionalAddrs = ld?.functionalAddrs ?: record.functionalAddrs.ifBlank { "202.81.106.94:39699" },
            informationalAddrs = ld?.informationalAddrs ?: record.informationalAddrs.ifBlank { "202.81.106.13:39801" },
            releaseVersion = vc.releaseVersion,
            clientVersion = vc.remoteVersion,
            serverUrl = srvUrl,
            loginHost = vc.serverUrl,
            loginPayloadData = ldPayload
        )
        return LoginOutcome.Ok(finalSession)
    }

    fun joinClan(jwtToken: String, region: String, clanId: String): Pair<Boolean, String> {
        val cid = clanId.trim().toLongOrNull() ?: return false to "Invalid guild ID"
        val baseUrl = when (region.uppercase()) {
            "IND" -> "https://client.ind.freefiremobile.com"
            "BR", "US", "NA" -> "https://client.us.freefiremobile.com"
            else -> "https://clientbp.ppmainecoonghj.com"
        }
        val raw = GarenaProto.createProto(mapOf(1 to cid))
        val payload = GarenaProto.aesEncrypt(raw)
        return try {
            val req = Request.Builder()
                .url("$baseUrl/RequestJoinClan")
                .header("Authorization", "Bearer $jwtToken")
                .header("X-Unity-Version", GarenaProto.UNITY_VERSION)
                .header("X-GA", "v1 1")
                .header("ReleaseVersion", GarenaProto.RELEASE_VERSION)
                .header("User-Agent", "UnityPlayer/${GarenaProto.UNITY_VERSION} (UnityWebRequest/1.0, libcurl/8.5.0-DEV)")
                .post(payload.toRequestBody("application/octet-stream".toMediaType()))
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    true to ""
                } else {
                    false to (resp.body?.string()?.take(120) ?: "HTTP ${resp.code}")
                }
            }
        } catch (e: Exception) {
            false to (e.localizedMessage ?: "Clan request error")
        }
    }

    fun confirmFriendRequest(session: BotSession, targetUid: Long): Boolean {
        val url = "${session.serverUrl.trimEnd('/')}/ConfirmFriendRequest"
        val payload = GarenaProto.aesEncrypt(GarenaProto.createProto(mapOf(1 to targetUid, 2 to session.accountId)))
        return try {
            val req = Request.Builder()
                .url(url)
                .header("Authorization", "Bearer ${session.jwtToken}")
                .header("X-GA", "v1 1")
                .header("ReleaseVersion", session.releaseVersion)
                .header("User-Agent", "UnityPlayer/${GarenaProto.UNITY_VERSION} (UnityWebRequest/1.0, libcurl/8.5.0-DEV)")
                .header("X-Unity-Version", GarenaProto.UNITY_VERSION)
                .post(payload.toRequestBody("application/x-www-form-urlencoded".toMediaType()))
                .build()
            httpClient.newCall(req).execute().use { it.isSuccessful }
        } catch (_: Exception) {
            false
        }
    }

    fun sendHttpPing(session: BotSession): Boolean {
        val base = session.loginHost.ifBlank { "https://loginbp.ppmainecoonghj.com" }.trimEnd('/')
        val pingUrl = if (base.endsWith("/Ping")) base else "$base/Ping"
        val payload = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN)
            .putLong(session.accountId)
            .putLong(System.currentTimeMillis())
            .array()
        return try {
            val req = Request.Builder()
                .url(pingUrl)
                .header("Authorization", "Bearer ${session.jwtToken}")
                .header("ReleaseVersion", session.releaseVersion)
                .header("User-Agent", "UnityPlayer/${GarenaProto.UNITY_VERSION} (UnityWebRequest/1.0, libcurl/8.5.0-DEV)")
                .header("X-GA", "v1 1")
                .header("X-Unity-Version", GarenaProto.UNITY_VERSION)
                .post(payload.toRequestBody("application/x-www-form-urlencoded".toMediaType()))
                .build()
            httpClient.newCall(req).execute().use { it.isSuccessful }
        } catch (_: Exception) {
            false
        }
    }
}
