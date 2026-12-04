package com.example.engine

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.TimeUnit

object AutoProxyHarvester {

    private val fetchClient = OkHttpClient.Builder()
        .connectTimeout(7, TimeUnit.SECONDS)
        .readTimeout(9, TimeUnit.SECONDS)
        .build()

    @Volatile
    private var lastFetchKey: String = ""

    @Volatile
    private var lastFetchAtMs: Long = 0L

    private const val CACHE_TTL_MS = 10 * 60 * 1000L

    fun resolveCountryCodes(countrySetting: String, region: String): List<String> {
        val norm = ProxyRotationManager.normalizeCountry(countrySetting)
        return when (norm) {
            "ALL" -> listOf("all")
            "AUTO" -> when (region.uppercase()) {
                "BD" -> listOf("BD", "SG", "IN")
                "IND" -> listOf("IN", "SG", "ID")
                else -> listOf("SG", "ID", "IN")
            }
            else -> listOf(norm, "SG", "all").distinct()
        }
    }

    suspend fun refreshIfNeeded(
        proxyManager: ProxyRotationManager,
        region: String,
        force: Boolean = false
    ): List<ProxySpec> = withContext(Dispatchers.IO) {
        if (!proxyManager.isAutoProxyEnabled()) {
            return@withContext emptyList()
        }

        val countryPref = proxyManager.getPreferredCountry()
        val key = "$countryPref:${region.uppercase()}"
        val now = System.currentTimeMillis()
        val existingCount = proxyManager.autoPoolCount()
        if (!force && existingCount >= 3 && key == lastFetchKey && (now - lastFetchAtMs) < CACHE_TTL_MS) {
            return@withContext proxyManager.activePool()
        }

        val codes = resolveCountryCodes(countryPref, region)
        val candidates = linkedMapOf<String, ProxySpec>()

        for (cc in codes) {
            if (candidates.size >= 36) break
            val ccParam = if (cc.equals("all", ignoreCase = true)) "all" else cc.uppercase()
            val feeds = listOf(
                ProxyType.SOCKS to "https://api.proxyscrape.com/v2/?request=displayproxies&protocol=socks5&timeout=3500&country=$ccParam",
                ProxyType.HTTP to "https://api.proxyscrape.com/v2/?request=displayproxies&protocol=http&timeout=3500&country=$ccParam&ssl=yes"
            )
            for ((pType, feedUrl) in feeds) {
                val lines = fetchLines(feedUrl)
                val prefix = if (pType == ProxyType.SOCKS) "socks5://" else "http://"
                val tag = if (ccParam == "all") "GLB" else ccParam
                lines.take(18).forEach { line ->
                    val parsed = ProxyParser.parseLine("$prefix$line", tag)
                    if (parsed != null) {
                        candidates.putIfAbsent(parsed.uniqueKey(), parsed)
                    }
                }
            }
        }

        // Broad global mirror fallback if country feeds returned fewer than 6 candidates
        if (candidates.size < 6) {
            val fallbackFeeds = listOf(
                ProxyType.SOCKS to "https://raw.githubusercontent.com/TheSpeedX/PROXY-List/master/socks5.txt",
                ProxyType.HTTP to "https://raw.githubusercontent.com/TheSpeedX/PROXY-List/master/http.txt"
            )
            for ((pType, feedUrl) in fallbackFeeds) {
                val prefix = if (pType == ProxyType.SOCKS) "socks5://" else "http://"
                fetchLines(feedUrl).take(15).forEach { line ->
                    val parsed = ProxyParser.parseLine("$prefix$line", "GLB")
                    if (parsed != null) {
                        candidates.putIfAbsent(parsed.uniqueKey(), parsed)
                    }
                }
            }
        }

        if (candidates.isEmpty()) {
            return@withContext emptyList()
        }

        // Fast parallel TCP reachability probe so dead proxies never block guest account creation
        val toProbe = candidates.values.take(28)
        val healthy = probeAliveProxies(toProbe).take(14)
        if (healthy.isNotEmpty()) {
            proxyManager.updateAutoProxyPool(healthy)
            lastFetchKey = key
            lastFetchAtMs = System.currentTimeMillis()
        }
        healthy
    }

    private fun fetchLines(url: String): List<String> = runCatching {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "SRTermHost-ProxyHarvester/2.0")
            .get()
            .build()
        fetchClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@use emptyList()
            val body = resp.body?.string().orEmpty()
            body.lineSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() && it.contains(":") && !it.startsWith("<") }
                .toList()
        }
    }.getOrDefault(emptyList())

    private suspend fun probeAliveProxies(list: List<ProxySpec>): List<ProxySpec> = coroutineScope {
        val checks = list.map { spec ->
            async(Dispatchers.IO) {
                val ok = withTimeoutOrNull(3_500L) {
                    runCatching {
                        Socket().use { sock ->
                            sock.connect(InetSocketAddress(spec.host, spec.port), 1_800)
                        }
                        val testClient = OkHttpClient.Builder()
                            .proxy(spec.toJavaProxy())
                            .connectTimeout(2500, TimeUnit.MILLISECONDS)
                            .readTimeout(2500, TimeUnit.MILLISECONDS)
                            .build()
                        val req = Request.Builder()
                            .url("https://100067.connect.garena.com/")
                            .head()
                            .build()
                        testClient.newCall(req).execute().use { resp ->
                            resp.code in 200..499
                        }
                    }.getOrDefault(false)
                } ?: false
                if (ok) spec else null
            }
        }
        checks.awaitAll().filterNotNull()
    }
}
