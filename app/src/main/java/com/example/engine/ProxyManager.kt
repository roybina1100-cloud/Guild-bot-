package com.example.engine

import java.net.InetSocketAddress
import java.net.Proxy
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

enum class ProxyType {
    HTTP,
    SOCKS
}

data class ProxySpec(
    val raw: String,
    val type: ProxyType,
    val host: String,
    val port: Int,
    val username: String? = null,
    val password: String? = null,
    val country: String = "AUTO"
) {
    fun uniqueKey(): String = "${type.name}:$host:$port"

    fun toJavaProxy(): Proxy {
        val jType = when (type) {
            ProxyType.HTTP -> Proxy.Type.HTTP
            ProxyType.SOCKS -> Proxy.Type.SOCKS
        }
        return Proxy(jType, InetSocketAddress.createUnresolved(host, port))
    }

    fun maskedDisplay(): String {
        val tag = if (country.isNotBlank() && !country.equals("AUTO", ignoreCase = true)) " [$country]" else ""
        return "${type.name.lowercase()}://$host:$port$tag"
    }
}

object ProxyParser {

    fun parseLine(rawLine: String, defaultCountry: String = "AUTO"): ProxySpec? {
        val trimmed = rawLine.trim()
        if (trimmed.isEmpty() || trimmed.startsWith("#")) return null
        val lower = trimmed.lowercase()
        if (lower == "off" || lower == "none" || lower == "direct") return null

        var rest = trimmed
        var type = ProxyType.HTTP

        when {
            lower.startsWith("socks5://") -> {
                type = ProxyType.SOCKS
                rest = trimmed.substring(9)
            }
            lower.startsWith("socks4://") -> {
                type = ProxyType.SOCKS
                rest = trimmed.substring(9)
            }
            lower.startsWith("socks://") -> {
                type = ProxyType.SOCKS
                rest = trimmed.substring(8)
            }
            lower.startsWith("https://") -> {
                type = ProxyType.HTTP
                rest = trimmed.substring(8)
            }
            lower.startsWith("http://") -> {
                type = ProxyType.HTTP
                rest = trimmed.substring(7)
            }
        }

        rest = rest.substringBefore("/").trim()
        if (rest.isEmpty()) return null

        var user: String? = null
        var pass: String? = null
        var hostPort = rest

        if (rest.contains("@")) {
            val authPart = rest.substringBeforeLast("@")
            hostPort = rest.substringAfterLast("@").trim()
            if (authPart.contains(":")) {
                user = authPart.substringBefore(":")
                pass = authPart.substringAfter(":")
            } else if (authPart.isNotEmpty()) {
                user = authPart
                pass = ""
            }
        } else {
            // Support host:port:user:pass shorthand
            val colonParts = rest.split(":")
            if (colonParts.size == 4 && colonParts[1].toIntOrNull() in 1..65535) {
                val h = colonParts[0].trim()
                val p = colonParts[1].toInt()
                val u = colonParts[2].trim()
                val pw = colonParts[3].trim()
                if (h.isNotEmpty()) {
                    return ProxySpec(trimmed, type, h, p, u.ifEmpty { null }, pw.ifEmpty { null }, defaultCountry)
                }
            }
        }

        val lastColon = hostPort.lastIndexOf(':')
        if (lastColon <= 0 || lastColon >= hostPort.length - 1) return null
        val host = hostPort.substring(0, lastColon).trim().removeSurrounding("[", "]")
        val port = hostPort.substring(lastColon + 1).trim().toIntOrNull() ?: return null
        if (host.isEmpty() || port !in 1..65535) return null

        return ProxySpec(
            raw = trimmed,
            type = type,
            host = host,
            port = port,
            username = user,
            password = pass,
            country = defaultCountry
        )
    }

    fun parsePool(rawText: String, defaultCountry: String = "AUTO"): List<ProxySpec> {
        if (rawText.isBlank()) return emptyList()
        return rawText
            .split('\n', '\r', ',', ';')
            .mapNotNull { parseLine(it, defaultCountry) }
            .distinctBy { "${it.type}:${it.host}:${it.port}:${it.username.orEmpty()}" }
    }
}

class ProxyRotationManager {
    private val lock = Any()
    private val rrIndex = AtomicInteger(0)
    private val cooldownUntilMap = ConcurrentHashMap<String, Long>()

    @Volatile private var cloudEnabled: Boolean = false
    @Volatile private var cloudPool: List<ProxySpec> = emptyList()
    @Volatile private var autoEnabled: Boolean = true
    @Volatile private var preferredCountry: String = "AUTO"
    @Volatile private var autoPool: List<ProxySpec> = emptyList()
    @Volatile private var localRaw: String = ""
    @Volatile private var localPool: List<ProxySpec> = emptyList()
    @Volatile private var lastActiveRouteLabel: String = "Direct (Auto)"
    @Volatile private var lastWorkingRoute: ProxySpec? = null

    fun updateCloudConfig(
        enabled: Boolean,
        rawList: String,
        autoProxyEnabled: Boolean = true,
        country: String = "AUTO"
    ) {
        synchronized(lock) {
            cloudEnabled = enabled
            autoEnabled = autoProxyEnabled
            preferredCountry = normalizeCountry(country)
            cloudPool = if (enabled) ProxyParser.parsePool(rawList, preferredCountry) else emptyList()
        }
    }

    fun updateAutoProxyPool(proxies: List<ProxySpec>) {
        synchronized(lock) {
            autoPool = proxies.distinctBy { it.uniqueKey() }
        }
    }

    fun setPreferredCountry(country: String) {
        synchronized(lock) {
            preferredCountry = normalizeCountry(country)
            autoPool = emptyList()
            lastWorkingRoute = null
            cooldownUntilMap.clear()
        }
    }

    fun getPreferredCountry(): String = preferredCountry

    fun isAutoProxyEnabled(): Boolean = autoEnabled && !isForceDirect()

    fun updateLocalOverride(rawInput: String) {
        synchronized(lock) {
            localRaw = rawInput.trim()
            lastWorkingRoute = null
            localPool = if (localRaw.equals("off", ignoreCase = true) || localRaw.equals("direct", ignoreCase = true)) {
                emptyList()
            } else {
                ProxyParser.parsePool(localRaw)
            }
        }
    }

    fun isForceDirect(): Boolean =
        localRaw.equals("off", ignoreCase = true) || localRaw.equals("direct", ignoreCase = true)

    fun markProxySuccess(proxy: ProxySpec?) {
        if (proxy == null) {
            lastWorkingRoute = null
            lastActiveRouteLabel = "Direct (Verified)"
            return
        }
        cooldownUntilMap.remove(proxy.uniqueKey())
        lastWorkingRoute = proxy
        lastActiveRouteLabel = proxy.maskedDisplay()
    }

    fun markProxyFailed(proxy: ProxySpec?) {
        if (proxy == null) return
        if (lastWorkingRoute?.uniqueKey() == proxy.uniqueKey()) {
            lastWorkingRoute = null
        }
        // Cooldown dead/blocked proxy for 5 minutes so rotation advances cleanly
        cooldownUntilMap[proxy.uniqueKey()] = System.currentTimeMillis() + 300_000L
    }

    fun clearCooldowns() {
        cooldownUntilMap.clear()
    }

    fun activePool(): List<ProxySpec> = synchronized(lock) {
        if (isForceDirect()) return emptyList()
        val now = System.currentTimeMillis()
        val combined = linkedMapOf<String, ProxySpec>()
        localPool.forEach { combined[it.uniqueKey()] = it }
        if (cloudEnabled) {
            cloudPool.forEach { combined.putIfAbsent(it.uniqueKey(), it) }
        }
        if (autoEnabled) {
            autoPool.forEach { combined.putIfAbsent(it.uniqueKey(), it) }
        }
        combined.values.filter { spec ->
            val until = cooldownUntilMap[spec.uniqueKey()] ?: 0L
            now >= until
        }
    }

    /**
     * Returns rotated routes to try across guest generation and worker sessions:
     * prioritizes manual/cloud/last-working proxies, caps public auto-proxies per call at 2
     * so Direct (null) is always reached quickly without stalling.
     */
    fun candidateRoutes(): List<ProxySpec?> {
        val pool = activePool()
        if (pool.isEmpty()) return listOf(null)
        val hasExplicit = localPool.isNotEmpty() || (cloudEnabled && cloudPool.isNotEmpty())
        val maxProxiesPerCall = if (hasExplicit) pool.size.coerceAtMost(3) else pool.size.coerceAtMost(2)
        val ordered = ArrayList<ProxySpec?>(maxProxiesPerCall + 2)
        val working = lastWorkingRoute
        if (working != null && pool.any { it.uniqueKey() == working.uniqueKey() }) {
            ordered.add(working)
        }
        val start = Math.floorMod(rrIndex.getAndIncrement(), pool.size)
        for (i in 0 until pool.size) {
            if (ordered.size >= maxProxiesPerCall) break
            val cand = pool[(start + i) % pool.size]
            if (ordered.none { it?.uniqueKey() == cand.uniqueKey() }) {
                ordered.add(cand)
            }
        }
        ordered.add(null) // Direct fallback always guaranteed
        return ordered
    }

    fun preferredSocksProxyOrNull(): ProxySpec? {
        val pool = activePool()
        if (pool.isEmpty()) return null
        val socks = pool.filter { it.type == ProxyType.SOCKS }
        if (socks.isEmpty()) return null
        val idx = Math.floorMod(rrIndex.get(), socks.size)
        return socks[idx]
    }

    fun autoPoolCount(): Int = synchronized(lock) { autoPool.size }

    fun lastRouteLabel(): String = lastActiveRouteLabel

    fun statusSummary(): String {
        if (isForceDirect()) return "Direct (Local Override)"
        val localCount = localPool.size
        val cloudCount = if (cloudEnabled) cloudPool.size else 0
        val autoCount = if (autoEnabled) autoPool.size else 0
        val ccTag = if (preferredCountry == "AUTO") "Auto-Country" else preferredCountry
        return when {
            localCount > 0 -> "Local ($localCount)" + if (cloudCount + autoCount > 0) " + Pool (${cloudCount + autoCount})" else ""
            cloudCount > 0 && autoCount > 0 -> "Cloud ($cloudCount) + $ccTag ($autoCount)"
            cloudCount > 0 -> "Cloud Proxy ($cloudCount)"
            autoCount > 0 -> "$ccTag Proxy ($autoCount live)"
            autoEnabled -> "$ccTag (Ready + Direct)"
            else -> "Direct (Auto)"
        }
    }

    companion object {
        fun normalizeCountry(raw: String): String {
            val clean = raw.trim().uppercase()
            return when (clean) {
                "", "AUTO", "REGION" -> "AUTO"
                "IND", "INDIA" -> "IN"
                "BD", "BANGLADESH" -> "BD"
                "ALL", "ANY", "GLOBAL" -> "ALL"
                else -> clean.take(8)
            }
        }
    }
}
