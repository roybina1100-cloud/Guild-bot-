package com.example.engine

import android.content.Context
import com.example.security.CryptoVault
import okhttp3.Credentials
import okhttp3.Dns
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.net.Authenticator
import java.net.Inet4Address
import java.net.InetAddress
import java.net.PasswordAuthentication
import java.net.URI
import java.net.UnknownHostException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager
import kotlin.random.Random

data class CloudEngineConfig(
    val releaseVersion: String = GarenaProto.RELEASE_VERSION,
    val gameVersion: String = GarenaProto.DEFAULT_GAME_VERSION,
    val loginUrl: String = "https://loginbp.ppmainecoonghj.com/",
    val gopUrl: String = "https://100067.connect.garena.com",
    val defaultBio: String = GarenaProto.DEFAULT_BIO,
    val nickPrefix: String = GarenaProto.DEFAULT_NICK_PREFIX
)

class GarenaHttpClient(
    private val context: Context,
    val proxyManager: ProxyRotationManager = ProxyRotationManager()
) {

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

    private enum class MajorRegisterStatus {
        OK,
        DIRTY_NAME,
        FAILED
    }

    companion object {
        private const val DEFAULT_LOGIN_BASE = "https://loginbp.ppmainecoonghj.com"
        private const val DEFAULT_GOP_BASE = "https://100067.connect.garena.com"
        private const val DATADOME_COOKIE =
            "datadome=y23Z3X17pgkMHEt5zY8dqxC6BIf7WJMgC0RXNbqifHT7t9zajKe_hegFb1Ie9_7Jix" +
                "Xpz7FRGVodOn~mWPk_NrqIIhUOXDYqKOahzoRQcyEy77GWEMcdA9_MqPJeM5qv"
        private const val CLAN_JOIN_API_URL = "https://ariyan-join-a9x.vercel.app/join"

        private val JWT_REGEX = Regex("eyJ[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+")
        private val socksAuthInstalled = AtomicBoolean(false)
        private val activeSocksProxy = ThreadLocal<ProxySpec?>()
    }

    @Volatile
    var lastRegistrationError: String = ""
        private set

    private sealed class GuestUidResult {
        data class Ok(val uid: String) : GuestUidResult()
        data class RateLimited(val reason: String) : GuestUidResult()
        data class Error(val reason: String) : GuestUidResult()
    }

    @Volatile
    var diagListener: ((String, Boolean) -> Unit)? = null

    @Volatile
    var retryBackoffMs: Long = 300L

    @Volatile
    private var cloudConfig: CloudEngineConfig = CloudEngineConfig()

    private val dnsCache = ConcurrentHashMap<String, Pair<List<InetAddress>, Long>>()
    private val versionCache = ConcurrentHashMap<String, Pair<VersionConfig, Long>>()
    private val verCfgSignCache = ConcurrentHashMap<String, String>()
    private val proxyClientCache = ConcurrentHashMap<String, OkHttpClient>()
    private val rng = SecureRandom()

    private val trustAllManager = object : X509TrustManager {
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }

    private val trustAllSslContext: SSLContext by lazy {
        SSLContext.getInstance("TLS").apply {
            init(null, arrayOf<TrustManager>(trustAllManager), SecureRandom())
        }
    }

    private val trustAllHostnameVerifier = HostnameVerifier { _, _ -> true }

    private val dohLookupClient = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        .build()

    private val systemFirstDns = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            val parts = hostname.split(".")
            if (parts.size == 4 && parts.all { p -> p.toIntOrNull() in 0..255 }) {
                return listOf(InetAddress.getByName(hostname))
            }
            val now = System.currentTimeMillis()
            dnsCache[hostname]?.let { (cachedIps, exp) ->
                if (now < exp && cachedIps.isNotEmpty()) {
                    return cachedIps
                }
            }
            val sysIps = runCatching {
                Dns.SYSTEM.lookup(hostname).filter { addr ->
                    !addr.isLoopbackAddress && !addr.isAnyLocalAddress
                }
            }.getOrDefault(emptyList())
            if (sysIps.isNotEmpty()) {
                dnsCache[hostname] = sysIps to (now + 300_000L)
                return sysIps
            }
            val cfIps = resolveViaDoh("https://cloudflare-dns.com/dns-query?name=$hostname&type=A")
            if (cfIps.isNotEmpty()) {
                dnsCache[hostname] = cfIps to (now + 300_000L)
                return cfIps
            }
            val googleIps = resolveViaDoh("https://dns.google/resolve?name=$hostname&type=A")
            if (googleIps.isNotEmpty()) {
                dnsCache[hostname] = googleIps to (now + 300_000L)
                return googleIps
            }
            throw UnknownHostException("Unable to resolve $hostname via system or DoH")
        }
    }

    val httpClient: OkHttpClient by lazy { clientForProxy(null) }

    private fun ensureSocksAuthenticator() {
        if (socksAuthInstalled.compareAndSet(false, true)) {
            Authenticator.setDefault(object : Authenticator() {
                override fun getPasswordAuthentication(): PasswordAuthentication? {
                    val spec = activeSocksProxy.get()
                        ?: proxyManager.activePool().firstOrNull {
                            it.type == ProxyType.SOCKS &&
                                it.host.equals(requestingHost, ignoreCase = true) &&
                                it.port == requestingPort &&
                                !it.username.isNullOrBlank()
                        }
                        ?: return null
                    val u = spec.username ?: return null
                    return PasswordAuthentication(u, (spec.password ?: "").toCharArray())
                }
            })
        }
    }

    private fun clientForProxy(proxySpec: ProxySpec?): OkHttpClient {
        val key = proxySpec?.let {
            "${it.type}:${it.host}:${it.port}:${it.username.orEmpty()}:${it.password.orEmpty()}"
        } ?: "DIRECT"
        return proxyClientCache.getOrPut(key) {
            val builder = OkHttpClient.Builder()
                .dns(systemFirstDns)
                .sslSocketFactory(trustAllSslContext.socketFactory, trustAllManager)
                .hostnameVerifier(trustAllHostnameVerifier)
                .connectTimeout(12, TimeUnit.SECONDS)
                .readTimeout(18, TimeUnit.SECONDS)
                .writeTimeout(15, TimeUnit.SECONDS)
                .retryOnConnectionFailure(true)
            if (proxySpec != null) {
                builder.proxy(proxySpec.toJavaProxy())
                if (proxySpec.type == ProxyType.HTTP && !proxySpec.username.isNullOrBlank()) {
                    builder.proxyAuthenticator { _, response ->
                        if (response.request.header("Proxy-Authorization") != null) return@proxyAuthenticator null
                        val cred = Credentials.basic(proxySpec.username, proxySpec.password.orEmpty())
                        response.request.newBuilder().header("Proxy-Authorization", cred).build()
                    }
                } else if (proxySpec.type == ProxyType.SOCKS && !proxySpec.username.isNullOrBlank()) {
                    ensureSocksAuthenticator()
                }
            }
            builder.build()
        }
    }

    private inline fun <T> withRoute(route: ProxySpec?, block: (OkHttpClient) -> T): T {
        val prev = activeSocksProxy.get()
        if (route?.type == ProxyType.SOCKS && !route.username.isNullOrBlank()) {
            ensureSocksAuthenticator()
            activeSocksProxy.set(route)
        } else {
            activeSocksProxy.set(null)
        }
        return try {
            block(clientForProxy(route))
        } finally {
            activeSocksProxy.set(prev)
        }
    }

    fun updateCloudConfig(cfg: CloudEngineConfig) {
        val prev = cloudConfig
        cloudConfig = cfg
        if (prev.releaseVersion != cfg.releaseVersion ||
            prev.gameVersion != cfg.gameVersion ||
            prev.loginUrl != cfg.loginUrl ||
            prev.gopUrl != cfg.gopUrl
        ) {
            versionCache.clear()
        }
    }

    fun getCloudConfig(): CloudEngineConfig = cloudConfig

    fun clearCaches() {
        dnsCache.clear()
        versionCache.clear()
        verCfgSignCache.clear()
    }

    fun checkEndpointHealth(): String {
        val gopHost = hostFromUrl(normalizedGopBase(), "100067.connect.garena.com")
        val loginHost = hostFromUrl(cloudConfig.loginUrl, "loginbp.ppmainecoonghj.com")
        val gopIp = runCatching { systemFirstDns.lookup(gopHost).firstOrNull()?.hostAddress }.getOrNull() ?: "ERR"
        val loginIp = runCatching { systemFirstDns.lookup(loginHost).firstOrNull()?.hostAddress }.getOrNull() ?: "ERR"
        return "$gopHost->$gopIp | $loginHost->$loginIp"
    }

    private fun emitDiag(message: String, isError: Boolean = false) {
        diagListener?.invoke(message, isError)
    }

    private fun hostFromUrl(url: String, fallback: String): String =
        runCatching { URI(url).host }.getOrNull()?.takeIf { it.isNotBlank() } ?: fallback

    private fun normalizedGopBase(): String =
        cloudConfig.gopUrl.trim().ifBlank { DEFAULT_GOP_BASE }.trimEnd('/')

    fun resolveHostIp(host: String): String {
        val parts = host.split(".")
        if (parts.size == 4 && parts.all { p -> p.toIntOrNull() in 0..255 }) {
            return host
        }
        return try {
            val ips = systemFirstDns.lookup(host)
            ips.firstOrNull { it is Inet4Address }?.hostAddress
                ?: ips.firstOrNull()?.hostAddress
                ?: "202.81.106.94"
        } catch (_: Exception) {
            "202.81.106.94"
        }
    }

    private fun resolveViaDoh(url: String): List<InetAddress> {
        return try {
            val req = Request.Builder()
                .url(url)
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
                        if (ip.isNotEmpty() && ip != "0.0.0.0" && ip != "127.0.0.1") {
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

    private fun randomMsdkUserAgent(region: String, appVer: String = GarenaProto.DEFAULT_IND_GAME_VERSION): String {
        val v = appVer.ifBlank { GarenaProto.DEFAULT_IND_GAME_VERSION }
        return if (region.equals("IND", ignoreCase = true) || region.equals("IN", ignoreCase = true)) {
            val dev = listOf("SM-A155F", "SM-S918B", "OnePlus 11", "Xiaomi 13 Pro")[rng.nextInt(4)]
            "GarenaMSDK/4.0.44($dev ;Android 14;hi;IND;app $v 2019118525;)"
        } else {
            "GarenaMSDK/4.0.44(HONOR LGN-LX2 ;Android 15;bn;BD;app $v 2019118525;)"
        }
    }

    fun fetchVersionConfig(region: String): VersionConfig {
        val reg = region.uppercase().ifBlank { "BD" }
        val cfg = cloudConfig
        val now = System.currentTimeMillis()
        versionCache[reg]?.let { (cached, exp) ->
            if (now < exp) return cached
        }
        val configuredGameVer = cfg.gameVersion.trim().ifBlank { GarenaProto.DEFAULT_GAME_VERSION }
        val appVer = if (reg == "IND" && configuredGameVer == GarenaProto.DEFAULT_GAME_VERSION) {
            "1.134.14"
        } else {
            configuredGameVer
        }
        val lang = regionLang(reg)
        val url = "https://version.ggwhitehawk.com/live/ver.php?version=$appVer" +
            "&lang=$lang&device=android&channel=android&appstore=googleplay" +
            "&region=$reg&whitelist_version=1.3.0&whitelist_sp_version=1.0.0"

        val adminLoginOverride = cfg.loginUrl.trim().takeIf {
            it.isNotBlank() && it.trimEnd('/') != DEFAULT_LOGIN_BASE
        }
        val adminReleaseOverride = cfg.releaseVersion.trim().takeIf {
            it.isNotBlank() && it != GarenaProto.RELEASE_VERSION
        }
        val adminGameVerOverride = cfg.gameVersion.trim().takeIf {
            it.isNotBlank() && it != GarenaProto.DEFAULT_GAME_VERSION
        }

        var result = VersionConfig(
            releaseVersion = cfg.releaseVersion.ifBlank { GarenaProto.RELEASE_VERSION },
            remoteVersion = appVer,
            serverUrl = cfg.loginUrl.ifBlank { "$DEFAULT_LOGIN_BASE/" },
            gopUrl = normalizedGopBase(),
            appVersion = appVer
        )

        val routes = proxyManager.candidateRoutes().take(3)
        for (route in routes) {
            try {
                val ok = withRoute(route) { client ->
                    val req = Request.Builder().url(url).get().build()
                    client.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) return@use false
                        val body = resp.body?.string() ?: return@use false
                        if (body.isBlank()) return@use false
                        val json = JSONObject(body)
                        val su = adminLoginOverride ?: json.optString("server_url", "").ifBlank { result.serverUrl }
                        val rv = adminGameVerOverride ?: json.optString("remote_version", "").ifBlank { result.remoteVersion }
                        val lr = adminReleaseOverride ?: json.optString("latest_release_version", "").ifBlank { result.releaseVersion }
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
                        true
                    }
                }
                if (ok) break
            } catch (_: Exception) {
            }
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
        val isInd = regUpper == "IND" || regUpper == "IN"
        val utcFmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        val nowStr = utcFmt.format(Date())
        val uniqueDevId = devProfile.optString("unique_device_id", "Google|${UUID.randomUUID()}")
        val clientIp = devProfile.optString(
            "client_ip",
            if (isInd) "103.212.144.10" else "103.145.210.140"
        )

        val f = if (isInd) {
            linkedMapOf<Int, Any>(
                3 to nowStr,
                4 to "free fire",
                5 to 1,
                7 to gameVersion.ifBlank { GarenaProto.DEFAULT_IND_GAME_VERSION },
                8 to "Android OS 14 / API-34 (UP1A.231005.007/E156BXXS6AYD4)",
                9 to "Handheld",
                10 to "airtel",
                11 to "CarrierDataNetwork",
                12 to 2340,
                13 to 1080,
                14 to "295",
                15 to "ARM64 FP ASIMD AES | 2200 | 8",
                16 to 5586,
                17 to "Mali-G57 MC2",
                18 to "OpenGL ES 3.2 v1.r38p1",
                19 to uniqueDevId,
                20 to clientIp,
                21 to "en",
                22 to openId,
                23 to "4",
                24 to "Handheld",
                25 to "samsung SM-A155F",
                26 to "IND",
                29 to accessToken,
                30 to 1,
                41 to "airtel",
                42 to "4G",
                57 to "7428b253defc164018c604a1ebbfebdf",
                60 to 108009,
                61 to 3859,
                62 to 5023,
                64 to 3987,
                65 to 108009,
                66 to 3987,
                67 to 108009,
                70 to 4,
                73 to 3,
                74 to "/data/app/~~OlJmIW-Yzl-44x2WnJP4Nw==/com.garena.game.ffi-_eDk_pQQMiFk1YUeqwJBvQ==/lib/arm64",
                76 to 3,
                77 to "dd9d4c174e0472d34b7fd34bd5924bc9|/data/app/~~OlJmIW-Yzl-44x2WnJP4Nw==/com.garena.game.ffi-_eDk_pQQMiFk1YUeqwJBvQ==/base.apk",
                78 to 3,
                79 to 2,
                81 to "64",
                83 to "2019121269",
                85 to 3,
                86 to "OpenGLES2",
                87 to 8191,
                88 to 4,
                90 to "Coimbatore",
                91 to "TN",
                92 to 9570,
                93 to "android",
                94 to "KqsHT54jON6bxITmlrRyOrXWBqKqZ4BoqPzT/mhtriAfRt2dt7gC8pnAJfj11alcEUA5sD8BshSYQhxXT9RFmU6YzcI1FKK4MwxJcF4+kvelPD1H",
                95 to 111207,
                96 to "{\"cur_rate\":null,\"support_etc2\":false}",
                97 to 1,
                99 to "4",
                100 to "4",
                104 to 11921,
                105 to 1,
                106 to "https://dl-tata.freefireind.in/live/ABHotUpdates/|https://core-tata.freefireind.in/live/ABHotUpdates/|dff941d41e6e3a9e76f05ed71fdc8d87",
                107 to (verCfgSignCache[regUpper] ?: "1.6168622e0868ddbd")
            )
        } else {
            linkedMapOf<Int, Any>(
                3 to nowStr,
                4 to "free fire",
                5 to 1,
                7 to gameVersion.ifBlank { GarenaProto.DEFAULT_GAME_VERSION },
                8 to "Android OS 15 / API-35 (HONORLGN-L42/9.0.0.226C636E10R2P2)",
                9 to "Handheld",
                10 to "airtel",
                11 to "CarrierDataNetwork",
                12 to 1610,
                13 to 720,
                14 to "272",
                15 to "ARM64 FP ASIMD AES | 5606 | 8",
                16 to 7659,
                17 to "Adreno (TM) 610",
                18 to "OpenGL ES 3.2 V@0615.98 (GIT@0c393b63cf, I94e2bd5684, 1746191168) (Date:05/02/25)",
                19 to uniqueDevId,
                20 to clientIp,
                21 to if (langCode == "bn") "en" else langCode,
                22 to openId,
                23 to "8",
                24 to "Handheld",
                25 to "HONOR LGN-LX2",
                26 to "BD",
                29 to accessToken,
                30 to 1,
                41 to "airtel",
                42 to "2G",
                57 to "7428b253defc164018c604a1ebbfebdf",
                60 to 105308,
                61 to 77339,
                62 to 2425,
                64 to 77467,
                65 to 105308,
                66 to 77467,
                67 to 105308,
                73 to 2,
                74 to "/data/app/~~vedwAbbHwtiShSYZg7WYSg==/com.dts.freefireth-wUl0d9zHDdl9ByuesHW2xQ==/lib/arm64",
                76 to 1,
                77 to "b8e0cd5e295eee42f5860d3c86e483dd|/data/app/~~vedwAbbHwtiShSYZg7WYSg==/com.dts.freefireth-wUl0d9zHDdl9ByuesHW2xQ==/base.apk",
                78 to 3,
                79 to 2,
                81 to "64",
                83 to GarenaProto.DEFAULT_VERSION_CODE,
                85 to 3,
                86 to "OpenGLES2",
                87 to 4095,
                88 to 8,
                90 to "Dhaka",
                91 to "C",
                92 to 8275,
                93 to "android",
                94 to "KqsHTykz1XBsfccARJSxYfdKw6dK6AInm/WiC1b9HlKGY07MKTY1Ox4IlqPSh0HL7zhh8rOXQaA5iQO8RQnaFYqWqVMogItwQCHAtpYtwIyhWJzQ",
                95 to 111207,
                96 to "{\"cur_rate\":[60,90,120],\"support_etc2\":false}",
                97 to 1,
                99 to "4",
                100 to "4",
                102 to GarenaProto.FIELD_102_BD_BYTES,
                103 to 1,
                104 to 44246,
                105 to 1,
                106 to "https://dl-bs.ggpolarbear.com/live/ABHotUpdates/|https://core-bs.ggpolarbear.com/live/ABHotUpdates/|ac2c27398b1d5d95a4b6b6e04fa94066",
                107 to (verCfgSignCache[regUpper] ?: "1.7808b26c4b1c200c")
            )
        }
        val majorLoginBytes = GarenaProto.aesEncrypt(GarenaProto.createProto(f))

        f[99] = "0"
        f[103] = 1
        val getLoginDataBytes = GarenaProto.aesEncrypt(GarenaProto.createProto(f))
        return majorLoginBytes to getLoginDataBytes
    }

    fun getAccessToken(uid: String, password: String): GrantOutcome {
        val base = normalizedGopBase()
        val url = "$base/oauth/guest/token/grant"
        val host = hostFromUrl(url, "100067.connect.garena.com")
        val banCodes = setOf(1013, 1014, 1015, 10013, 10014, 10015, 4026531857L)
        val banWords = listOf("ban", "suspend", "frozen", "freeze", "terminated", "blocked", "disabled")
        val routes = proxyManager.candidateRoutes()
        var lastErr = "no response"

        for (attempt in 0 until maxOf(4, routes.size)) {
            val route = routes[attempt % routes.size]
            try {
                val outcome = withRoute(route) { client ->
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
                        .header("Host", host)
                        .header("User-Agent", "Dalvik/2.1.0 (Linux; U; Android 12; SM-G998B Build/SP1A.210812.016)")
                        .header("Accept-Encoding", "gzip, deflate")
                        .post(form)
                        .build()
                    client.newCall(req).execute().use { resp ->
                        if (resp.code == 403) {
                            lastErr = "HTTP 403 (${route?.maskedDisplay() ?: "Direct"})"
                            return@use GrantOutcome.Banned
                        }
                        if (resp.code == 429) {
                            lastErr = "HTTP 429 rate-limit"
                            Thread.sleep(1600L + attempt * 800L)
                            return@use null
                        }
                        val body = resp.body?.string() ?: ""
                        if (resp.isSuccessful) {
                            val json = JSONObject(body)
                            val oid = json.optString("open_id", "")
                            val at = json.optString("access_token", "")
                            val pf = json.opt("platform")?.toString() ?: "4"
                            if (oid.isNotBlank() && at.isNotBlank()) {
                                proxyManager.markProxySuccess(route)
                                return@use GrantOutcome.Ok(oid, at, pf)
                            }
                            val ec = json.optLong("error_code", json.optLong("code", json.optLong("errno", 0L)))
                            val em = (json.optString("error_message", json.optString("msg", ""))).lowercase()
                            if (ec in banCodes || banWords.any { em.contains(it) }) {
                                return@use GrantOutcome.Banned
                            }
                            lastErr = "token err $ec ${em.take(40)}"
                        } else {
                            proxyManager.markProxyFailed(route)
                            lastErr = "HTTP ${resp.code} ${body.take(50)}"
                        }
                        null
                    }
                }
                if (outcome != null) return outcome
            } catch (e: Exception) {
                proxyManager.markProxyFailed(route)
                lastErr = "${e.javaClass.simpleName}: ${e.localizedMessage?.take(60) ?: "err"}"
            }
            try {
                Thread.sleep(retryBackoffMs.coerceAtLeast(300L))
            } catch (_: InterruptedException) {
                return GrantOutcome.Failed
            }
        }
        emitDiag("oauth/token/grant failed: $lastErr", true)
        return GrantOutcome.Failed
    }

    private fun registerGuestUid(
        password: String,
        releaseVersion: String,
        region: String,
        appVersion: String
    ): GuestUidResult {
        val base = normalizedGopBase()
        val url = "$base/api/v2/oauth/guest:register"
        val host = hostFromUrl(url, "100067.connect.garena.com")
        val jsonPayload = """{"app_id":${GarenaProto.APP_ID},"client_type":2,"password":"$password","source":2}"""
        val sig = GarenaProto.hmacSha256Hex(jsonPayload)
        val routes = proxyManager.candidateRoutes()
        var lastDiag = "no response"
        var sawRateLimit = false

        for (route in routes) {
            try {
                val outcome = withRoute(route) { client ->
                    val req = Request.Builder()
                        .url(url)
                        .header("Host", host)
                        .header("Accept", "application/json")
                        .header("Accept-Encoding", "gzip")
                        .header("User-Agent", randomMsdkUserAgent(region, appVersion))
                        .header("Cookie", DATADOME_COOKIE)
                        .header("Authorization", "Signature $sig")
                        .post(jsonPayload.toByteArray(Charsets.UTF_8).toRequestBody("application/json; charset=utf-8".toMediaType()))
                        .build()
                    client.newCall(req).execute().use { resp ->
                        val body = resp.body?.string() ?: ""
                        if (resp.code == 429 || resp.code == 503) {
                            sawRateLimit = true
                            proxyManager.markProxyFailed(route)
                            lastDiag = "HTTP ${resp.code} rate-limit via ${route?.maskedDisplay() ?: "Direct"}"
                            return@use null
                        }
                        if (resp.isSuccessful) {
                            val j = JSONObject(body.ifBlank { "{}" })
                            val code = j.optInt("code", 0)
                            val parsedUid = j.optJSONObject("data")?.opt("uid")?.toString()
                                ?: j.opt("uid")?.toString()
                            if (code == 0 && !parsedUid.isNullOrBlank() && parsedUid != "null") {
                                proxyManager.markProxySuccess(route)
                                return@use GuestUidResult.Ok(parsedUid)
                            }
                            lastDiag = "code=$code (${body.take(80)})"
                        } else {
                            proxyManager.markProxyFailed(route)
                            lastDiag = "HTTP ${resp.code} via ${route?.maskedDisplay() ?: "Direct"} (${body.take(70)})"
                        }
                        null
                    }
                }
                if (outcome != null) return outcome
            } catch (e: Exception) {
                proxyManager.markProxyFailed(route)
                lastDiag = "${e.javaClass.simpleName} via ${route?.maskedDisplay() ?: "Direct"}: ${e.localizedMessage?.take(70) ?: "err"}"
            }
        }
        emitDiag("guest:register failed ($lastDiag)", true)
        return if (sawRateLimit) GuestUidResult.RateLimited(lastDiag) else GuestUidResult.Error(lastDiag)
    }

    private fun grantTokenV2(
        uid: Long,
        password: String,
        releaseVersion: String,
        region: String,
        appVersion: String,
        devId: String
    ): GrantOutcome.Ok? {
        val base = normalizedGopBase()
        val url = "$base/api/v2/oauth/guest/token:grant"
        val host = hostFromUrl(url, "100067.connect.garena.com")
        val payload = """{"client_id":${GarenaProto.APP_ID},"client_secret":"${GarenaProto.HEX_KEY}","client_type":2,"device_id":"$devId","password":"$password","response_type":"token","uid":$uid}"""
        val sig = GarenaProto.hmacSha256Hex(payload)
        val routes = proxyManager.candidateRoutes()
        var lastDiag = "no response"

        for (route in routes) {
            try {
                val granted = withRoute(route) { client ->
                    val req = Request.Builder()
                        .url(url)
                        .header("Host", host)
                        .header("Accept", "application/json")
                        .header("Accept-Encoding", "gzip")
                        .header("User-Agent", randomMsdkUserAgent(region, appVersion))
                        .header("Cookie", DATADOME_COOKIE)
                        .header("Authorization", "Signature $sig")
                        .post(payload.toByteArray(Charsets.UTF_8).toRequestBody("application/json; charset=utf-8".toMediaType()))
                        .build()
                    client.newCall(req).execute().use { resp ->
                        val body = resp.body?.string() ?: ""
                        if (resp.isSuccessful) {
                            val j = JSONObject(body.ifBlank { "{}" })
                            val data = j.optJSONObject("data") ?: JSONObject()
                            val oid = data.optString("open_id", "")
                            val at = data.optString("access_token", "")
                            val pf = data.opt("platform")?.toString() ?: "4"
                            if (oid.isNotBlank() && at.isNotBlank()) {
                                proxyManager.markProxySuccess(route)
                                return@use GrantOutcome.Ok(oid, at, pf)
                            }
                            lastDiag = "HTTP 200 code=${j.optInt("code", -1)} (${body.take(80)})"
                        } else {
                            proxyManager.markProxyFailed(route)
                            lastDiag = "HTTP ${resp.code} via ${route?.maskedDisplay() ?: "Direct"} (${body.take(70)})"
                        }
                        null
                    }
                }
                if (granted != null) return granted
            } catch (e: Exception) {
                proxyManager.markProxyFailed(route)
                lastDiag = "${e.javaClass.simpleName} via ${route?.maskedDisplay() ?: "Direct"}: ${e.localizedMessage?.take(70) ?: "err"}"
            }
        }
        emitDiag("guest/token:grant failed ($lastDiag)", true)
        lastRegistrationError = "token:grant failed ($lastDiag)"
        return null
    }

    private fun majorRegister(
        releaseVersion: String,
        accessToken: String,
        openId: String,
        name: String,
        gameVersion: String,
        loginUrl: String,
        lang: String,
        region: String
    ): MajorRegisterStatus {
        val url = "${loginUrl.trimEnd('/')}/MajorRegister"
        val host = hostFromUrl(url, "loginbp.ppmainecoonghj.com")
        val fieldsMini = linkedMapOf<Int, Any>(
            1 to name,
            2 to accessToken,
            3 to openId,
            5 to 102000007,
            6 to 4,
            7 to 1,
            13 to 1,
            14 to GarenaProto.encodeOpenIdKeystream(openId),
            15 to lang,
            16 to 1,
            22 to GarenaProto.MINI_FIELD_22_BLOB
        )
        val fieldsAlt = linkedMapOf<Int, Any>(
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
        val payloadMini = GarenaProto.aesEncrypt(GarenaProto.createProto(fieldsMini))
        val payloadAlt = GarenaProto.aesEncrypt(GarenaProto.createProto(fieldsAlt))
        val ua = randomMsdkUserAgent(region, gameVersion)
        val routes = proxyManager.candidateRoutes()
        var lastDiag = "no response"

        for ((idx, route) in routes.withIndex()) {
            val payload = if (idx % 2 == 0) payloadMini else payloadAlt
            try {
                val status = withRoute(route) { client ->
                    val req = Request.Builder()
                        .url(url)
                        .header("Host", host)
                        .header("Accept", "*/*")
                        .header("Accept-Encoding", "deflate, gzip")
                        .header("Authorization", "Bearer $accessToken")
                        .header("ReleaseVersion", releaseVersion)
                        .header("User-Agent", ua)
                        .header("X-GA", "v1 1")
                        .header("X-GA-SV", (System.currentTimeMillis() / 1000L).toString())
                        .header("X-Unity-Version", GarenaProto.UNITY_VERSION)
                        .post(payload.toRequestBody("application/octet-stream".toMediaType()))
                        .build()
                    client.newCall(req).execute().use { resp ->
                        val body = resp.body?.string() ?: ""
                        if (resp.isSuccessful) {
                            proxyManager.markProxySuccess(route)
                            MajorRegisterStatus.OK
                        } else if (body.contains("BR_ACCOUNT_DIRTY_NAME", ignoreCase = true)) {
                            lastDiag = "dirty nickname '$name'"
                            MajorRegisterStatus.DIRTY_NAME
                        } else {
                            lastDiag = "HTTP ${resp.code} via ${route?.maskedDisplay() ?: "Direct"} (${body.take(70)})"
                            null
                        }
                    }
                }
                if (status != null) return status
            } catch (e: Exception) {
                proxyManager.markProxyFailed(route)
                lastDiag = "${e.javaClass.simpleName}: ${e.localizedMessage?.take(70) ?: "err"}"
            }
        }
        emitDiag("MajorRegister failed ($lastDiag)", true)
        lastRegistrationError = "MajorRegister ($lastDiag)"
        return MajorRegisterStatus.FAILED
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

    private fun sendMajorLogin(
        payload: ByteArray,
        loginUrl: String,
        releaseVersion: String,
        userAgent: String
    ): MajorLoginParsed? {
        val url = "${loginUrl.trimEnd('/')}/MajorLogin"
        val host = hostFromUrl(url, "loginbp.ppmainecoonghj.com")
        val offsets = listOf(0, 64, 48, 32, 80, 16, 128, 8, 96, 60, 56, 40, 24, 20, 12, 4)
        val routes = proxyManager.candidateRoutes()
        var lastDiag = "no response"

        for (route in routes) {
            try {
                val parsed = withRoute(route) { client ->
                    val req = Request.Builder()
                        .url(url)
                        .header("Host", host)
                        .header("Accept", "*/*")
                        .header("Accept-Encoding", "deflate, gzip")
                        .header("Authorization", "Bearer")
                        .header("ReleaseVersion", releaseVersion)
                        .header("User-Agent", userAgent)
                        .header("X-GA", "v1 1")
                        .header("X-GA-SV", (System.currentTimeMillis() / 1000L).toString())
                        .header("X-Unity-Version", GarenaProto.UNITY_VERSION)
                        .post(payload.toRequestBody("application/octet-stream".toMediaType()))
                        .build()
                    client.newCall(req).execute().use { resp ->
                        val raw = resp.body?.bytes() ?: ByteArray(0)
                        val latin = raw.toString(Charsets.ISO_8859_1)
                        val lower = latin.lowercase()
                        if (lower.contains("protection bypass") || lower.contains("account banned") || lower.contains("suspended")) {
                            return@use MajorLoginParsed(0L, "", "", "", 0L, GarenaProto.AES_KEY, GarenaProto.AES_IV, banned = true)
                        }
                        if (!resp.isSuccessful || raw.size < 40) {
                            lastDiag = "HTTP ${resp.code} size=${raw.size} via ${route?.maskedDisplay() ?: "Direct"}"
                            return@use null
                        }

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
                        val jwtFromProto = best?.get(8)?.firstOrNull()?.asString().orEmpty()
                        val jwt = if (jwtFromProto.isNotBlank()) {
                            jwtFromProto
                        } else {
                            JWT_REGEX.find(latin)?.value.orEmpty()
                        }
                        if (jwt.isNotBlank()) {
                            proxyManager.markProxySuccess(route)
                            val accId = best?.get(1)?.firstOrNull()?.varint ?: 0L
                            val srvUrl = best?.get(10)?.firstOrNull()?.asString().orEmpty()
                            val reg = best?.get(2)?.firstOrNull()?.asString().orEmpty()
                            val st = best?.get(21)?.firstOrNull()?.varint ?: (System.currentTimeMillis() / 1000L)
                            val akRaw = best?.get(22)?.firstOrNull()?.bytes
                            val ivRaw = best?.get(23)?.firstOrNull()?.bytes
                            val ak = if (akRaw != null && akRaw.size == 16) akRaw else GarenaProto.AES_KEY
                            val iv = if (ivRaw != null && ivRaw.size == 16) ivRaw else GarenaProto.AES_IV
                            return@use MajorLoginParsed(accId, jwt, srvUrl, reg, st, ak, iv)
                        }
                        lastDiag = "HTTP 200 no JWT decoded (size=${raw.size})"
                        null
                    }
                }
                if (parsed != null) return parsed
            } catch (e: Exception) {
                proxyManager.markProxyFailed(route)
                lastDiag = "${e.javaClass.simpleName}: ${e.localizedMessage?.take(70) ?: "err"}"
            }
        }
        emitDiag("MajorLogin failed ($lastDiag)", true)
        lastRegistrationError = "MajorLogin ($lastDiag)"
        return null
    }

    private fun chooseRegion(
        region: String,
        jwtToken: String,
        loginUrl: String,
        releaseVersion: String,
        userAgent: String
    ): Boolean {
        val url = "${loginUrl.trimEnd('/')}/ChooseRegion"
        val host = hostFromUrl(url, "loginbp.ppmainecoonghj.com")
        val aliases = if (region.equals("IND", ignoreCase = true)) listOf("IND", "IN") else listOf(region.uppercase())
        for (regTry in aliases) {
            val payload = GarenaProto.aesEncrypt(GarenaProto.createProto(mapOf(1 to regTry)))
            for (route in proxyManager.candidateRoutes().take(2)) {
                val ok = runCatching {
                    withRoute(route) { client ->
                        val req = Request.Builder()
                            .url(url)
                            .header("Host", host)
                            .header("Accept", "*/*")
                            .header("Accept-Encoding", "deflate, gzip")
                            .header("Authorization", "Bearer $jwtToken")
                            .header("ReleaseVersion", releaseVersion)
                            .header("User-Agent", userAgent)
                            .header("X-GA", "v1 1")
                            .header("X-GA-SV", (System.currentTimeMillis() / 1000L).toString())
                            .header("X-Unity-Version", GarenaProto.UNITY_VERSION)
                            .post(payload.toRequestBody("application/octet-stream".toMediaType()))
                            .build()
                        client.newCall(req).execute().use { it.isSuccessful }
                    }
                }.getOrDefault(false)
                if (ok) return true
            }
        }
        return false
    }

    private fun sendEncryptedClientPost(
        url: String,
        jwtToken: String,
        releaseVersion: String,
        encryptedPayload: ByteArray,
        useClientUnity2022: Boolean = true
    ): Boolean {
        val host = hostFromUrl(url, "clientbp.ppmainecoonghj.com")
        val unityVer = if (useClientUnity2022) GarenaProto.UNITY_CLIENT_VERSION else GarenaProto.UNITY_VERSION
        val ua = "UnityPlayer/$unityVer (UnityWebRequest/1.0, libcurl/8.5.0-DEV)"
        for (route in proxyManager.candidateRoutes().take(2)) {
            val ok = runCatching {
                withRoute(route) { client ->
                    val builder = Request.Builder()
                        .url(url)
                        .header("Host", host)
                        .header("Accept", "*/*")
                        .header("Accept-Encoding", "deflate, gzip")
                        .header("Authorization", "Bearer $jwtToken")
                        .header("ReleaseVersion", releaseVersion)
                        .header("User-Agent", ua)
                        .header("X-GA", "v1 1")
                        .header("X-Unity-Version", unityVer)
                    if (!useClientUnity2022) {
                        builder.header("X-GA-SV", (System.currentTimeMillis() / 1000L).toString())
                    }
                    val req = builder
                        .post(encryptedPayload.toRequestBody("application/x-www-form-urlencoded".toMediaType()))
                        .build()
                    client.newCall(req).execute().use { it.isSuccessful }
                }
            }.getOrDefault(false)
            if (ok) return true
        }
        return false
    }

    private fun sendPostProto(url: String, jwtToken: String, releaseVersion: String, protoMap: Map<Int, Any>, useClientUnity2022: Boolean = true): Boolean {
        val payload = GarenaProto.aesEncrypt(GarenaProto.createProto(protoMap))
        return sendEncryptedClientPost(url, jwtToken, releaseVersion, payload, useClientUnity2022)
    }

    data class LoginDataParsed(
        val nickname: String,
        val level: Int,
        val exp: Int,
        val likes: Int,
        val functionalAddrs: String,
        val informationalAddrs: String,
        val fallbackAccountId: Long = 0L
    )

    fun getLoginData(
        payload: ByteArray,
        jwtToken: String,
        serverUrl: String,
        releaseVersion: String,
        userAgent: String
    ): LoginDataParsed? {
        val normalizedServer = if (serverUrl.startsWith("http://") || serverUrl.startsWith("https://")) {
            serverUrl
        } else {
            "https://$serverUrl"
        }
        val url = "${normalizedServer.trimEnd('/')}/GetLoginData"
        val host = hostFromUrl(url, "clientbp.ppmainecoonghj.com")
        val offsets = listOf(0, 64, 48, 32, 80, 16, 128, 8, 96, 4)

        for (route in proxyManager.candidateRoutes().take(2)) {
            val parsed = runCatching {
                withRoute(route) { client ->
                    val req = Request.Builder()
                        .url(url)
                        .header("Host", host)
                        .header("Accept", "*/*")
                        .header("Accept-Encoding", "deflate, gzip")
                        .header("Authorization", "Bearer $jwtToken")
                        .header("ReleaseVersion", releaseVersion)
                        .header("User-Agent", userAgent)
                        .header("X-GA", "v1 1")
                        .header("X-GA-SV", (System.currentTimeMillis() / 1000L).toString())
                        .header("X-Unity-Version", GarenaProto.UNITY_VERSION)
                        .post(payload.toRequestBody("application/octet-stream".toMediaType()))
                        .build()
                    client.newCall(req).execute().use { resp ->
                        val raw = resp.body?.bytes() ?: return@use null
                        if (!resp.isSuccessful || raw.size < 40) return@use null
                        for (off in offsets) {
                            if (off >= raw.size) continue
                            val cand = GarenaProto.decodeProtobufRaw(raw.copyOfRange(off, raw.size))
                            val hasStats = cand.containsKey(6) || cand.containsKey(7) || cand.containsKey(14) || cand.containsKey(1)
                            if (cand.size >= 3 && hasStats) {
                                val nick = cand[4]?.firstOrNull()?.asPrintableString().orEmpty()
                                val lvl = (cand[6]?.firstOrNull()?.varint ?: 2L).toInt().coerceAtLeast(1)
                                val exp = (cand[7]?.firstOrNull()?.varint ?: 0L).toInt().coerceAtLeast(0)
                                val likes = (cand[8]?.firstOrNull()?.varint ?: 0L).toInt().coerceAtLeast(0)
                                val funcAddr = cand[14]?.firstOrNull()?.asPrintableString()?.ifBlank { null }
                                    ?: "202.81.106.94:39699"
                                val infoAddr = cand[32]?.firstOrNull()?.asPrintableString()?.ifBlank { null }
                                    ?: "202.81.106.13:39801"
                                val fbAcc = cand[1]?.firstOrNull()?.varint ?: cand[5]?.firstOrNull()?.varint ?: 0L
                                return@use LoginDataParsed(nick, lvl, exp, likes, funcAddr, infoAddr, fbAcc)
                            }
                        }
                        null
                    }
                }
            }.getOrNull()
            if (parsed != null) return parsed
        }
        return null
    }

    private fun extractAccountIdFromJwt(jwt: String): Long {
        return runCatching {
            val part = jwt.split(".").getOrNull(1) ?: return 0L
            val decoded = android.util.Base64.decode(
                part,
                android.util.Base64.URL_SAFE or android.util.Base64.NO_PADDING or android.util.Base64.NO_WRAP
            )
            val json = JSONObject(String(decoded, Charsets.UTF_8))
            json.optLong("account_id", 0L).takeIf { it > 0L }
                ?: json.optLong("external_id", 0L).takeIf { it > 0L }
                ?: json.optLong("uid", 0L)
        }.getOrDefault(0L)
    }

    private fun generateRandomNickname(prefixRaw: String): String {
        val cleanPrefix = prefixRaw.trim().filter { it.isLetterOrDigit() }.ifBlank { GarenaProto.DEFAULT_NICK_PREFIX }
        val digits = buildString(6) { repeat(6) { append(rng.nextInt(10)) } }
        return "${cleanPrefix}_$digits"
    }

    private fun generateGuestPassword(): String {
        val alpha = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789"
        val suffix = buildString(8) { repeat(8) { append(alpha[rng.nextInt(alpha.length)]) } }
        return "SRx_$suffix"
    }

    fun registerAndActivateNewAccount(region: String, clanId: String?): BotAccountRecord? {
        val reg = region.uppercase().ifBlank { "BD" }
        val lang = regionLang(reg)
        val vc = fetchVersionConfig(reg)
        val ua = randomMsdkUserAgent(reg, vc.appVersion)
        val bioText = cloudConfig.defaultBio.trim().ifBlank { GarenaProto.DEFAULT_BIO }
        val serverName = if (reg == "IND") "INDIA" else "BANGLADESH"

        repeat(3) { round ->
            val password = generateGuestPassword()
            val devId = "02-${UUID.randomUUID()}"
            val uidStr = when (val uidRes = registerGuestUid(password, vc.releaseVersion, reg, vc.appVersion)) {
                is GuestUidResult.Ok -> uidRes.uid
                is GuestUidResult.RateLimited -> {
                    lastRegistrationError = uidRes.reason
                    Thread.sleep(3_000L + round * 2_000L)
                    return@repeat
                }
                is GuestUidResult.Error -> {
                    lastRegistrationError = uidRes.reason
                    return@repeat
                }
            }
            val uidNum = uidStr.toLongOrNull() ?: return@repeat
            val tok = grantTokenV2(uidNum, password, vc.releaseVersion, reg, vc.appVersion, devId) ?: return@repeat

            val nickCandidates = listOf(
                generateRandomNickname(cloudConfig.nickPrefix),
                generateRandomNickname("SRx"),
                generateRandomNickname("vai")
            )
            var chosenNick = nickCandidates.first()
            var regOk = false
            for (cand in nickCandidates) {
                when (
                    majorRegister(
                        vc.releaseVersion,
                        tok.accessToken,
                        tok.openId,
                        cand,
                        vc.remoteVersion,
                        vc.serverUrl,
                        lang,
                        reg
                    )
                ) {
                    MajorRegisterStatus.OK -> {
                        chosenNick = cand
                        regOk = true
                        break
                    }
                    MajorRegisterStatus.DIRTY_NAME -> continue
                    MajorRegisterStatus.FAILED -> break
                }
            }
            if (!regOk) return@repeat

            val devProfile = getOrCreateDeviceProfile(uidStr, reg).apply {
                put("unique_device_id", devId)
            }
            val (mlPayload, ldPayload) = buildLoginPayloads(
                tok.accessToken, tok.openId, tok.platform, vc.remoteVersion, lang, reg, devProfile
            )
            var ml = sendMajorLogin(mlPayload, vc.serverUrl, vc.releaseVersion, ua) ?: return@repeat
            if (ml.banned) {
                lastRegistrationError = "Account flagged/banned by login server"
                return@repeat
            }

            if (ml.serverUrl.isBlank()) {
                chooseRegion(reg, ml.jwtToken, vc.serverUrl, vc.releaseVersion, ua)
                Thread.sleep(250L)
                val (ml2, _) = buildLoginPayloads(
                    tok.accessToken, tok.openId, tok.platform, vc.remoteVersion, lang, reg, devProfile
                )
                ml = sendMajorLogin(ml2, vc.serverUrl, vc.releaseVersion, ua) ?: return@repeat
            }
            val rawSrvUrl = ml.serverUrl.ifBlank { "https://clientbp.ppmainecoonghj.com" }
            val srvUrl = if (rawSrvUrl.startsWith("http://") || rawSrvUrl.startsWith("https://")) rawSrvUrl else "https://$rawSrvUrl"
            val ld = getLoginData(ldPayload, ml.jwtToken, srvUrl, vc.releaseVersion, ua)

            val resolvedAccountId = when {
                ml.accountId > 0L -> ml.accountId
                ld != null && ld.fallbackAccountId > 0L -> ld.fallbackAccountId
                else -> extractAccountIdFromJwt(ml.jwtToken).takeIf { it > 0L } ?: uidNum
            }

            // Auto setup mirroring _mini_auto_homer, _mini_auto_banner, _mini_auto_bio
            val cleanSrv = srvUrl.trimEnd('/')
            sendPostProto("${vc.serverUrl.trimEnd('/')}/ChooseNewbieChoice", ml.jwtToken, vc.releaseVersion, mapOf(1 to 1, 2 to 1, 3 to 1), useClientUnity2022 = false)
            sendPostProto("$cleanSrv/GiveAccountNewbieRoles", ml.jwtToken, vc.releaseVersion, mapOf(1 to 1), useClientUnity2022 = true)
            Thread.sleep(200L)
            sendEncryptedClientPost(
                "$cleanSrv/SelectPresetLoadout",
                ml.jwtToken,
                vc.releaseVersion,
                GarenaProto.aesEncrypt(GarenaProto.buildHomerPresetLoadoutProto()),
                useClientUnity2022 = true
            )
            sendEncryptedClientPost("$cleanSrv/ClaimAvatarProficiencyAward", ml.jwtToken, vc.releaseVersion, GarenaProto.CLAIM_AVATAR_BYTES, useClientUnity2022 = true)
            sendEncryptedClientPost("$cleanSrv/ChooseHeadPic", ml.jwtToken, vc.releaseVersion, GarenaProto.CHOOSE_PIC_BYTES, useClientUnity2022 = true)
            sendPostProto(
                "$cleanSrv/UpdateSocialBasicInfo",
                ml.jwtToken,
                vc.releaseVersion,
                mapOf(2 to 17, 8 to bioText, 9 to 1),
                useClientUnity2022 = false
            )
            if (!clanId.isNullOrBlank() && clanId.all { it.isDigit() }) {
                val joinedViaApi = joinClanViaRelayApi(uidStr, password, clanId, reg)
                if (!joinedViaApi) {
                    joinClan(ml.jwtToken, reg, clanId)
                }
            }

            lastRegistrationError = ""
            return BotAccountRecord(
                uid = uidStr,
                password = password,
                accountId = resolvedAccountId.toString(),
                name = ld?.nickname?.ifBlank { chosenNick } ?: chosenNick,
                region = ml.region.ifBlank { reg },
                level = ld?.level ?: 2,
                exp = ld?.exp ?: 48,
                deviceId = devId,
                clientIp = devProfile.optString("client_ip", ""),
                clanId = clanId.orEmpty(),
                jwtToken = ml.jwtToken,
                accessToken = tok.accessToken,
                serverUrl = srvUrl,
                functionalAddrs = ld?.functionalAddrs ?: "202.81.106.94:39699",
                informationalAddrs = ld?.informationalAddrs ?: "202.81.106.13:39801",
                serverTime = ml.serverTime,
                aesAkHex = GarenaProto.bytesToHex(ml.aesKey),
                ivIHex = GarenaProto.bytesToHex(ml.iv),
                serverName = serverName
            )
        }
        return null
    }

    private fun joinClanViaRelayApi(uid: String, password: String, clanId: String, region: String): Boolean {
        return runCatching {
            val url = "$CLAN_JOIN_API_URL?uid=$uid&pass=$password&clan_id=$clanId&region=${region.uppercase()}"
            val req = Request.Builder().url(url).get().build()
            dohLookupClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use false
                val body = resp.body?.string().orEmpty()
                JSONObject(body).optBoolean("success", false)
            }
        }.getOrDefault(false)
    }

    fun loginAccount(record: BotAccountRecord, regionOverride: String? = null): LoginOutcome {
        val reg = (regionOverride ?: record.region).uppercase().ifBlank { "BD" }
        val lang = regionLang(reg)
        val vc = fetchVersionConfig(reg)
        val ua = randomMsdkUserAgent(reg, vc.appVersion)

        val grant = getAccessToken(record.uid, record.password)
        if (grant is GrantOutcome.Banned) return LoginOutcome.Banned
        if (grant !is GrantOutcome.Ok) return LoginOutcome.Failed

        val devProfile = getOrCreateDeviceProfile(record.uid, reg)
        val (mlPayload, ldPayload) = buildLoginPayloads(
            grant.accessToken, grant.openId, grant.platform, vc.remoteVersion, lang, reg, devProfile
        )
        var ml = sendMajorLogin(mlPayload, vc.serverUrl, vc.releaseVersion, ua) ?: return LoginOutcome.Failed
        if (ml.banned) return LoginOutcome.Banned
        if (ml.serverUrl.isBlank()) {
            chooseRegion(reg, ml.jwtToken, vc.serverUrl, vc.releaseVersion, ua)
            Thread.sleep(150L)
            val (ml2, _) = buildLoginPayloads(
                grant.accessToken, grant.openId, grant.platform, vc.remoteVersion, lang, reg, devProfile
            )
            ml = sendMajorLogin(ml2, vc.serverUrl, vc.releaseVersion, ua) ?: return LoginOutcome.Failed
        }

        val rawSrvUrl = ml.serverUrl.ifBlank { "https://clientbp.ppmainecoonghj.com" }
        val srvUrl = if (rawSrvUrl.startsWith("http://") || rawSrvUrl.startsWith("https://")) rawSrvUrl else "https://$rawSrvUrl"
        val ld = getLoginData(ldPayload, ml.jwtToken, srvUrl, vc.releaseVersion, ua)
        val accId = when {
            ml.accountId > 0L -> ml.accountId
            ld != null && ld.fallbackAccountId > 0L -> ld.fallbackAccountId
            else -> record.accountId.toLongOrNull() ?: record.uid.toLongOrNull() ?: 0L
        }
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
        val host = hostFromUrl(baseUrl, "clientbp.ppmainecoonghj.com")
        val raw = GarenaProto.createProto(mapOf(1 to cid))
        val payload = GarenaProto.aesEncrypt(raw)
        val relVer = cloudConfig.releaseVersion.ifBlank { GarenaProto.RELEASE_VERSION }
        return try {
            withRoute(proxyManager.candidateRoutes().firstOrNull()) { client ->
                val req = Request.Builder()
                    .url("$baseUrl/RequestJoinClan")
                    .header("Host", host)
                    .header("Authorization", "Bearer $jwtToken")
                    .header("X-Unity-Version", GarenaProto.UNITY_VERSION)
                    .header("X-GA", "v1 1")
                    .header("ReleaseVersion", relVer)
                    .header("User-Agent", "UnityPlayer/${GarenaProto.UNITY_VERSION} (UnityWebRequest/1.0, libcurl/8.5.0-DEV)")
                    .post(payload.toRequestBody("application/octet-stream".toMediaType()))
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        true to ""
                    } else {
                        false to (resp.body?.string()?.take(120) ?: "HTTP ${resp.code}")
                    }
                }
            }
        } catch (e: Exception) {
            false to (e.localizedMessage ?: "Clan request error")
        }
    }

    fun confirmFriendRequest(session: BotSession, targetUid: Long): Boolean {
        val url = "${session.serverUrl.trimEnd('/')}/ConfirmFriendRequest"
        val host = hostFromUrl(url, "clientbp.ppmainecoonghj.com")
        val payload = GarenaProto.aesEncrypt(GarenaProto.createProto(mapOf(1 to targetUid, 2 to session.accountId)))
        return try {
            withRoute(proxyManager.candidateRoutes().firstOrNull()) { client ->
                val req = Request.Builder()
                    .url(url)
                    .header("Host", host)
                    .header("Authorization", "Bearer ${session.jwtToken}")
                    .header("X-GA", "v1 1")
                    .header("ReleaseVersion", session.releaseVersion)
                    .header("User-Agent", "UnityPlayer/${GarenaProto.UNITY_VERSION} (UnityWebRequest/1.0, libcurl/8.5.0-DEV)")
                    .header("X-Unity-Version", GarenaProto.UNITY_VERSION)
                    .post(payload.toRequestBody("application/x-www-form-urlencoded".toMediaType()))
                    .build()
                client.newCall(req).execute().use { it.isSuccessful }
            }
        } catch (_: Exception) {
            false
        }
    }

    fun sendHttpPing(session: BotSession): Boolean {
        val base = session.loginHost.ifBlank { DEFAULT_LOGIN_BASE }.trimEnd('/')
        val pingUrl = if (base.endsWith("/Ping")) base else "$base/Ping"
        val host = hostFromUrl(pingUrl, "loginbp.ppmainecoonghj.com")
        val payload = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN)
            .putLong(session.accountId)
            .putLong(System.currentTimeMillis())
            .array()
        return try {
            withRoute(proxyManager.candidateRoutes().firstOrNull()) { client ->
                val req = Request.Builder()
                    .url(pingUrl)
                    .header("Host", host)
                    .header("Authorization", "Bearer ${session.jwtToken}")
                    .header("ReleaseVersion", session.releaseVersion)
                    .header("User-Agent", "UnityPlayer/${GarenaProto.UNITY_VERSION} (UnityWebRequest/1.0, libcurl/8.5.0-DEV)")
                    .header("X-GA", "v1 1")
                    .header("X-Unity-Version", GarenaProto.UNITY_VERSION)
                    .post(payload.toRequestBody("application/x-www-form-urlencoded".toMediaType()))
                    .build()
                client.newCall(req).execute().use { it.isSuccessful }
            }
        } catch (_: Exception) {
            false
        }
    }
}
