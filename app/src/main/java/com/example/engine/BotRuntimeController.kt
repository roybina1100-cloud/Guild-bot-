package com.example.engine

import android.content.Context
import android.os.Build
import com.example.ai.AiAutoFixAgent
import com.example.ai.AiFixAction
import com.example.ai.AiFixResult
import com.example.ai.RuntimeHealthReport
import com.example.data.AppConfigDoc
import com.example.security.CryptoVault
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.random.Random

class BotRuntimeController private constructor(private val appContext: Context) {

    companion object {
        @Volatile
        private var INSTANCE: BotRuntimeController? = null

        fun getInstance(context: Context): BotRuntimeController {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: BotRuntimeController(context.applicationContext).also { INSTANCE = it }
            }
        }

        private const val TEAM_SIZE = 4
        private const val START_MATCH_INTERVAL_MS = 2200L
        private const val NEW_MATCH_DELAY_MS = 2000L
        private const val MATCH_SEARCH_TIMEOUT_MS = 45_000L
        private const val MATCH_IDLE_TIMEOUT_MS = 120_000L
        private const val MAX_MATCH_DURATION_MS = 1_500_000L
        private const val MAX_CONCURRENT_MATCHES = 0 // Unlimited parallel matches
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val proxyManager = ProxyRotationManager()
    private val httpClient = GarenaHttpClient(appContext, proxyManager)
    private val aiAgent = AiAutoFixAgent()
    private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.US)

    private val _state = MutableStateFlow(ConsoleUiSnapshot())
    val state: StateFlow<ConsoleUiSnapshot> = _state.asStateFlow()

    private val logSeq = AtomicLong(1L)
    private val gloryMutex = Mutex()
    private val accountSaveMutex = Mutex()
    private val clanMutex = Mutex()
    private val recentErrorsBuffer = ArrayDeque<String>(16)

    private var masterRunJob: Job? = null
    private var aiWatchdogJob: Job? = null
    private var selectedModeOption: Int = 3
    private var configuredRegion: String = "BD"
    private var configuredClanId: String = ""
    @Volatile private var aiAutoFixEnabled: Boolean = true
    @Volatile private var lastAiFixRunAtMs: Long = 0L
    @Volatile private var lastAppliedConfigVersion: Long = -1L
    @Volatile var cloudSyncCallback: ((reason: String) -> Unit)? = null

    private val workerSnapshots = ConcurrentHashMap<String, BotWorkerSnapshot>()
    private val activeUdpMatchesCounter = AtomicInteger(0)
    private val matchesStartedCounter = AtomicInteger(0)
    private val matchesCompletedCounter = AtomicInteger(0)

    private data class PeerHandle(
        val accountId: String,
        val output: OutputStream,
        val writeLock: Any = Any()
    )

    private class SquadCoordinatorState(val squadIndex: Int) {
        val lock = Mutex()
        val peers = LinkedHashMap<String, PeerHandle>()
        val knownUids = linkedSetOf<String>()
        val members = linkedSetOf<String>()
        val confirmedMembers = linkedSetOf<String>()
        val lastAcceptAt = HashMap<String, Long>()
        @Volatile var fixedLeader: String? = null
        @Volatile var leaderUid: String? = null
        @Volatile var epoch: Int = 0
        @Volatile var searching: Boolean = false
        @Volatile var searchStartedAtMs: Long = 0L
        @Volatile var teamCode: String? = null

        suspend fun triggerRestart(reason: String, onLog: (String) -> Unit) {
            lock.withLock {
                epoch += 1
                searching = false
                searchStartedAtMs = 0L
                teamCode = null
                lastAcceptAt.clear()
                members.clear()
                confirmedMembers.clear()
                if (fixedLeader != null) {
                    leaderUid = fixedLeader
                }
            }
            onLog("🔄 [SQUAD-$squadIndex] $reason (cycle #$epoch)")
        }
    }

    init {
        val autoCreated = runCatching { CryptoVault.ensureRuntimeSandboxInitialized(appContext) }
            .getOrDefault(emptyList())
        val initialGlory = runCatching { CryptoVault.loadGloryCount(appContext) }.getOrDefault(0)
        val initialAccounts = loadVaultAccounts().size
        httpClient.diagListener = { msg, isErr ->
            if (isErr) {
                recordRuntimeError(msg)
            }
            appendLog("  ↳ $msg", if (isErr) ConsoleLogLevel.WARNING else ConsoleLogLevel.INFO)
        }
        val bootLogs = mutableListOf(
            ConsoleLogEntry(
                id = logSeq.getAndIncrement(),
                time = timeFmt.format(Date()),
                message = "~/sr-termhost $ ready — tap START or run 'python main.py'",
                level = ConsoleLogLevel.INFO
            )
        )
        if (autoCreated.isNotEmpty()) {
            bootLogs.add(
                ConsoleLogEntry(
                    id = logSeq.getAndIncrement(),
                    time = timeFmt.format(Date()),
                    message = "[✓] Auto-initialized sandbox files: ${autoCreated.joinToString(", ")}",
                    level = ConsoleLogLevel.SUCCESS
                )
            )
        }
        _state.value = ConsoleUiSnapshot(
            engineStatus = EngineStatus.IDLE,
            wizardStep = WizardStep.NONE,
            activeRegion = configuredRegion,
            activeClanId = configuredClanId,
            proxyStatus = proxyManager.statusSummary(),
            proxyCountry = proxyManager.getPreferredCountry(),
            aiAutoFixEnabled = aiAutoFixEnabled,
            aiStatusSummary = "AI Guardian: Monitoring",
            cloudConfigVersion = 1L,
            cloudWorkspaceStatus = "Cloud: Connecting...",
            gloryCount = initialGlory,
            totalAccountsCount = initialAccounts,
            logs = bootLogs
        )
        startAiGuardianWatchdog()
    }

    fun updateCloudWorkspaceStatus(status: String) {
        _state.update { it.copy(cloudWorkspaceStatus = status) }
    }

    fun reloadFromVaultAfterCloudMerge() {
        val glory = runCatching { CryptoVault.loadGloryCount(appContext) }.getOrDefault(_state.value.gloryCount)
        val accCount = loadVaultAccounts().size
        _state.update {
            it.copy(
                gloryCount = glory,
                totalAccountsCount = accCount
            )
        }
    }

    private fun recordRuntimeError(msg: String) {
        synchronized(recentErrorsBuffer) {
            if (recentErrorsBuffer.size >= 12) recentErrorsBuffer.removeFirst()
            recentErrorsBuffer.addLast(msg.take(180))
        }
    }

    fun appendLog(message: String, level: ConsoleLogLevel = ConsoleLogLevel.INFO) {
        if (level == ConsoleLogLevel.ERROR) {
            recordRuntimeError(message)
        }
        val entry = ConsoleLogEntry(
            id = logSeq.getAndIncrement(),
            time = timeFmt.format(Date()),
            message = message,
            level = level
        )
        _state.update { cur ->
            val updated = (cur.logs + entry).takeLast(350)
            cur.copy(logs = updated)
        }
    }

    private fun startAiGuardianWatchdog() {
        aiWatchdogJob?.cancel()
        aiWatchdogJob = scope.launch {
            delay(4_500L)
            if (aiAutoFixEnabled) {
                runAiHealthCheckAndFix(reason = "Startup APK & Runtime Check", silentHealthy = true)
            }
            while (isActive) {
                delay(90_000L)
                if (aiAutoFixEnabled) {
                    val hasRecentErrors = synchronized(recentErrorsBuffer) { recentErrorsBuffer.isNotEmpty() }
                    if (hasRecentErrors || _state.value.engineStatus == EngineStatus.RUNNING) {
                        runAiHealthCheckAndFix(reason = "Scheduled APK & Route Guardian", silentHealthy = true)
                    }
                }
            }
        }
    }

    suspend fun runAiHealthCheckAndFix(reason: String, silentHealthy: Boolean = false) {
        if (!aiAutoFixEnabled && silentHealthy) return
        val now = System.currentTimeMillis()
        if (silentHealthy && (now - lastAiFixRunAtMs) < 15_000L) return
        lastAiFixRunAtMs = now

        _state.update { it.copy(aiStatusSummary = "AI Checking ($reason)...") }
        val vaultOk = runCatching { CryptoVault.loadGloryCount(appContext); true }.getOrDefault(false)
        val dnsDiag = httpClient.checkEndpointHealth()
        val errorsCopy = synchronized(recentErrorsBuffer) { recentErrorsBuffer.toList() }
        val dnsHealthy = !dnsDiag.contains("ERR")

        if (silentHealthy && errorsCopy.isEmpty() && vaultOk) {
            val statusMsg = if (dnsHealthy) {
                "AI Guardian: Healthy (Vault + DNS OK)"
            } else {
                "AI Guardian: Offline (Local .enc ready)"
            }
            _state.update { it.copy(aiStatusSummary = statusMsg) }
            return
        }

        val cfg = httpClient.getCloudConfig()

        val report = RuntimeHealthReport(
            sdkInt = Build.VERSION.SDK_INT,
            abiInfo = Build.SUPPORTED_ABIS.joinToString(","),
            vaultVerified = vaultOk,
            region = configuredRegion,
            releaseVersion = cfg.releaseVersion,
            gameVersion = cfg.gameVersion,
            loginUrl = cfg.loginUrl,
            gopUrl = cfg.gopUrl,
            proxyStatus = proxyManager.statusSummary(),
            preferredCountry = proxyManager.getPreferredCountry(),
            liveProxyCount = proxyManager.activePool().size,
            dnsDiagnostics = dnsDiag,
            recentErrors = errorsCopy
        )

        when (val result = aiAgent.diagnoseAndRecommend(report)) {
            is AiFixResult.Success -> {
                val plan = result.plan
                var appliedDetail = "No change needed"
                when (plan.action) {
                    AiFixAction.REFRESH_COUNTRY_PROXIES -> {
                        proxyManager.clearCooldowns()
                        val pool = AutoProxyHarvester.refreshIfNeeded(proxyManager, configuredRegion, force = true)
                        appliedDetail = "Refreshed ${pool.size} live proxies"
                    }
                    AiFixAction.ROTATE_PROXY_COUNTRY -> {
                        val nextCc = ProxyRotationManager.normalizeCountry(plan.targetCountry)
                        proxyManager.setPreferredCountry(nextCc)
                        val pool = AutoProxyHarvester.refreshIfNeeded(proxyManager, configuredRegion, force = true)
                        appliedDetail = "Switched country -> $nextCc (${pool.size} proxies)"
                    }
                    AiFixAction.SWITCH_TO_DIRECT_ROUTE -> {
                        proxyManager.updateLocalOverride("direct")
                        appliedDetail = "Switched to Direct route"
                    }
                    AiFixAction.CLEAR_DNS_AND_VERSION_CACHE -> {
                        httpClient.clearCaches()
                        proxyManager.clearCooldowns()
                        appliedDetail = "Cleared DNS & version caches"
                    }
                    AiFixAction.INCREASE_RETRY_BACKOFF -> {
                        httpClient.retryBackoffMs = plan.backoffMs
                        appliedDetail = "Retry backoff -> ${plan.backoffMs}ms"
                    }
                    AiFixAction.SWITCH_LOGIN_MIRROR -> {
                        val mirror = plan.overrideLoginUrl.ifBlank { "https://loginbp.ggpolarbear.com/" }
                        httpClient.updateCloudConfig(cfg.copy(loginUrl = mirror))
                        appliedDetail = "Login host -> $mirror"
                    }
                    AiFixAction.NO_ACTION -> {
                        appliedDetail = "All APK & engine checks healthy"
                    }
                }
                synchronized(recentErrorsBuffer) { recentErrorsBuffer.clear() }
                val summary = "AI: ${plan.summaryForUser.take(48)}"
                _state.update {
                    it.copy(
                        proxyStatus = proxyManager.statusSummary(),
                        proxyCountry = proxyManager.getPreferredCountry(),
                        aiStatusSummary = summary
                    )
                }
                if (plan.action != AiFixAction.NO_ACTION || !silentHealthy) {
                    appendLog(
                        "🤖 [AI AUTO-FIX] ${plan.diagnosis} → $appliedDetail",
                        if (plan.action == AiFixAction.NO_ACTION) ConsoleLogLevel.SUCCESS else ConsoleLogLevel.WARNING
                    )
                }
            }
            is AiFixResult.Error -> {
                _state.update { it.copy(aiStatusSummary = "AI Err: ${result.message.take(42)}") }
                if (!silentHealthy) {
                    appendLog("🤖 [AI DIAGNOSTIC] ${result.message}", ConsoleLogLevel.WARNING)
                }
            }
        }
    }

    fun applyCloudConfig(cfg: AppConfigDoc) {
        val prevAi = aiAutoFixEnabled
        aiAutoFixEnabled = cfg.aiAutoFixEnabled
        proxyManager.updateCloudConfig(
            enabled = cfg.proxyEnabled,
            rawList = cfg.proxyList,
            autoProxyEnabled = cfg.autoProxyEnabled,
            country = cfg.proxyCountry
        )
        httpClient.updateCloudConfig(
            CloudEngineConfig(
                releaseVersion = cfg.releaseVersion.ifBlank { GarenaProto.RELEASE_VERSION },
                gameVersion = cfg.gameVersion.ifBlank { GarenaProto.DEFAULT_GAME_VERSION },
                loginUrl = cfg.loginUrl.ifBlank { "https://loginbp.ppmainecoonghj.com/" },
                gopUrl = cfg.gopUrl.ifBlank { "https://100067.connect.garena.com" },
                defaultBio = cfg.defaultBio.ifBlank { GarenaProto.DEFAULT_BIO },
                nickPrefix = cfg.nickPrefix.ifBlank { GarenaProto.DEFAULT_NICK_PREFIX }
            )
        )
        val summary = proxyManager.statusSummary()
        _state.update {
            it.copy(
                proxyStatus = summary,
                proxyCountry = proxyManager.getPreferredCountry(),
                aiAutoFixEnabled = cfg.aiAutoFixEnabled,
                aiStatusSummary = if (cfg.aiAutoFixEnabled) {
                    if (it.aiStatusSummary.startsWith("AI Disabled")) "AI Guardian: Active" else it.aiStatusSummary
                } else {
                    "AI Disabled by Admin"
                },
                cloudConfigVersion = cfg.configVersion
            )
        }
        if (lastAppliedConfigVersion >= 0L && (cfg.configVersion != lastAppliedConfigVersion || prevAi != cfg.aiAutoFixEnabled)) {
            appendLog(
                "☁️ Online config synced (v${cfg.configVersion} | Proxy: $summary | AI Auto-Fix: ${if (cfg.aiAutoFixEnabled) "ON" else "OFF"})",
                ConsoleLogLevel.SUCCESS
            )
        }
        lastAppliedConfigVersion = cfg.configVersion
    }

    fun applyLocalProxy(rawProxy: String) {
        proxyManager.updateLocalOverride(rawProxy)
        val summary = proxyManager.statusSummary()
        _state.update { it.copy(proxyStatus = summary) }
    }

    fun applyLocalCountry(country: String) {
        proxyManager.setPreferredCountry(country)
        _state.update {
            it.copy(
                proxyCountry = proxyManager.getPreferredCountry(),
                proxyStatus = proxyManager.statusSummary()
            )
        }
        scope.launch {
            val pool = AutoProxyHarvester.refreshIfNeeded(proxyManager, configuredRegion, force = true)
            _state.update { it.copy(proxyStatus = proxyManager.statusSummary()) }
            appendLog(
                "🌐 Auto-Country proxy pool [${proxyManager.getPreferredCountry()}] -> ${pool.size} live proxies ready",
                ConsoleLogLevel.SUCCESS
            )
        }
    }

    fun setConfiguredRegionAndClan(region: String, clanId: String) {
        configuredRegion = if (region.equals("IND", ignoreCase = true)) "IND" else "BD"
        configuredClanId = clanId.trim()
        _state.update {
            it.copy(
                activeRegion = configuredRegion,
                activeClanId = configuredClanId
            )
        }
    }

    fun beginStartWizard(defaultRegion: String, defaultClanId: String) {
        if (masterRunJob?.isActive == true) {
            appendLog("Engine already running. Tap RESTART or STOP first.", ConsoleLogLevel.WARNING)
            return
        }
        val autoCreated = runCatching { CryptoVault.ensureRuntimeSandboxInitialized(appContext) }
            .getOrDefault(emptyList())
        configuredRegion = if (defaultRegion.equals("IND", ignoreCase = true)) "IND" else "BD"
        configuredClanId = defaultClanId.trim()
        val vaultCount = loadVaultAccounts().size
        val glory = runCatching { CryptoVault.loadGloryCount(appContext) }.getOrDefault(_state.value.gloryCount)
        val scriptCount = runCatching { CryptoVault.getScriptManifestSummary(appContext).size }.getOrDefault(10)

        _state.update {
            it.copy(
                engineStatus = EngineStatus.WAITING_INPUT,
                wizardStep = WizardStep.MODE_SELECT,
                activeRegion = configuredRegion,
                activeClanId = configuredClanId,
                gloryCount = glory,
                totalAccountsCount = vaultCount
            )
        }
        appendLog("~/sr-termhost $ python3 main.py", ConsoleLogLevel.COMMAND)
        if (autoCreated.isNotEmpty()) {
            appendLog("[✓] Auto-created sandbox files: ${autoCreated.joinToString(", ")}", ConsoleLogLevel.SUCCESS)
        }
        appendLog("[✓] Runtime check: requests, pycryptodome, protobuf, socks5 -> OK (sandboxed)", ConsoleLogLevel.INFO)
        appendLog("[✓] Encrypted container: sr_vault.bin ($scriptCount modules) [AES-256-GCM] | Bots: $vaultCount | Glory: $glory", ConsoleLogLevel.SUCCESS)
        appendLog("════════════════════════════════════════════", ConsoleLogLevel.INFO)
        appendLog("  main.py • SR BR RANK GLORY HOST", ConsoleLogLevel.SUCCESS)
        appendLog("  Proxy: ${proxyManager.statusSummary()} | AI Fix: ${if (aiAutoFixEnabled) "ON" else "OFF"}", ConsoleLogLevel.INFO)
        appendLog("════════════════════════════════════════════", ConsoleLogLevel.INFO)
        appendLog("Select main.py task (enter 1, 2, or 3):", ConsoleLogLevel.INFO)
        appendLog("  1) Create 4 Guest Accounts + Start (1 Squad)", ConsoleLogLevel.INFO)
        appendLog("  2) Create 8 Guest Accounts + Start (2 Squads)", ConsoleLogLevel.INFO)
        appendLog("  3) Start Existing Encrypted Vault Squads", ConsoleLogLevel.INFO)

        // Pre-warm live country proxies asynchronously while user picks mode
        scope.launch {
            val pool = AutoProxyHarvester.refreshIfNeeded(proxyManager, configuredRegion)
            _state.update { it.copy(proxyStatus = proxyManager.statusSummary()) }
            if (pool.isNotEmpty()) {
                appendLog("🌐 [main.py] Loaded ${pool.size} live ${proxyManager.getPreferredCountry()} proxies", ConsoleLogLevel.INFO)
            }
        }
    }

    fun launchAutoload(defaultRegion: String, defaultClanId: String) {
        if (masterRunJob?.isActive == true) {
            appendLog("Engine already running. Tap RESTART or STOP first.", ConsoleLogLevel.WARNING)
            return
        }
        val autoCreated = runCatching { CryptoVault.ensureRuntimeSandboxInitialized(appContext) }
            .getOrDefault(emptyList())
        configuredRegion = if (defaultRegion.equals("IND", ignoreCase = true)) "IND" else "BD"
        configuredClanId = defaultClanId.trim()
        selectedModeOption = 3
        _state.update {
            it.copy(
                wizardStep = WizardStep.NONE,
                activeRegion = configuredRegion,
                activeClanId = configuredClanId
            )
        }
        appendLog("~/sr-termhost $ python3 main.py --autoload", ConsoleLogLevel.COMMAND)
        if (autoCreated.isNotEmpty()) {
            appendLog("[✓] Auto-created sandbox files: ${autoCreated.joinToString(", ")}", ConsoleLogLevel.SUCCESS)
        }
        launchConfiguredEngine()
    }

    fun restartEngine(defaultRegion: String, defaultClanId: String) {
        stopEngine(silent = true)
        appendLog("↻ Restarting main.py runtime...", ConsoleLogLevel.WARNING)
        beginStartWizard(defaultRegion, defaultClanId)
    }

    fun stopEngine(silent: Boolean = false) {
        masterRunJob?.cancel()
        masterRunJob = null
        workerSnapshots.clear()
        activeUdpMatchesCounter.set(0)
        _state.update {
            it.copy(
                engineStatus = EngineStatus.PAUSED,
                wizardStep = WizardStep.NONE,
                activeUdpMatches = 0,
                activeSquadCount = 0,
                workers = emptyList()
            )
        }
        if (!silent) {
            appendLog("■ Engine stopped. All TCP gateways & UDP workers halted.", ConsoleLogLevel.ERROR)
        }
    }

    fun handleCommandInput(rawInput: String) {
        val cmd = rawInput.trim()
        if (cmd.isEmpty()) return
        appendLog("$ $cmd", ConsoleLogLevel.COMMAND)

        val currentStep = _state.value.wizardStep
        if (currentStep != WizardStep.NONE) {
            handleWizardInput(cmd, currentStep)
            return
        }

        val lower = cmd.lowercase()
        when {
            lower == "help" -> {
                appendLog(
                    "Commands: python main.py | python main.py --autoload | cloud | status | doctor | aifix | country <AUTO|BD|IN|SG|ID|US|ALL> | proxy <url|off|status> | region <BD|IND> | clan <id> | info | ls | accounts | clear | stop | restart",
                    ConsoleLogLevel.INFO
                )
            }
            lower == "python main.py" || lower == "python3 main.py" || lower == "main.py" || lower == "run" -> {
                beginStartWizard(configuredRegion, configuredClanId)
            }
            lower == "python main.py --autoload" || lower == "python3 main.py --autoload" || lower == "main.py --autoload" || lower == "--autoload" -> {
                launchAutoload(configuredRegion, configuredClanId)
            }
            lower == "cloud" || lower == "cloud sync" -> {
                appendLog("☁️ ${_state.value.cloudWorkspaceStatus} — triggering encrypted sync...", ConsoleLogLevel.INFO)
                cloudSyncCallback?.invoke("manual_console")
            }
            lower.startsWith("pip install") -> {
                appendLog("[✓] Checking Termux sandbox environment... all required modules satisfied.", ConsoleLogLevel.SUCCESS)
            }
            lower == "doctor" || lower == "aifix" || lower == "fix" -> {
                scope.launch {
                    if (!aiAutoFixEnabled) {
                        appendLog("🤖 AI Auto-Fix is currently disabled in Admin Panel. Running proxy & DNS refresh...", ConsoleLogLevel.WARNING)
                        val pool = AutoProxyHarvester.refreshIfNeeded(proxyManager, configuredRegion, force = true)
                        _state.update { it.copy(proxyStatus = proxyManager.statusSummary()) }
                        appendLog("🌐 DNS: ${httpClient.checkEndpointHealth()} | Proxies: ${pool.size}", ConsoleLogLevel.INFO)
                    } else {
                        runAiHealthCheckAndFix(reason = "Manual Console Check", silentHealthy = false)
                    }
                }
            }
            lower.startsWith("country ") -> {
                val cc = cmd.substringAfter(" ").trim().uppercase()
                applyLocalCountry(cc)
            }
            lower == "clear" -> {
                _state.update { it.copy(logs = emptyList()) }
            }
            lower == "ls" || lower == "dir" || lower == "files" -> {
                val modules = runCatching { CryptoVault.getScriptManifestSummary(appContext) }.getOrDefault(emptyList())
                val encFiles = runCatching { CryptoVault.getSandboxEncFiles(appContext) }.getOrDefault(emptyList())
                appendLog("🔐 Encrypted Modules in sr_vault.bin (${modules.size}) [AES-256-GCM SEALED]:", ConsoleLogLevel.INFO)
                modules.forEach { m ->
                    appendLog("  • ${m.name} (${m.bytes} B · sha256:${m.sha256Prefix}... [ENCRYPTED])", ConsoleLogLevel.INFO)
                }
                appendLog("💾 Sandbox Encrypted Store (.sr_sec_store, ${encFiles.size} files):", ConsoleLogLevel.INFO)
                encFiles.forEach { f ->
                    appendLog("  • $f", ConsoleLogLevel.INFO)
                }
            }
            lower == "info" || lower == "vault" -> {
                val cfg = httpClient.getCloudConfig()
                val s = _state.value
                val modules = runCatching { CryptoVault.getScriptManifestSummary(appContext) }.getOrDefault(emptyList())
                val encFiles = runCatching { CryptoVault.getSandboxEncFiles(appContext) }.getOrDefault(emptyList())
                appendLog("🔐 Vault: sr_vault.bin (${modules.size} encrypted modules) | .sr_sec_store (${encFiles.size} .enc files) [AES-256-GCM]", ConsoleLogLevel.INFO)
                appendLog("☁️ Config v${s.cloudConfigVersion} | ${s.cloudWorkspaceStatus} | Ver=${cfg.releaseVersion} (${cfg.gameVersion}) | Proxy=${s.proxyStatus} | AI=${if (aiAutoFixEnabled) "ON" else "OFF"}", ConsoleLogLevel.INFO)
            }
            lower.startsWith("cat ") || lower.startsWith("head ") || lower.startsWith("tail ") || lower.startsWith("strings ") -> {
                appendLog("🔒 Access denied: container encrypted (AES-256-GCM). Plaintext extraction disabled.", ConsoleLogLevel.WARNING)
            }
            lower == "proxy" || lower == "proxy status" -> {
                val pool = proxyManager.activePool()
                appendLog("🌐 Proxy Mode: ${proxyManager.statusSummary()} | Country=${proxyManager.getPreferredCountry()}", ConsoleLogLevel.INFO)
                if (pool.isNotEmpty()) {
                    pool.take(6).forEachIndexed { idx, p ->
                        appendLog("  #${idx + 1} ${p.maskedDisplay()}", ConsoleLogLevel.INFO)
                    }
                    if (pool.size > 6) appendLog("  ... +${pool.size - 6} more", ConsoleLogLevel.INFO)
                }
                appendLog("Usage: proxy <host:port | socks5://user:pass@host:port | off> | country <BD|IN|SG|AUTO|ALL>", ConsoleLogLevel.INFO)
            }
            lower == "proxy off" || lower == "proxy direct" -> {
                applyLocalProxy("off")
                appendLog("🌐 Local proxy set to Direct (Auto fallback)", ConsoleLogLevel.SUCCESS)
            }
            lower == "proxy clear" || lower == "proxy auto" -> {
                applyLocalProxy("")
                scope.launch {
                    val pool = AutoProxyHarvester.refreshIfNeeded(proxyManager, configuredRegion, force = true)
                    _state.update { it.copy(proxyStatus = proxyManager.statusSummary()) }
                    appendLog("🌐 Auto-Country proxy enabled (${pool.size} live)", ConsoleLogLevel.SUCCESS)
                }
            }
            lower.startsWith("proxy ") -> {
                val arg = cmd.substringAfter(" ").trim()
                val parsed = ProxyParser.parsePool(arg)
                if (parsed.isNotEmpty()) {
                    applyLocalProxy(arg)
                    appendLog("🌐 Proxy active: ${proxyManager.statusSummary()} -> ${parsed.first().maskedDisplay()}", ConsoleLogLevel.SUCCESS)
                } else {
                    appendLog("Invalid proxy. Examples: 1.2.3.4:8080, http://user:pass@host:port, socks5://host:1080", ConsoleLogLevel.WARNING)
                }
            }
            lower == "status" -> {
                val s = _state.value
                appendLog(
                    "Status=${s.engineStatus.pillLabel} | Region=${s.activeRegion} | Proxy=${s.proxyStatus} | AI=${s.aiStatusSummary} | " +
                        "Squads=${s.activeSquadCount} | LiveUDP=${s.activeUdpMatches} | Matches=${s.matchesCompleted} | Glory=${s.gloryCount}",
                    ConsoleLogLevel.INFO
                )
            }
            lower == "glory" -> {
                appendLog("Total Guild Glory Earned: ${_state.value.gloryCount}", ConsoleLogLevel.SUCCESS)
            }
            lower == "accounts" -> {
                val list = loadVaultAccounts()
                appendLog("Encrypted Vault contains ${list.size} bot identities (credentials locked).", ConsoleLogLevel.INFO)
                list.take(8).forEachIndexed { idx, acc ->
                    appendLog("  #${idx + 1} ${acc.name} [${acc.region}] ID=${acc.accountId} Lv.${acc.level}", ConsoleLogLevel.INFO)
                }
                if (list.size > 8) {
                    appendLog("  ... +${list.size - 8} more encrypted records", ConsoleLogLevel.INFO)
                }
            }
            lower.startsWith("region ") -> {
                val arg = cmd.substringAfter(" ").trim().uppercase()
                if (arg == "BD" || arg == "IND") {
                    configuredRegion = arg
                    _state.update { it.copy(activeRegion = arg) }
                    appendLog("Target server region set to $arg", ConsoleLogLevel.SUCCESS)
                } else {
                    appendLog("Supported regions: BD, IND", ConsoleLogLevel.WARNING)
                }
            }
            lower.startsWith("clan ") -> {
                val arg = cmd.substringAfter(" ").trim()
                if (arg == "0" || arg.equals("none", ignoreCase = true)) {
                    configuredClanId = ""
                    _state.update { it.copy(activeClanId = "") }
                    appendLog("Auto-join clan cleared.", ConsoleLogLevel.INFO)
                } else if (arg.all { it.isDigit() } && arg.length >= 6) {
                    configuredClanId = arg
                    _state.update { it.copy(activeClanId = arg) }
                    appendLog("Target Guild/Clan ID set to $arg", ConsoleLogLevel.SUCCESS)
                } else {
                    appendLog("Invalid Clan ID. Usage: clan <numeric_id> or clan 0", ConsoleLogLevel.WARNING)
                }
            }
            lower == "stop" -> stopEngine()
            lower == "restart" -> restartEngine(configuredRegion, configuredClanId)
            lower == "start" -> beginStartWizard(configuredRegion, configuredClanId)
            else -> {
                appendLog("Unknown command '$cmd'. Type 'help' or 'python main.py'.", ConsoleLogLevel.WARNING)
            }
        }
    }

    private fun handleWizardInput(input: String, step: WizardStep) {
        when (step) {
            WizardStep.MODE_SELECT -> {
                val choice = when (input.trim()) {
                    "1" -> 1
                    "2" -> 2
                    "3" -> 3
                    else -> {
                        appendLog("Invalid selection. Enter 1, 2, or 3:", ConsoleLogLevel.WARNING)
                        return
                    }
                }
                selectedModeOption = choice
                _state.update { it.copy(wizardStep = WizardStep.REGION_SELECT) }
                appendLog("Mode [$choice] selected. Choose Target Region:", ConsoleLogLevel.SUCCESS)
                appendLog("  1) BD   (Bangladesh)", ConsoleLogLevel.INFO)
                appendLog("  2) IND  (India)", ConsoleLogLevel.INFO)
            }
            WizardStep.REGION_SELECT -> {
                val reg = when (input.trim().uppercase()) {
                    "1", "BD" -> "BD"
                    "2", "IND" -> "IND"
                    else -> {
                        appendLog("Invalid region. Enter 1 (BD) or 2 (IND):", ConsoleLogLevel.WARNING)
                        return
                    }
                }
                configuredRegion = reg
                _state.update {
                    it.copy(
                        activeRegion = reg,
                        wizardStep = WizardStep.CLAN_INPUT
                    )
                }
                val hint = if (configuredClanId.isNotBlank()) " (or type 'keep' for $configuredClanId)" else ""
                appendLog("Region [$reg] selected. Enter Guild/Clan ID$hint, or 0 to skip:", ConsoleLogLevel.SUCCESS)
            }
            WizardStep.CLAN_INPUT -> {
                val clean = input.trim()
                val clan = when {
                    clean == "0" || clean.equals("skip", ignoreCase = true) -> ""
                    clean.equals("keep", ignoreCase = true) -> configuredClanId
                    clean.all { it.isDigit() } && clean.length >= 6 -> clean
                    else -> {
                        appendLog("Enter numeric Clan ID (6+ digits) or 0 to skip:", ConsoleLogLevel.WARNING)
                        return
                    }
                }
                configuredClanId = clan
                _state.update {
                    it.copy(
                        wizardStep = WizardStep.NONE,
                        activeClanId = clan
                    )
                }
                launchConfiguredEngine()
            }
            WizardStep.NONE -> Unit
        }
    }

    private fun launchConfiguredEngine() {
        masterRunJob?.cancel()
        workerSnapshots.clear()
        activeUdpMatchesCounter.set(0)

        masterRunJob = scope.launch {
            try {
                _state.update { it.copy(engineStatus = EngineStatus.RUNNING) }
                val targetRegion = configuredRegion
                val targetClan = configuredClanId
                val createCount = when (selectedModeOption) {
                    1 -> 4
                    2 -> 8
                    else -> 0
                }

                if (createCount > 0) {
                    if (proxyManager.isAutoProxyEnabled() && proxyManager.activePool().size < 3) {
                        appendLog("🌐 [main.py] Fetching live ${proxyManager.getPreferredCountry()} country proxies for guest rotation...", ConsoleLogLevel.INFO)
                        val pool = AutoProxyHarvester.refreshIfNeeded(proxyManager, targetRegion)
                        _state.update { it.copy(proxyStatus = proxyManager.statusSummary()) }
                        if (pool.isNotEmpty()) {
                            appendLog("🌐 [main.py] Rotating across ${pool.size} live proxies + Direct fallback", ConsoleLogLevel.SUCCESS)
                        }
                    }
                    appendLog(
                        "🚀 Generating $createCount fresh SR accounts ($targetRegion | Route: ${proxyManager.statusSummary()})...",
                        ConsoleLogLevel.INFO
                    )
                    val created = mutableListOf<BotAccountRecord>()
                    var consecutiveFails = 0
                    for (idx in 1..createCount) {
                        if (!isActive) return@launch
                        if (proxyManager.isAutoProxyEnabled() && proxyManager.activePool().size < 2) {
                            AutoProxyHarvester.refreshIfNeeded(proxyManager, targetRegion, force = true)
                            _state.update { it.copy(proxyStatus = proxyManager.statusSummary()) }
                        }
                        appendLog("⌛ [$idx/$createCount] Registering + activating guest identity (${proxyManager.lastRouteLabel()})...", ConsoleLogLevel.INFO)
                        val rec = httpClient.registerAndActivateNewAccount(targetRegion, targetClan.ifBlank { null })
                        if (rec != null) {
                            consecutiveFails = 0
                            created.add(rec)
                            saveOrUpdateVaultAccount(rec)
                            appendLog("✅ [$idx/$createCount] ${rec.name} | UID=${rec.uid} | Lv.${rec.level}", ConsoleLogLevel.SUCCESS)
                        } else {
                            consecutiveFails++
                            val failReason = httpClient.lastRegistrationError.ifBlank { "Registration failed" }
                            if (aiAutoFixEnabled && consecutiveFails >= 2) {
                                runAiHealthCheckAndFix(reason = "Guest registration failure #$idx", silentHealthy = false)
                            }
                            appendLog("⚠️ [$idx/$createCount] $failReason — switching route & retrying...", ConsoleLogLevel.WARNING)
                            delay(1_200L)
                            val retry = httpClient.registerAndActivateNewAccount(targetRegion, targetClan.ifBlank { null })
                            if (retry != null) {
                                consecutiveFails = 0
                                created.add(retry)
                                saveOrUpdateVaultAccount(retry)
                                appendLog("✅ [$idx/$createCount] ${retry.name} | UID=${retry.uid} | Lv.${retry.level}", ConsoleLogLevel.SUCCESS)
                            } else {
                                val retryErr = httpClient.lastRegistrationError.ifBlank { "retry failed" }
                                appendLog("⚠️ [$idx/$createCount] Retry failed: $retryErr", ConsoleLogLevel.WARNING)
                            }
                        }
                    }
                    if (created.isNotEmpty()) {
                        cloudSyncCallback?.invoke("created_${created.size}_accounts")
                    }
                    if (created.isEmpty()) {
                        if (aiAutoFixEnabled) {
                            runAiHealthCheckAndFix(reason = "Zero accounts created — running AI repair", silentHealthy = false)
                        }
                        val detail = httpClient.lastRegistrationError.ifBlank { "Check network or switch proxy country in Settings." }
                        val existingCount = loadVaultAccounts().size
                        appendLog("❌ Could not create accounts ($detail)", ConsoleLogLevel.ERROR)
                        if (existingCount > 0) {
                            appendLog("💡 $existingCount encrypted vault accounts ready — enter Mode 3 or 'python main.py --autoload' to run them.", ConsoleLogLevel.INFO)
                        }
                        _state.update { it.copy(engineStatus = EngineStatus.PAUSED) }
                        return@launch
                    }
                }

                val allAccounts = loadVaultAccounts()
                if (allAccounts.isEmpty()) {
                    appendLog("❌ No accounts available in encrypted vault. Choose mode 1 or 2 to create.", ConsoleLogLevel.ERROR)
                    _state.update { it.copy(engineStatus = EngineStatus.PAUSED) }
                    return@launch
                }

                val desiredBots = when (selectedModeOption) {
                    1 -> 4
                    2 -> 8
                    else -> (allAccounts.size / TEAM_SIZE).coerceAtLeast(1) * TEAM_SIZE
                }

                val regionFiltered = allAccounts.filter { it.region.equals(targetRegion, ignoreCase = true) }
                val launchPool = when {
                    regionFiltered.size >= desiredBots -> regionFiltered.takeLast(desiredBots)
                    else -> allAccounts.takeLast(desiredBots.coerceAtMost(allAccounts.size))
                }

                val squads = launchPool.chunked(TEAM_SIZE).filter { it.size == TEAM_SIZE }
                val activeSquads = if (squads.isNotEmpty()) squads else listOf(launchPool)

                _state.update {
                    it.copy(
                        totalAccountsCount = allAccounts.size,
                        activeSquadCount = activeSquads.size
                    )
                }

                appendLog(
                    "⚡ Launching ${launchPool.size} bots across ${activeSquads.size} squad(s) | " +
                        "Region=$targetRegion | Mode=BATTLE ROYALE | Clan=${targetClan.ifBlank { "SKIP" }}",
                    ConsoleLogLevel.SUCCESS
                )

                val squadJobs = mutableListOf<Job>()
                activeSquads.forEachIndexed { squadIdx, squadMembers ->
                    val squadState = SquadCoordinatorState(squadIdx + 1)
                    squadMembers.forEach { acc ->
                        val job = launch {
                            runBotLoop(acc, targetRegion, targetClan, squadState)
                        }
                        squadJobs.add(job)
                    }
                }
                squadJobs.forEach { it.join() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                appendLog("Engine error: ${e.localizedMessage ?: "unknown"}", ConsoleLogLevel.ERROR)
                _state.update { it.copy(engineStatus = EngineStatus.PAUSED) }
            }
        }
    }

    private suspend fun runBotLoop(
        record: BotAccountRecord,
        regionOverride: String,
        clanId: String,
        squad: SquadCoordinatorState
    ) {
        val label = record.name.ifBlank { record.uid }
        while (scope.isActive && masterRunJob?.isActive == true) {
            try {
                updateWorkerSnapshot(
                    uid = record.uid,
                    nick = label,
                    region = regionOverride,
                    squadIndex = squad.squadIndex,
                    role = "INIT",
                    status = "LOGIN",
                    level = record.level,
                    exp = record.exp,
                    activeDelta = 0
                )

                when (val login = httpClient.loginAccount(record, regionOverride)) {
                    is GarenaHttpClient.LoginOutcome.Banned -> {
                        appendLog("🚫 [BANNED] $label (${record.uid}) suspended — worker halted", ConsoleLogLevel.ERROR)
                        updateWorkerSnapshot(record.uid, label, regionOverride, squad.squadIndex, "BOT", "BANNED", record.level, record.exp, 0)
                        return
                    }
                    is GarenaHttpClient.LoginOutcome.Failed -> {
                        appendLog("⚠️ [LOGIN] $label (${record.uid}) failed — retrying in 12s", ConsoleLogLevel.WARNING)
                        updateWorkerSnapshot(record.uid, label, regionOverride, squad.squadIndex, "BOT", "RETRY", record.level, record.exp, 0)
                        delay(12_000L)
                        continue
                    }
                    is GarenaHttpClient.LoginOutcome.Ok -> {
                        val session = login.session
                        appendLog("🔑 [AUTH] ${session.nickname} (${session.accountId}) Lv.${session.level} · ${session.region}", ConsoleLogLevel.INFO)

                        if (clanId.isNotBlank()) {
                            handleClanJoinIfNeeded(session, clanId)
                        }

                        runGatewaySession(session, squad)
                        delay(2_500L)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                appendLog("⚠️ [WORKER ${record.uid}] ${e.localizedMessage ?: "reconnect"}", ConsoleLogLevel.WARNING)
                delay(6_000L)
            }
        }
    }

    private suspend fun handleClanJoinIfNeeded(session: BotSession, clanId: String) {
        val key = "${session.authUid}:$clanId"
        val alreadyJoined = clanMutex.withLock {
            CryptoVault.loadClanJoinedSet(appContext).contains(key)
        }
        if (alreadyJoined) return

        val (ok, err) = httpClient.joinClan(session.jwtToken, session.region, clanId)
        if (ok || err.uppercase().contains("ALREADY_IN")) {
            clanMutex.withLock {
                val set = CryptoVault.loadClanJoinedSet(appContext)
                set.add(key)
                CryptoVault.saveClanJoinedSet(appContext, set)
            }
            cloudSyncCallback?.invoke("clan_join")
            if (ok) {
                appendLog("🏰 [CLAN] ${session.nickname} sent join request -> Guild $clanId", ConsoleLogLevel.SUCCESS)
            }
        }
    }

    private suspend fun runGatewaySession(session: BotSession, squad: SquadCoordinatorState) {
        val accIdStr = session.accountId.toString()
        val (rawHost, rawPort) = session.functionalAddrs.split(":").let {
            val h = it.getOrElse(0) { "202.81.106.94" }
            val p = it.getOrElse(1) { "39699" }.toIntOrNull() ?: 39699
            h to p
        }

        val resolvedIp = httpClient.resolveHostIp(rawHost)
        val socksProxy = proxyManager.preferredSocksProxyOrNull()
        val socket = if (socksProxy != null) Socket(socksProxy.toJavaProxy()) else Socket()
        val udpJobs = mutableListOf<Job>()
        val childJobs = mutableListOf<Job>()
        var myEpoch = 0

        try {
            socket.tcpNoDelay = true
            socket.keepAlive = true
            socket.soTimeout = 1200
            socket.connect(InetSocketAddress(resolvedIp, rawPort), 10_000)

            val output = socket.getOutputStream()
            val input = socket.getInputStream()
            val peerHandle = PeerHandle(accIdStr, output)

            val startupPkt = GarenaProto.buildTcpStartupPacket(
                accountId = session.accountId,
                jwtToken = session.jwtToken,
                serverTime = session.serverTime,
                key = session.aesKey,
                iv = session.iv,
                region = session.region,
                typ = "OnLine"
            )
            synchronized(peerHandle.writeLock) {
                output.write(startupPkt)
                output.write(GarenaProto.keepAliveBytes(session.region))
                output.flush()
            }

            squad.lock.withLock {
                myEpoch = squad.epoch
                squad.peers[accIdStr] = peerHandle
                squad.knownUids.add(accIdStr)
                if (squad.knownUids.size >= TEAM_SIZE) {
                    squad.fixedLeader = squad.knownUids.minOrNull()
                    squad.leaderUid = squad.fixedLeader
                } else if (squad.fixedLeader != null) {
                    squad.leaderUid = squad.fixedLeader
                } else if (squad.leaderUid == null || accIdStr < squad.leaderUid!!) {
                    squad.leaderUid = accIdStr
                }
            }

            val roleLabel = if (squad.leaderUid == accIdStr) "LEADER" else "MEMBER"
            appendLog("🔌 [ONLINE S${squad.squadIndex}] ${session.nickname} ($roleLabel) -> $resolvedIp:$rawPort", ConsoleLogLevel.SUCCESS)
            updateWorkerSnapshot(accIdStr, session.nickname, session.region, squad.squadIndex, roleLabel, "ONLINE", session.level, session.exp, 0)

            // TCP Gateway Keepalive + HTTP Ping loop
            childJobs += scope.launch {
                val ka = GarenaProto.keepAliveBytes(session.region)
                var pingTick = 0
                while (isActive && !socket.isClosed) {
                    delay(Random.nextLong(2600L, 3800L))
                    runCatching {
                        synchronized(peerHandle.writeLock) {
                            output.write(ka)
                            output.flush()
                        }
                    }.onFailure { break }
                    pingTick++
                    if (pingTick % 6 == 0) {
                        httpClient.sendHttpPing(session)
                    }
                }
            }

            // Leader or Member Squad Orchestration
            childJobs += scope.launch {
                runSquadRoleLoop(session, squad, peerHandle, myEpoch)
            }

            // TCP Reader + Watchdog Loop
            val recvBuf = ByteArrayOutputStream()
            val tmp = ByteArray(8192)
            var lastSearchCheck = System.currentTimeMillis()
            val connStartedAt = lastSearchCheck

            while (scope.isActive && !socket.isClosed) {
                if (squad.epoch != myEpoch) {
                    throw IllegalStateException("Squad cycle restart")
                }

                // Search watchdog
                val now = System.currentTimeMillis()
                if (now - lastSearchCheck >= 10_000L) {
                    lastSearchCheck = now
                    val (searching, searchStart, peerCount) = squad.lock.withLock {
                        Triple(squad.searching, squad.searchStartedAtMs, squad.peers.size)
                    }
                    if (searching && searchStart > 0L && (now - searchStart) >= MATCH_SEARCH_TIMEOUT_MS) {
                        squad.triggerRestart("Match search timeout (${MATCH_SEARCH_TIMEOUT_MS / 1000}s) -> rebuilding") {
                            appendLog(it, ConsoleLogLevel.WARNING)
                        }
                        break
                    }
                    if (!searching && peerCount >= TEAM_SIZE && (now - connStartedAt) > 90_000L) {
                        squad.triggerRestart("Team formation timeout -> rebuilding") {
                            appendLog(it, ConsoleLogLevel.WARNING)
                        }
                        break
                    }
                }

                val readBytes = try {
                    input.read(tmp)
                } catch (_: SocketTimeoutException) {
                    continue
                }
                if (readBytes <= 0) break
                recvBuf.write(tmp, 0, readBytes)

                while (true) {
                    val bufBytes = recvBuf.toByteArray()
                    if (bufBytes.isEmpty()) break
                    val frame: ByteArray = if (bufBytes.size >= 5 && bufBytes[1].toInt() == 0) {
                        val flen = ((bufBytes[2].toInt() and 0xFF) shl 16) or
                            ((bufBytes[3].toInt() and 0xFF) shl 8) or
                            (bufBytes[4].toInt() and 0xFF)
                        val total = 5 + flen
                        if (flen in 0..262144) {
                            if (bufBytes.size < total) break
                            val outFrame = bufBytes.copyOfRange(0, total)
                            recvBuf.reset()
                            if (bufBytes.size > total) {
                                recvBuf.write(bufBytes, total, bufBytes.size - total)
                            }
                            outFrame
                        } else {
                            recvBuf.reset()
                            bufBytes
                        }
                    } else {
                        recvBuf.reset()
                        bufBytes
                    }

                    val pfx = if (frame.size >= 2) GarenaProto.bytesToHex(frame.copyOfRange(0, 2)) else ""
                    when {
                        pfx == "0600" && frame.size > 20 -> {
                            handleFriendPacket(frame, session)
                        }
                        pfx.startsWith("05") && frame.size > 10 -> {
                            handleTeamPacket(frame, session, squad, peerHandle, myEpoch)
                        }
                        pfx == "0300" && frame.size >= 150 -> {
                            val matchInfo = GarenaProto.parseMatchFound(frame)
                            if (matchInfo != null) {
                                squad.lock.withLock {
                                    squad.searching = false
                                    squad.searchStartedAtMs = 0L
                                }
                                val effectiveAccId = if (matchInfo.accountId > 0L) matchInfo.accountId else session.accountId
                                val matchNum = matchesStartedCounter.incrementAndGet()
                                val liveNow = activeUdpMatchesCounter.incrementAndGet()
                                _state.update {
                                    it.copy(
                                        matchesStarted = matchNum,
                                        activeUdpMatches = liveNow
                                    )
                                }
                                appendLog(
                                    "🎯 [MATCH FOUND S${squad.squadIndex}] ${session.nickname} -> ${matchInfo.serverIpPort} | " +
                                        "Match #$matchNum ($liveNow live)",
                                    ConsoleLogLevel.SUCCESS
                                )
                                updateWorkerSnapshot(
                                    accIdStr,
                                    session.nickname,
                                    session.region,
                                    squad.squadIndex,
                                    roleLabel,
                                    "IN_MATCH",
                                    session.level,
                                    session.exp,
                                    activeDelta = 1
                                )

                                val (thunderPkt, sharmaPkt) = TeaRudpCodec.buildMatchStartupPackets(
                                    tokenInput = matchInfo.token,
                                    udpKeyHex = matchInfo.udpKey,
                                    matchCodeStr = matchInfo.matchCode,
                                    accountId = effectiveAccId,
                                    blockVal = matchInfo.blockVal,
                                    serverIp = matchInfo.serverIpPort,
                                    region = session.region,
                                    clientVersion = session.clientVersion,
                                    accessToken = session.accessToken
                                )

                                // Launch independent UDP match worker so squad can immediately cycle next match
                                udpJobs += scope.launch {
                                    runUdpMatchSession(
                                        matchIndex = matchNum,
                                        session = session,
                                        squadIndex = squad.squadIndex,
                                        serverIpPort = matchInfo.serverIpPort,
                                        udpKeyHex = matchInfo.udpKey,
                                        matchCode = matchInfo.matchCode,
                                        effectiveAccountId = effectiveAccId,
                                        thunderPkt = thunderPkt,
                                        sharmaPkt = sharmaPkt
                                    )
                                }

                                // Detach peer briefly & reconnect for next match cycle
                                delay(NEW_MATCH_DELAY_MS)
                                return
                            }
                        }
                    }
                }
            }
        } finally {
            childJobs.forEach { it.cancel() }
            runCatching { socket.close() }
            squad.lock.withLock {
                squad.peers.remove(accIdStr)
                squad.members.remove(accIdStr)
                squad.confirmedMembers.remove(accIdStr)
                if (squad.fixedLeader == null && squad.leaderUid == accIdStr) {
                    squad.leaderUid = squad.peers.keys.minOrNull()
                }
            }
        }
    }

    private suspend fun runSquadRoleLoop(
        session: BotSession,
        squad: SquadCoordinatorState,
        peer: PeerHandle,
        myEpoch: Int
    ) {
        val accIdStr = session.accountId.toString()
        while (scope.isActive && squad.epoch == myEpoch) {
            val (peerCount, isLeader) = squad.lock.withLock {
                squad.peers.size to (squad.leaderUid == accIdStr)
            }
            if (isLeader && peerCount >= TEAM_SIZE) break
            if (!isLeader) {
                // Member periodic ready loop once squad hits TEAM_SIZE
                val memCount = squad.lock.withLock { squad.members.size }
                if (memCount >= TEAM_SIZE) {
                    val rdy = GarenaProto.readyForGamePacket(session.accountId, session.aesKey, session.iv, session.region)
                    runCatching {
                        synchronized(peer.writeLock) {
                            peer.output.write(rdy)
                            peer.output.flush()
                        }
                    }
                    updateWorkerSnapshot(accIdStr, session.nickname, session.region, squad.squadIndex, "MEMBER", "SEARCHING", session.level, session.exp, 0)
                    delay(START_MATCH_INTERVAL_MS)
                    continue
                }
            }
            delay(600L)
        }

        if (!scope.isActive || squad.epoch != myEpoch) return

        // Leader builds team & invites all peers
        appendLog("👑 [SQUAD-${squad.squadIndex}] Forming 4/4 squad | Leader: ${session.nickname}", ConsoleLogLevel.INFO)
        val createPkt = GarenaProto.createTeamPacket(session.aesKey, session.iv, session.region, session.clientVersion)
        runCatching {
            synchronized(peer.writeLock) {
                peer.output.write(createPkt)
                peer.output.flush()
            }
        }
        squad.lock.withLock {
            squad.teamCode = null
            squad.searching = false
            squad.searchStartedAtMs = 0L
            squad.members.clear()
            squad.confirmedMembers.clear()
            squad.members.add(accIdStr)
            squad.confirmedMembers.add(accIdStr)
        }
        delay(800L)

        val inviteStart = System.currentTimeMillis()
        var cycle = 0
        while (scope.isActive && squad.epoch == myEpoch && (System.currentTimeMillis() - inviteStart) < 25_000L) {
            val (curMembers, peerIds) = squad.lock.withLock {
                squad.members.size to squad.peers.keys.toList()
            }
            if (curMembers >= TEAM_SIZE) {
                appendLog("✅ [SQUAD-${squad.squadIndex}] Full squad ($curMembers/$TEAM_SIZE) locked!", ConsoleLogLevel.SUCCESS)
                break
            }
            cycle++
            val fresh = GarenaProto.teamFreshPacket(session.accountId, session.aesKey, session.iv, session.region)
            runCatching {
                synchronized(peer.writeLock) {
                    peer.output.write(fresh)
                    peer.output.flush()
                }
            }
            for (targetStr in peerIds) {
                if (targetStr == accIdStr) continue
                val alreadyConfirmed = squad.lock.withLock {
                    squad.confirmedMembers.contains(targetStr) || (squad.members.contains(targetStr) && cycle == 1)
                }
                if (alreadyConfirmed) continue
                val tUid = targetStr.toLongOrNull() ?: continue
                val inv = GarenaProto.invitePlayerPacket(tUid, session.aesKey, session.iv, session.region)
                runCatching {
                    synchronized(peer.writeLock) {
                        peer.output.write(inv)
                        peer.output.flush()
                    }
                }
                delay(180L)
            }
            if (cycle == 1 || cycle % 4 == 0) {
                appendLog("📨 [SQUAD-${squad.squadIndex}] Invites sent -> $curMembers/$TEAM_SIZE joined", ConsoleLogLevel.INFO)
            }
            delay(850L)
        }

        val finalMembers = squad.lock.withLock { squad.members.size }
        if (finalMembers < TEAM_SIZE) {
            squad.triggerRestart("Incomplete squad ($finalMembers/$TEAM_SIZE) -> rebuilding") {
                appendLog(it, ConsoleLogLevel.WARNING)
            }
            return
        }

        delay(600L)
        var searchLogged = false
        while (scope.isActive && squad.epoch == myEpoch) {
            val countNow = squad.lock.withLock { squad.members.size }
            if (countNow < TEAM_SIZE) {
                delay(1500L)
                val recheck = squad.lock.withLock { squad.members.size }
                if (recheck < TEAM_SIZE) {
                    squad.triggerRestart("Member dropped ($recheck/$TEAM_SIZE)") {
                        appendLog(it, ConsoleLogLevel.WARNING)
                    }
                    return
                }
            }
            val rdy = GarenaProto.readyForGamePacket(session.accountId, session.aesKey, session.iv, session.region)
            runCatching {
                synchronized(peer.writeLock) {
                    peer.output.write(rdy)
                    peer.output.flush()
                }
            }
            delay(550L)
            val startPkt = GarenaProto.startMatchTeamPacket(session.accountId, session.aesKey, session.iv, session.region)
            runCatching {
                synchronized(peer.writeLock) {
                    peer.output.write(startPkt)
                    peer.output.flush()
                }
            }
            squad.lock.withLock {
                squad.searching = true
                if (squad.searchStartedAtMs == 0L) {
                    squad.searchStartedAtMs = System.currentTimeMillis()
                }
            }
            if (!searchLogged) {
                appendLog("⚔️ [SEARCH S${squad.squadIndex}] BR Ranked matchmaking (${session.region}, 4/4 squad)...", ConsoleLogLevel.INFO)
                searchLogged = true
            }
            updateWorkerSnapshot(accIdStr, session.nickname, session.region, squad.squadIndex, "LEADER", "SEARCHING", session.level, session.exp, 0)
            delay(START_MATCH_INTERVAL_MS)
        }
    }

    private suspend fun handleTeamPacket(
        frame: ByteArray,
        session: BotSession,
        squad: SquadCoordinatorState,
        peer: PeerHandle,
        myEpoch: Int
    ) {
        val accIdStr = session.accountId.toString()
        // Check roster updates inside f4=1/10/12
        for (off in listOf(5, 4, 3)) {
            if (frame.size <= off + 4) continue
            val (tc, rosterUids) = GarenaProto.parseTeamRoster(frame.copyOfRange(off, frame.size))
            if (tc != null || rosterUids.isNotEmpty()) {
                squad.lock.withLock {
                    if (tc != null && squad.teamCode == null) squad.teamCode = tc
                    for (u in rosterUids) {
                        squad.members.add(u)
                        squad.confirmedMembers.add(u)
                    }
                }
                break
            }
        }

        val parsed = GarenaProto.parseInvitePacket(frame, session.authUid, accIdStr)
        val groupId = parsed.groupId ?: return
        val isMember = squad.lock.withLock { squad.leaderUid != accIdStr }
        if (!isMember) return

        val alreadyConfirmed = squad.lock.withLock { squad.confirmedMembers.contains(accIdStr) }
        if (alreadyConfirmed) return

        val now = System.currentTimeMillis()
        val rateKey = "$accIdStr:$myEpoch:$groupId"
        val prevAt = squad.lock.withLock { squad.lastAcceptAt[rateKey] ?: 0L }
        if (now - prevAt < 2500L) return

        val inviterUid = squad.lock.withLock {
            squad.lastAcceptAt[rateKey] = now
            val ldr = squad.leaderUid
            when {
                ldr != null && parsed.candidateUids.contains(ldr) -> ldr
                else -> parsed.candidateUids.firstOrNull { squad.peers.containsKey(it) } ?: ldr ?: parsed.candidateUids.firstOrNull()
            }
        }?.toLongOrNull() ?: return

        val acceptPkt = GarenaProto.acceptTeamInvitePacket(
            inviterUid = inviterUid,
            groupId = groupId,
            key = session.aesKey,
            iv = session.iv,
            region = session.region,
            gameVersion = session.clientVersion
        )
        runCatching {
            synchronized(peer.writeLock) {
                peer.output.write(acceptPkt)
                peer.output.flush()
            }
            squad.lock.withLock {
                squad.members.add(accIdStr)
            }
            appendLog("🤝 [SQUAD-${squad.squadIndex}] ${session.nickname} joined team", ConsoleLogLevel.SUCCESS)
            updateWorkerSnapshot(accIdStr, session.nickname, session.region, squad.squadIndex, "MEMBER", "IN_TEAM", session.level, session.exp, 0)
        }
    }

    private fun handleFriendPacket(frame: ByteArray, session: BotSession) {
        val parsed = GarenaProto.parseInvitePacket(frame, session.authUid, session.accountId.toString())
        val target = parsed.candidateUids.firstOrNull()?.toLongOrNull() ?: return
        if (target == session.accountId) return
        if (httpClient.confirmFriendRequest(session, target)) {
            appendLog("👋 [FRIEND] ${session.nickname} confirmed friend $target", ConsoleLogLevel.SUCCESS)
        }
    }

    private suspend fun runUdpMatchSession(
        matchIndex: Int,
        session: BotSession,
        squadIndex: Int,
        serverIpPort: String,
        udpKeyHex: String,
        matchCode: String,
        effectiveAccountId: Long,
        thunderPkt: ByteArray,
        sharmaPkt: ByteArray
    ) {
        val accIdStr = session.accountId.toString()
        val parts = serverIpPort.split(":")
        val host = parts.getOrElse(0) { "" }
        val port = parts.getOrElse(1) { "0" }.toIntOrNull() ?: 0
        if (host.isBlank() || port <= 0) {
            decrementActiveMatch(accIdStr)
            return
        }

        val resolvedIp = httpClient.resolveHostIp(host)
        val udpKeyBytes = GarenaProto.hexToBytes(udpKeyHex)
        val udpSocket = DatagramSocket()
        val running = AtomicBoolean(true)
        val startupSent = AtomicBoolean(false)
        val moveState = TeaRudpCodec.MoveState()
        val pilot = TeaRudpCodec.AutoMovePilot(moveState)
        var completed = false

        val auxJobs = mutableListOf<Job>()
        try {
            udpSocket.soTimeout = 1500
            udpSocket.receiveBufferSize = 131072
            udpSocket.sendBufferSize = 131072
            val destAddr = InetAddress.getByName(resolvedIp)

            fun sendUdp(bytes: ByteArray) {
                val pkt = DatagramPacket(bytes, bytes.size, destAddr, port)
                udpSocket.send(pkt)
            }

            val helloTag = "${effectiveAccountId}_${Random.nextInt(1000, 9999)}"
            sendUdp(TeaRudpCodec.buildHelloPacket(helloTag, udpKeyBytes, matchCode))
            appendLog("🚀 [MATCH #$matchIndex S$squadIndex] UDP Handshake -> $serverIpPort", ConsoleLogLevel.INFO)

            // Keepalive Ping Worker
            val procStart = System.currentTimeMillis()
            val nrLayout = TeaRudpCodec.layoutsFromMask(matchCode).second
            val pingKeys = intArrayOf(0x66, 0x6D, 0x69, 0x6C, 0x6B, 0x6E, 0x6F, 0x70)
            auxJobs += scope.launch {
                var idx = 0
                while (running.get() && isActive) {
                    val pk = pingKeys[idx % pingKeys.size]
                    val counter = ((System.currentTimeMillis() - procStart) + 120_000L) and 0xFFFFFFFFL
                    moveState.registerPingSent(counter)
                    val cBytes = ByteBuffer.allocate(6).order(ByteOrder.LITTLE_ENDIAN)
                        .putInt(counter.toInt())
                        .putShort(0)
                        .array()
                    val pkt = TeaRudpCodec.buildPacket(pk, nrLayout, 0, 3, null, 0, cBytes, udpKeyBytes, encrypted = false)
                    runCatching { sendUdp(pkt) }
                    idx++
                    delay(Random.nextLong(2200L, 3800L))
                }
            }

            fun startMovementWorkers() {
                // Phase tick 2000 worker
                auxJobs += scope.launch {
                    var lastTickSent = 0L
                    while (running.get() && isActive) {
                        val elapsedMs = System.currentTimeMillis() - moveState.sessionStartMs
                        val tickVal = (elapsedMs / 50L).coerceAtLeast(1L)
                        if (tickVal > lastTickSent) {
                            val ack = moveState.pendingAck?.also { moveState.pendingAck = null }
                            val pkt = TeaRudpCodec.buildPhaseTick2000(udpKeyBytes, matchCode, tickVal, ack)
                            runCatching { sendUdp(pkt) }
                            lastTickSent = tickVal
                        }
                        delay(500L)
                    }
                }

                // AutoMovePilot 2001 worker
                auxJobs += scope.launch {
                    while (running.get() && isActive) {
                        val pkt = pilot.buildNextPacketOrNull(udpKeyBytes, matchCode)
                        if (pkt != null) {
                            runCatching { sendUdp(pkt) }
                        }
                        delay(Random.nextLong(110L, 190L))
                    }
                }
            }

            fun deliverStartup() {
                if (!startupSent.compareAndSet(false, true)) return
                sendUdp(thunderPkt)
                Thread.sleep(Random.nextLong(70L, 140L))
                val ackPkt = TeaRudpCodec.buildPacket(0x68, nrLayout, 0, 2, null, 1, byteArrayOf(0x01, 0x00), udpKeyBytes)
                sendUdp(ackPkt)
                Thread.sleep(Random.nextLong(140L, 260L))
                sendUdp(sharmaPkt)
                appendLog("⚡ [MATCH #$matchIndex S$squadIndex] In-Match Telemetry + AutoMove Active", ConsoleLogLevel.SUCCESS)
                startMovementWorkers()
            }

            val t0 = System.currentTimeMillis()
            var lastActivity = t0
            var ackState = "waiting_hello"
            var joinMatchAcked = false
            val recvArray = ByteArray(8192)

            while (running.get() && scope.isActive) {
                val now = System.currentTimeMillis()
                if (now - t0 > MAX_MATCH_DURATION_MS) break

                val dp = DatagramPacket(recvArray, recvArray.size)
                val received = try {
                    udpSocket.receive(dp)
                    true
                } catch (_: SocketTimeoutException) {
                    false
                }

                if (!received) {
                    when (ackState) {
                        "ready_thunder" -> if (!startupSent.get()) {
                            deliverStartup()
                            ackState = "thunder_sharma_sent"
                        }
                        "waiting_hello" -> {
                            if (now - lastActivity > 5000L) {
                                runCatching { sendUdp(TeaRudpCodec.buildHelloPacket(helloTag, udpKeyBytes, matchCode)) }
                                lastActivity = now
                            }
                            if (now - t0 > 25_000L) {
                                appendLog("⏱ [MATCH #$matchIndex] Handshake timeout", ConsoleLogLevel.WARNING)
                                break
                            }
                        }
                        "thunder_sharma_sent" -> {
                            if (now - lastActivity > MATCH_IDLE_TIMEOUT_MS) {
                                completed = true
                                appendLog("🏁 [MATCH #$matchIndex S$squadIndex] Finished naturally (UDP idle)", ConsoleLogLevel.SUCCESS)
                                break
                            }
                        }
                    }
                    continue
                }

                lastActivity = System.currentTimeMillis()
                val raw = dp.data.copyOfRange(0, dp.length)
                val frame = TeaRudpCodec.decodePacket(raw, udpKeyBytes, matchCode) ?: continue
                moveState.onServerFrame(frame)

                if (frame.cmd == 103 || frame.cmd == 107) {
                    completed = true
                    appendLog("🏁 [MATCH #$matchIndex S$squadIndex] END cmd=${frame.cmd}", ConsoleLogLevel.SUCCESS)
                    break
                }
                if (frame.cmd == 101) {
                    val ack = TeaRudpCodec.buildPacket(0x68, nrLayout, 0, 2, null, 1, byteArrayOf(0x01, 0x00), udpKeyBytes)
                    runCatching { sendUdp(ack) }
                    continue
                }

                val typ = TeaRudpCodec.classify(frame.cmd)
                if (typ == "HELLO" && ackState == "waiting_hello") {
                    TeaRudpCodec.replyFor(frame, udpKeyBytes, matchCode).second?.let { runCatching { sendUdp(it) } }
                    ackState = "ack_sent_waiting"
                } else if (typ == "ACK") {
                    if (ackState == "waiting_hello") {
                        TeaRudpCodec.replyFor(frame, udpKeyBytes, matchCode).second?.let { runCatching { sendUdp(it) } }
                        ackState = "ready_thunder"
                    } else if (ackState == "ack_sent_waiting") {
                        ackState = "ready_thunder"
                    } else {
                        TeaRudpCodec.replyFor(frame, udpKeyBytes, matchCode).second?.let { runCatching { sendUdp(it) } }
                    }
                } else if (typ == "PING") {
                    TeaRudpCodec.replyFor(frame, udpKeyBytes, matchCode).second?.let { runCatching { sendUdp(it) } }
                } else if (typ == "JOIN_MATCH" && !joinMatchAcked) {
                    TeaRudpCodec.replyFor(frame, udpKeyBytes, matchCode).second?.let { runCatching { sendUdp(it) } }
                    joinMatchAcked = true
                }

                if (ackState == "ready_thunder" && !startupSent.get()) {
                    deliverStartup()
                    ackState = "thunder_sharma_sent"
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            appendLog("⚠️ [MATCH #$matchIndex] ${e.localizedMessage ?: "UDP closed"}", ConsoleLogLevel.WARNING)
        } finally {
            running.set(false)
            auxJobs.forEach { it.cancel() }
            runCatching { udpSocket.close() }
            if (completed) {
                val totalGlory = gloryMutex.withLock {
                    val next = CryptoVault.loadGloryCount(appContext) + 1
                    CryptoVault.saveGloryCount(appContext, next)
                    next
                }
                val totalDone = matchesCompletedCounter.incrementAndGet()
                _state.update {
                    it.copy(
                        gloryCount = totalGlory,
                        matchesCompleted = totalDone
                    )
                }
                appendLog("🎖️ [GLORY +1] Total Glory: $totalGlory | Matches Completed: $totalDone", ConsoleLogLevel.SUCCESS)
                cloudSyncCallback?.invoke("match_glory")
            }
            decrementActiveMatch(accIdStr)
        }
    }

    private fun decrementActiveMatch(accIdStr: String) {
        val live = activeUdpMatchesCounter.decrementAndGet().coerceAtLeast(0)
        workerSnapshots[accIdStr]?.let { prev ->
            workerSnapshots[accIdStr] = prev.copy(
                activeMatches = (prev.activeMatches - 1).coerceAtLeast(0),
                matchesCompleted = prev.matchesCompleted + 1
            )
        }
        _state.update {
            it.copy(
                activeUdpMatches = live,
                workers = workerSnapshots.values.sortedBy { w -> w.squadIndex * 1000 + w.nickname.hashCode() }
            )
        }
    }

    private fun updateWorkerSnapshot(
        uid: String,
        nick: String,
        region: String,
        squadIndex: Int,
        role: String,
        status: String,
        level: Int,
        exp: Int,
        activeDelta: Int
    ) {
        val prev = workerSnapshots[uid]
        val nextActive = ((prev?.activeMatches ?: 0) + activeDelta).coerceAtLeast(0)
        workerSnapshots[uid] = BotWorkerSnapshot(
            uid = uid,
            nickname = nick,
            region = region,
            squadIndex = squadIndex,
            role = role,
            status = status,
            level = level,
            exp = exp,
            matchesCompleted = prev?.matchesCompleted ?: 0,
            activeMatches = nextActive
        )
        _state.update {
            it.copy(
                workers = workerSnapshots.values.sortedWith(compareBy({ w -> w.squadIndex }, { w -> w.uid }))
            )
        }
    }

    private fun loadVaultAccounts(): List<BotAccountRecord> {
        val arr = runCatching { CryptoVault.loadAccounts(appContext) }.getOrElse { JSONArray() }
        val list = mutableListOf<BotAccountRecord>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            BotAccountRecord.fromJson(obj)?.let { list.add(it) }
        }
        return list
    }

    private suspend fun saveOrUpdateVaultAccount(record: BotAccountRecord) {
        accountSaveMutex.withLock {
            val arr = runCatching { CryptoVault.loadAccounts(appContext) }.getOrElse { JSONArray() }
            val out = JSONArray()
            var replaced = false
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                if (obj.optString("uid") == record.uid) {
                    out.put(record.toJson())
                    replaced = true
                } else {
                    out.put(obj)
                }
            }
            if (!replaced) {
                out.put(record.toJson())
            }
            CryptoVault.saveAccounts(appContext, out)
        }
    }
}
