package com.example.engine

import org.json.JSONObject

enum class EngineStatus(val pillLabel: String, val consoleHeader: String) {
    IDLE("Ready", "IDLE"),
    WAITING_INPUT("Input", "INPUT"),
    RUNNING("Running", "LIVE"),
    PAUSED("Stopped", "IDLE")
}

enum class WizardStep {
    NONE,
    MODE_SELECT,
    REGION_SELECT,
    CLAN_INPUT
}

enum class ConsoleLogLevel {
    INFO,
    SUCCESS,
    WARNING,
    ERROR,
    COMMAND
}

data class ConsoleLogEntry(
    val id: Long,
    val time: String,
    val message: String,
    val level: ConsoleLogLevel
)

data class BotAccountRecord(
    val uid: String,
    val password: String,
    val accountId: String,
    val name: String,
    val region: String,
    val level: Int = 2,
    val exp: Int = 48,
    val deviceId: String = "",
    val clientIp: String = "",
    val clanId: String = "",
    val jwtToken: String = "",
    val accessToken: String = "",
    val serverUrl: String = "",
    val functionalAddrs: String = "202.81.106.94:39699",
    val informationalAddrs: String = "202.81.106.13:39801",
    val serverTime: Long = 0L,
    val aesAkHex: String = "",
    val ivIHex: String = "",
    val serverName: String = ""
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("uid", uid)
        put("password", password)
        put("account_id", accountId)
        put("name", name)
        put("region", region)
        put("server", serverName.ifBlank { if (region.equals("IND", ignoreCase = true)) "INDIA" else "BANGLADESH" })
        put("level", level)
        put("exp", exp)
        if (deviceId.isNotBlank()) put("device_id", deviceId)
        if (clientIp.isNotBlank()) put("ip", clientIp)
        if (clanId.isNotBlank()) put("clan_id", clanId)
        if (jwtToken.isNotBlank()) put("jwt_token", jwtToken)
        if (accessToken.isNotBlank()) put("access_token", accessToken)
        if (serverUrl.isNotBlank()) put("server_url", serverUrl)
        if (functionalAddrs.isNotBlank()) put("functional_addrs", functionalAddrs)
        if (informationalAddrs.isNotBlank()) put("informational_addrs", informationalAddrs)
        if (serverTime > 0L) put("server_time", serverTime)
        if (aesAkHex.isNotBlank()) put("aes_ak", aesAkHex)
        if (ivIHex.isNotBlank()) put("iv_i", ivIHex)
    }

    companion object {
        fun fromJson(obj: JSONObject): BotAccountRecord? {
            val uid = obj.optString("uid", "").trim()
            val pwd = obj.optString("password", "").trim()
            if (uid.isEmpty() || pwd.isEmpty()) return null
            val srv = obj.optString("server", "").trim().uppercase()
            val rawRegion = obj.optString("region", "").trim().uppercase()
            val reg = when {
                rawRegion == "IND" || rawRegion == "IN" || srv == "INDIA" -> "IND"
                rawRegion.isNotBlank() -> rawRegion
                else -> "BD"
            }
            return BotAccountRecord(
                uid = uid,
                password = pwd,
                accountId = obj.optString("account_id", uid).ifBlank { uid },
                name = obj.optString("nickname", obj.optString("name", "SRx_$uid")).ifBlank { "SRx_$uid" },
                region = reg,
                level = obj.optInt("level", 2).coerceAtLeast(1),
                exp = obj.optInt("exp", 48).coerceAtLeast(0),
                deviceId = obj.optString("device_id", ""),
                clientIp = obj.optString("ip", ""),
                clanId = obj.optString("clan_id", ""),
                jwtToken = obj.optString("jwt_token", obj.optString("token", "")),
                accessToken = obj.optString("access_token", ""),
                serverUrl = obj.optString("server_url", ""),
                functionalAddrs = obj.optString("functional_addrs", "202.81.106.94:39699"),
                informationalAddrs = obj.optString("informational_addrs", "202.81.106.13:39801"),
                serverTime = obj.optLong("server_time", 0L),
                aesAkHex = obj.optString("aes_ak", ""),
                ivIHex = obj.optString("iv_i", ""),
                serverName = srv.ifBlank { if (reg == "IND") "INDIA" else "BANGLADESH" }
            )
        }
    }
}

data class BotSession(
    val authUid: String,
    val password: String,
    val accountId: Long,
    val nickname: String,
    val region: String,
    val level: Int,
    val exp: Int,
    val likes: Int,
    val openId: String,
    val accessToken: String,
    val platform: String,
    val jwtToken: String,
    val serverTime: Long,
    val aesKey: ByteArray,
    val iv: ByteArray,
    val functionalAddrs: String,
    val informationalAddrs: String,
    val releaseVersion: String,
    val clientVersion: String,
    val serverUrl: String,
    val loginHost: String,
    val loginPayloadData: ByteArray
)

data class BotWorkerSnapshot(
    val uid: String,
    val nickname: String,
    val region: String,
    val squadIndex: Int,
    val role: String,
    val status: String,
    val level: Int,
    val exp: Int,
    val matchesCompleted: Int,
    val activeMatches: Int
)

data class ConsoleUiSnapshot(
    val engineStatus: EngineStatus = EngineStatus.IDLE,
    val wizardStep: WizardStep = WizardStep.NONE,
    val activeRegion: String = "BD",
    val activeClanId: String = "",
    val proxyStatus: String = "Auto-Country (Ready + Direct)",
    val proxyCountry: String = "AUTO",
    val aiAutoFixEnabled: Boolean = true,
    val aiStatusSummary: String = "AI Guardian: Standby",
    val cloudConfigVersion: Long = 1L,
    val cloudWorkspaceStatus: String = "Cloud: Connecting...",
    val gloryCount: Int = 0,
    val matchesStarted: Int = 0,
    val matchesCompleted: Int = 0,
    val activeUdpMatches: Int = 0,
    val totalAccountsCount: Int = 0,
    val activeSquadCount: Int = 0,
    val workers: List<BotWorkerSnapshot> = emptyList(),
    val logs: List<ConsoleLogEntry> = emptyList()
)
