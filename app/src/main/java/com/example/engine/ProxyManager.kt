package com.example.engine

import java.net.InetSocketAddress
import java.net.Proxy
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
    val password: String? = null
) {
    fun toJavaProxy(): Proxy {
        val jType = when (type) {
            ProxyType.HTTP -> Proxy.Type.HTTP
            ProxyType.SOCKS -> Proxy.Type.SOCKS
        }
        return Proxy(jType, InetSocketAddress.createUnresolved(host, port))
    }

    fun maskedDisplay(): String = "${type.name.lowercase()}://$host:$port"
}

object ProxyParser {

    fun parseLine(rawLine: String): ProxySpec? {
        val trimmed = rawLine.trim()
        if (trimmed.isEmpty()) return null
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
                    return ProxySpec(trimmed, type, h, p, u.ifEmpty { null }, pw.ifEmpty { null })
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
            password = pass
        )
    }

    fun parsePool(rawText: String): List<ProxySpec> {
        if (rawText.isBlank()) return emptyList()
        return rawText
            .split('\n', '\r', ',', ';')
            .mapNotNull { parseLine(it) }
            .distinctBy { "${it.type}:${it.host}:${it.port}:${it.username.orEmpty()}" }
    }
}

class ProxyRotationManager {
    private val lock = Any()
    private val rrIndex = AtomicInteger(0)

    @Volatile private var cloudEnabled: Boolean = false
    @Volatile private var cloudPool: List<ProxySpec> = emptyList()
    @Volatile private var localRaw: String = ""
    @Volatile private var localPool: List<ProxySpec> = emptyList()

    fun updateCloudConfig(enabled: Boolean, rawList: String) {
        synchronized(lock) {
            cloudEnabled = enabled
            cloudPool = if (enabled) ProxyParser.parsePool(rawList) else emptyList()
        }
    }

    fun updateLocalOverride(rawInput: String) {
        synchronized(lock) {
            localRaw = rawInput.trim()
            localPool = if (localRaw.equals("off", ignoreCase = true) || localRaw.equals("direct", ignoreCase = true)) {
                emptyList()
            } else {
                ProxyParser.parsePool(localRaw)
            }
        }
    }

    fun isForceDirect(): Boolean =
        localRaw.equals("off", ignoreCase = true) || localRaw.equals("direct", ignoreCase = true)

    fun activePool(): List<ProxySpec> = synchronized(lock) {
        if (isForceDirect()) return emptyList()
        val combined = linkedMapOf<String, ProxySpec>()
        localPool.forEach { combined["${it.type}:${it.host}:${it.port}"] = it }
        if (cloudEnabled) {
            cloudPool.forEach { combined.putIfAbsent("${it.type}:${it.host}:${it.port}", it) }
        }
        combined.values.toList()
    }

    /**
     * Returns ordered list of routes to try:
     * - If local or cloud proxies are active: rotated proxies first, then null (Direct fallback).
     * - Otherwise: listOf(null) (Direct).
     */
    fun candidateRoutes(): List<ProxySpec?> {
        val pool = activePool()
        if (pool.isEmpty()) return listOf(null)
        val start = Math.floorMod(rrIndex.getAndIncrement(), pool.size)
        val ordered = ArrayList<ProxySpec?>(pool.size + 1)
        for (i in pool.indices) {
            ordered.add(pool[(start + i) % pool.size])
        }
        ordered.add(null) // Always keep Direct as final fallback so user is never bricked by a dead proxy
        return ordered
    }

    fun preferredSocksProxyOrNull(): ProxySpec? =
        activePool().firstOrNull { it.type == ProxyType.SOCKS }

    fun statusSummary(): String {
        if (isForceDirect()) return "Direct (Local Override)"
        val localCount = localPool.size
        val cloudCount = if (cloudEnabled) cloudPool.size else 0
        return when {
            localCount > 0 && cloudCount > 0 -> "Local ($localCount) + Cloud ($cloudCount)"
            localCount > 0 -> "Local Proxy ($localCount)"
            cloudCount > 0 -> "Cloud Proxy ($cloudCount)"
            else -> "Direct (Auto)"
        }
    }
}
