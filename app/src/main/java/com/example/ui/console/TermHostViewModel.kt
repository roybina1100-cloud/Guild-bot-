package com.example.ui.console

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.AppConfigDoc
import com.example.data.CachedLicenseState
import com.example.data.FirebaseLicenseRepository
import com.example.data.KeyActivationResult
import com.example.data.LocalPrefsRepository
import com.example.engine.BotRuntimeController
import com.example.engine.ConsoleLogLevel
import com.example.engine.ConsoleUiSnapshot
import com.example.engine.EngineStatus
import com.example.engine.ProxyParser
import com.example.security.CryptoVault
import com.example.service.TermHostService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class TermHostDialogUiState(
    val showKeyDialog: Boolean = false,
    val keyDialogInput: String = "",
    val keyVerifying: Boolean = false,
    val keyError: String? = null,
    val showMaintenanceDialog: Boolean = false,
    val showHudDialog: Boolean = false,
    val showSettingsDialog: Boolean = false,
    val openAdminRequested: Boolean = false,
    val deviceId: String = ""
)

class TermHostViewModel(
    private val appContext: Context,
    private val licenseRepo: FirebaseLicenseRepository,
    private val prefsRepo: LocalPrefsRepository,
    private val controller: BotRuntimeController
) : ViewModel() {

    val consoleState: StateFlow<ConsoleUiSnapshot> = controller.state

    val appConfig: StateFlow<AppConfigDoc> = licenseRepo.observeAppConfig()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AppConfigDoc())

    val licenseState: StateFlow<CachedLicenseState> = prefsRepo.stateFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), CachedLicenseState())

    private val _dialogState = MutableStateFlow(
        TermHostDialogUiState(
            deviceId = runCatching {
                CryptoVault.getOrCreateDeviceFingerprint(appContext)
            }.getOrElse {
                "DEV-" + java.util.UUID.randomUUID().toString().replace("-", "").take(24).uppercase()
            }
        )
    )
    val dialogState: StateFlow<TermHostDialogUiState> = _dialogState.asStateFlow()

    init {
        controller.cloudSyncCallback = { reason ->
            viewModelScope.launch(Dispatchers.IO) {
                syncCloudWorkspacePush(reason = reason, quiet = true)
            }
        }
        viewModelScope.launch(Dispatchers.IO) {
            val cached = prefsRepo.getSnapshot()
            controller.setConfiguredRegionAndClan(cached.region, cached.clanId)
            controller.applyLocalProxy(cached.localProxy)
            if (!cached.proxyCountry.equals("AUTO", ignoreCase = true)) {
                controller.applyLocalCountry(cached.proxyCountry)
            }
            if (cached.keyCode.isNotBlank()) {
                silentRevalidateCachedKey(cached.keyCode)
            }
            syncCloudWorkspacePull(quiet = true)
        }
        viewModelScope.launch {
            appConfig.collect { cfg ->
                controller.applyCloudConfig(cfg)
                val savedCc = prefsRepo.getSnapshot().proxyCountry
                if (!savedCc.equals("AUTO", ignoreCase = true)) {
                    controller.applyLocalCountry(savedCc)
                }
                if (cfg.maintenanceEnabled && controller.state.value.engineStatus == EngineStatus.RUNNING) {
                    controller.stopEngine(silent = true)
                    TermHostService.stopService(appContext)
                    _dialogState.update { it.copy(showMaintenanceDialog = true) }
                    controller.appendLog("Maintenance mode enabled by admin — engine paused.", ConsoleLogLevel.WARNING)
                }
            }
        }
    }

    override fun onCleared() {
        controller.cloudSyncCallback = null
        super.onCleared()
    }

    private suspend fun syncCloudWorkspacePull(quiet: Boolean) {
        val snapshot = prefsRepo.getSnapshot()
        val workspaceId = licenseRepo.resolveWorkspaceId(snapshot.keyCode, _dialogState.value.deviceId)
        controller.updateCloudWorkspaceStatus("Cloud: Syncing ($workspaceId)...")
        licenseRepo.fetchWorkspaceSnapshot(workspaceId)
            .onSuccess { remoteDoc ->
                if (remoteDoc != null) {
                    val added = CryptoVault.mergeCloudWorkspace(
                        context = appContext,
                        encryptedAccountsBlob = remoteDoc.encryptedAccountsBlob,
                        encryptedDevicesBlob = remoteDoc.encryptedDevicesBlob,
                        encryptedClanStateBlob = remoteDoc.encryptedClanStateBlob,
                        encryptedTeamsBlob = remoteDoc.encryptedTeamsBlob,
                        remoteGlory = remoteDoc.gloryCount.toInt()
                    )
                    controller.reloadFromVaultAfterCloudMerge()
                    controller.updateCloudWorkspaceStatus("Cloud: Synced ($workspaceId v${remoteDoc.syncVersion})")
                    if (!quiet || added > 0) {
                        controller.appendLog(
                            "☁️ Cloud workspace synced ($workspaceId v${remoteDoc.syncVersion}${if (added > 0) " · +$added bots" else ""})",
                            ConsoleLogLevel.SUCCESS
                        )
                    }
                    syncCloudWorkspacePush(reason = "merge_sync", quiet = true)
                } else {
                    syncCloudWorkspacePush(reason = "initial_seed", quiet = quiet)
                }
            }
            .onFailure { err ->
                controller.updateCloudWorkspaceStatus("Cloud: Local .enc active")
                if (!quiet) {
                    controller.appendLog(
                        "☁️ Cloud sync offline (${err.localizedMessage ?: "unreachable"}) — using encrypted local store.",
                        ConsoleLogLevel.WARNING
                    )
                }
            }
    }

    private suspend fun syncCloudWorkspacePush(reason: String, quiet: Boolean = false) {
        val snapshot = prefsRepo.getSnapshot()
        val workspaceId = licenseRepo.resolveWorkspaceId(snapshot.keyCode, _dialogState.value.deviceId)
        val state = controller.state.value
        val blobs = runCatching { CryptoVault.exportCloudEncryptedBlobs(appContext) }.getOrNull() ?: return
        licenseRepo.pushWorkspaceSnapshot(
            workspaceId = workspaceId,
            gloryCount = state.gloryCount,
            matchesCompleted = state.matchesCompleted,
            activeRegion = state.activeRegion,
            activeClanId = state.activeClanId,
            encryptedBlobs = blobs
        ).onSuccess { ver ->
            controller.updateCloudWorkspaceStatus("Cloud: Synced ($workspaceId v$ver)")
            if (reason == "manual_console" || !quiet) {
                controller.appendLog("☁️ Cloud storage synced ($workspaceId v$ver | AES-256-GCM)", ConsoleLogLevel.SUCCESS)
            }
        }.onFailure { err ->
            controller.updateCloudWorkspaceStatus("Cloud: Local .enc (Sync queued)")
            if (reason == "manual_console") {
                controller.appendLog("☁️ Cloud sync failed: ${err.localizedMessage ?: "network error"}", ConsoleLogLevel.WARNING)
            }
        }
    }

    private suspend fun silentRevalidateCachedKey(keyCode: String) {
        val devId = _dialogState.value.deviceId
        when (val res = licenseRepo.revalidateActiveKey(keyCode, devId)) {
            is KeyActivationResult.Valid -> {
                prefsRepo.saveActiveKey(
                    keyCode = res.key.keyCode,
                    expiresAtMillis = res.expiresAtMillis,
                    activeDevices = res.activeDevicesCount,
                    maxDevices = res.maxDevices
                )
            }
            is KeyActivationResult.Invalid -> {
                // Only clear cached key if server explicitly marks it expired, revoked, or missing
                val reason = res.reason.lowercase()
                if (reason.contains("expired") || reason.contains("revoked") || reason.contains("does not exist")) {
                    prefsRepo.clearActiveKey()
                }
            }
        }
    }

    fun onStartClicked() {
        viewModelScope.launch {
            val cfg = appConfig.value
            if (cfg.maintenanceEnabled) {
                _dialogState.update { it.copy(showMaintenanceDialog = true) }
                controller.appendLog("Maintenance active — engine launch paused.", ConsoleLogLevel.WARNING)
                return@launch
            }

            val cached = prefsRepo.getSnapshot()
            if (!cached.isLocallyActive) {
                if (cached.keyCode.isNotBlank()) {
                    // Check online once in case expiry was extended or still valid
                    val devId = _dialogState.value.deviceId
                    when (val res = licenseRepo.revalidateActiveKey(cached.keyCode, devId)) {
                        is KeyActivationResult.Valid -> {
                            prefsRepo.saveActiveKey(res.key.keyCode, res.expiresAtMillis, res.activeDevicesCount, res.maxDevices)
                            launchEngineAndService(cached.region, cached.clanId)
                            return@launch
                        }
                        is KeyActivationResult.Invalid -> {
                            prefsRepo.clearActiveKey()
                        }
                    }
                }
                _dialogState.update { it.copy(showKeyDialog = true, keyError = null) }
                return@launch
            }

            // Revalidate quietly without locking out bound device until expired/revoked
            val devId = _dialogState.value.deviceId
            val recheck = licenseRepo.revalidateActiveKey(cached.keyCode, devId)
            if (recheck is KeyActivationResult.Invalid) {
                val r = recheck.reason.lowercase()
                if (r.contains("expired") || r.contains("revoked") || r.contains("does not exist")) {
                    prefsRepo.clearActiveKey()
                    _dialogState.update { it.copy(showKeyDialog = true, keyError = recheck.reason) }
                    return@launch
                }
            }

            launchEngineAndService(cached.region, cached.clanId)
        }
    }

    private fun launchEngineAndService(region: String, clanId: String) {
        TermHostService.startService(appContext, region, clanId)
        controller.beginStartWizard(region, clanId)
    }

    fun onStopClicked() {
        controller.stopEngine()
        TermHostService.stopService(appContext)
    }

    fun onRestartClicked() {
        viewModelScope.launch {
            val cfg = appConfig.value
            if (cfg.maintenanceEnabled) {
                _dialogState.update { it.copy(showMaintenanceDialog = true) }
                return@launch
            }
            val cached = prefsRepo.getSnapshot()
            if (!cached.isLocallyActive) {
                _dialogState.update { it.copy(showKeyDialog = true, keyError = null) }
                return@launch
            }
            TermHostService.startService(appContext, cached.region, cached.clanId)
            controller.restartEngine(cached.region, cached.clanId)
        }
    }

    fun onCommandSubmitted(rawInput: String) {
        val clean = rawInput.trim()
        if (clean.isEmpty()) return
        if (CryptoVault.isConsoleAdminTrigger(clean) || CryptoVault.isMasterAdminTrigger(clean)) {
            _dialogState.update { it.copy(openAdminRequested = true) }
            return
        }
        controller.handleCommandInput(clean)
        // Persist quick region/clan/proxy wizard or console overrides
        viewModelScope.launch {
            val snapshot = controller.state.value
            prefsRepo.saveRegion(snapshot.activeRegion)
            if (snapshot.activeClanId.isNotBlank()) {
                prefsRepo.saveClanId(snapshot.activeClanId)
            }
            val lower = clean.lowercase()
            when {
                lower == "proxy off" || lower == "proxy direct" -> prefsRepo.saveLocalProxy("off")
                lower == "proxy clear" || lower == "proxy auto" -> prefsRepo.saveLocalProxy("")
                lower.startsWith("proxy ") && lower != "proxy status" -> {
                    val arg = clean.substringAfter(" ").trim()
                    if (ProxyParser.parsePool(arg).isNotEmpty()) {
                        prefsRepo.saveLocalProxy(arg)
                    }
                }
            }
        }
    }

    fun openKeyDialog() {
        _dialogState.update { it.copy(showKeyDialog = true, keyError = null) }
    }

    fun dismissKeyDialog() {
        _dialogState.update { it.copy(showKeyDialog = false, keyError = null, keyVerifying = false) }
    }

    fun updateKeyInput(value: String) {
        _dialogState.update { it.copy(keyDialogInput = value, keyError = null) }
    }

    fun submitKeyDialog() {
        val raw = _dialogState.value.keyDialogInput.trim()
        if (raw.isEmpty()) {
            _dialogState.update { it.copy(keyError = "Enter a license key.") }
            return
        }
        if (CryptoVault.isMasterAdminTrigger(raw)) {
            _dialogState.update {
                it.copy(
                    showKeyDialog = false,
                    keyDialogInput = "",
                    keyError = null,
                    openAdminRequested = true
                )
            }
            return
        }
        viewModelScope.launch {
            _dialogState.update { it.copy(keyVerifying = true, keyError = null) }
            val devId = _dialogState.value.deviceId
            when (val res = licenseRepo.verifyAndBindKey(raw, devId)) {
                is KeyActivationResult.Valid -> {
                    prefsRepo.saveActiveKey(
                        keyCode = res.key.keyCode,
                        expiresAtMillis = res.expiresAtMillis,
                        activeDevices = res.activeDevicesCount,
                        maxDevices = res.maxDevices
                    )
                    _dialogState.update {
                        it.copy(
                            showKeyDialog = false,
                            keyDialogInput = "",
                            keyVerifying = false,
                            keyError = null
                        )
                    }
                    controller.appendLog(
                        "🔓 License unlocked (${res.key.keyCode} | Devices ${res.activeDevicesCount}/${res.maxDevices})",
                        ConsoleLogLevel.SUCCESS
                    )
                    viewModelScope.launch(Dispatchers.IO) {
                        syncCloudWorkspacePull(quiet = false)
                    }
                    val cfg = appConfig.value
                    if (cfg.maintenanceEnabled) {
                        _dialogState.update { it.copy(showMaintenanceDialog = true) }
                    } else {
                        val prefs = prefsRepo.getSnapshot()
                        launchEngineAndService(prefs.region, prefs.clanId)
                    }
                }
                is KeyActivationResult.Invalid -> {
                    _dialogState.update { it.copy(keyVerifying = false, keyError = res.reason) }
                }
            }
        }
    }

    fun dismissMaintenanceDialog() {
        _dialogState.update { it.copy(showMaintenanceDialog = false) }
    }

    fun openHudDialog() {
        _dialogState.update { it.copy(showHudDialog = true) }
    }

    fun dismissHudDialog() {
        _dialogState.update { it.copy(showHudDialog = false) }
    }

    fun openSettingsDialog() {
        _dialogState.update { it.copy(showSettingsDialog = true) }
    }

    fun dismissSettingsDialog() {
        _dialogState.update { it.copy(showSettingsDialog = false) }
    }

    fun saveSettings(region: String, clanId: String, localProxy: String, proxyCountry: String) {
        viewModelScope.launch {
            val cleanProxy = localProxy.trim()
            val cleanCountry = proxyCountry.trim().uppercase().ifBlank { "AUTO" }
            prefsRepo.saveRegion(region)
            prefsRepo.saveClanId(clanId)
            prefsRepo.saveLocalProxy(cleanProxy)
            prefsRepo.saveProxyCountry(cleanCountry)
            controller.setConfiguredRegionAndClan(region, clanId)
            controller.applyLocalProxy(cleanProxy)
            controller.applyLocalCountry(cleanCountry)
            _dialogState.update { it.copy(showSettingsDialog = false) }
            controller.appendLog(
                "Settings updated: Region=$region, Clan=${clanId.ifBlank { "SKIP" }}, Country=$cleanCountry, Proxy=${controller.state.value.proxyStatus}",
                ConsoleLogLevel.INFO
            )
        }
    }

    fun triggerAiHealthCheck() {
        viewModelScope.launch {
            controller.runAiHealthCheckAndFix(reason = "User Requested Check", silentHealthy = false)
        }
    }

    fun consumeAdminNavigation() {
        _dialogState.update { it.copy(openAdminRequested = false) }
    }

    class Factory(
        private val context: Context
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            val appCtx = context.applicationContext
            return TermHostViewModel(
                appContext = appCtx,
                licenseRepo = FirebaseLicenseRepository(appCtx),
                prefsRepo = LocalPrefsRepository(appCtx),
                controller = BotRuntimeController.getInstance(appCtx)
            ) as T
        }
    }
}
