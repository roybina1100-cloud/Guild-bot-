package com.example.ui.admin

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.AppConfigDoc
import com.example.data.FirebaseLicenseRepository
import com.example.data.LicenseKeyDoc
import com.example.data.UiState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class DurationUnit(val label: String, val multiplierMinutes: Long) {
    MINUTES("Min", 1L),
    HOURS("Hrs", 60L),
    DAYS("Days", 1440L)
}

data class AdminPanelUiState(
    val maxDevicesText: String = "1",
    val durationText: String = "60",
    val durationUnit: DurationUnit = DurationUnit.MINUTES,
    val isGeneratingKey: Boolean = false,
    val lastGeneratedKey: String? = null,
    val maintenanceEnabled: Boolean = false,
    val maintenanceMessage: String = "System maintenance in progress. Join Telegram for updates.",
    val telegramUrl: String = "https://t.me/srgamerpro",
    val isSavingMaintenance: Boolean = false,
    val proxyEnabled: Boolean = false,
    val proxyList: String = "",
    val autoProxyEnabled: Boolean = true,
    val proxyCountry: String = "AUTO",
    val aiAutoFixEnabled: Boolean = true,
    val releaseVersion: String = "OB55",
    val gameVersion: String = "1.132.21",
    val loginUrl: String = "https://loginbp.ppmainecoonghj.com/",
    val gopUrl: String = "https://100067.connect.garena.com",
    val defaultBio: String = "TELEGRAM @srgamerpro join for guild Glory",
    val nickPrefix: String = "SR",
    val configVersion: Long = 1L,
    val isSavingEngineSync: Boolean = false,
    val feedbackMessage: String? = null,
    val isFeedbackError: Boolean = false
)

class AdminViewModel(
    private val licenseRepo: FirebaseLicenseRepository
) : ViewModel() {

    val keysState: StateFlow<UiState<List<LicenseKeyDoc>>> =
        licenseRepo.observeLicenseKeys()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), UiState.Loading)

    private val _uiState = MutableStateFlow(AdminPanelUiState())
    val uiState: StateFlow<AdminPanelUiState> = _uiState.asStateFlow()

    private var configInitialized = false

    init {
        viewModelScope.launch {
            licenseRepo.observeAppConfig().collect { cfg: AppConfigDoc ->
                if (!configInitialized) {
                    configInitialized = true
                    _uiState.update {
                        it.copy(
                            maintenanceEnabled = cfg.maintenanceEnabled,
                            maintenanceMessage = cfg.maintenanceMessage,
                            telegramUrl = cfg.telegramUrl,
                            proxyEnabled = cfg.proxyEnabled,
                            proxyList = cfg.proxyList,
                            autoProxyEnabled = cfg.autoProxyEnabled,
                            proxyCountry = cfg.proxyCountry,
                            aiAutoFixEnabled = cfg.aiAutoFixEnabled,
                            releaseVersion = cfg.releaseVersion,
                            gameVersion = cfg.gameVersion,
                            loginUrl = cfg.loginUrl,
                            gopUrl = cfg.gopUrl,
                            defaultBio = cfg.defaultBio,
                            nickPrefix = cfg.nickPrefix,
                            configVersion = cfg.configVersion
                        )
                    }
                } else {
                    _uiState.update { it.copy(configVersion = cfg.configVersion) }
                }
            }
        }
    }

    fun updateMaxDevices(value: String) {
        val digits = value.filter { it.isDigit() }.take(4)
        _uiState.update { it.copy(maxDevicesText = digits) }
    }

    fun updateDuration(value: String) {
        val digits = value.filter { it.isDigit() }.take(5)
        _uiState.update { it.copy(durationText = digits) }
    }

    fun updateDurationUnit(unit: DurationUnit) {
        _uiState.update { it.copy(durationUnit = unit) }
    }

    fun updateMaintenanceEnabled(enabled: Boolean) {
        _uiState.update { it.copy(maintenanceEnabled = enabled) }
    }

    fun updateMaintenanceMessage(msg: String) {
        _uiState.update { it.copy(maintenanceMessage = msg) }
    }

    fun updateTelegramUrl(url: String) {
        _uiState.update { it.copy(telegramUrl = url) }
    }

    fun updateProxyEnabled(enabled: Boolean) {
        _uiState.update { it.copy(proxyEnabled = enabled) }
    }

    fun updateProxyList(value: String) {
        _uiState.update { it.copy(proxyList = value.take(4000)) }
    }

    fun updateAutoProxyEnabled(enabled: Boolean) {
        _uiState.update { it.copy(autoProxyEnabled = enabled) }
    }

    fun updateProxyCountry(country: String) {
        _uiState.update { it.copy(proxyCountry = country.trim().uppercase().take(8).ifBlank { "AUTO" }) }
    }

    fun updateAiAutoFixEnabled(enabled: Boolean) {
        _uiState.update { it.copy(aiAutoFixEnabled = enabled) }
    }

    fun updateReleaseVersion(value: String) {
        _uiState.update { it.copy(releaseVersion = value.take(32)) }
    }

    fun updateGameVersion(value: String) {
        _uiState.update { it.copy(gameVersion = value.take(32)) }
    }

    fun updateLoginUrl(value: String) {
        _uiState.update { it.copy(loginUrl = value.take(200)) }
    }

    fun updateGopUrl(value: String) {
        _uiState.update { it.copy(gopUrl = value.take(200)) }
    }

    fun updateDefaultBio(value: String) {
        _uiState.update { it.copy(defaultBio = value.take(160)) }
    }

    fun updateNickPrefix(value: String) {
        _uiState.update { it.copy(nickPrefix = value.filter { ch -> ch.isLetterOrDigit() }.take(8)) }
    }

    fun clearFeedback() {
        _uiState.update { it.copy(feedbackMessage = null) }
    }

    fun generateKey() {
        val cur = _uiState.value
        val devices = (cur.maxDevicesText.toIntOrNull() ?: 1).coerceIn(1, 1000)
        val rawDur = (cur.durationText.toLongOrNull() ?: 1L).coerceAtLeast(1L)
        val totalMinutes = (rawDur * cur.durationUnit.multiplierMinutes).coerceIn(1L, 5_256_000L)

        viewModelScope.launch {
            _uiState.update { it.copy(isGeneratingKey = true, feedbackMessage = null) }
            val result = licenseRepo.createLicenseKey(
                maxDevices = devices,
                durationMinutes = totalMinutes
            )
            result.fold(
                onSuccess = { created ->
                    _uiState.update {
                        it.copy(
                            isGeneratingKey = false,
                            lastGeneratedKey = created.keyCode,
                            feedbackMessage = "Generated ${created.keyCode} ($devices device(s), ${totalMinutes}m)",
                            isFeedbackError = false
                        )
                    }
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            isGeneratingKey = false,
                            feedbackMessage = err.localizedMessage ?: "Failed to create license key",
                            isFeedbackError = true
                        )
                    }
                }
            )
        }
    }

    fun toggleRevokeKey(keyCode: String, currentlyRevoked: Boolean) {
        viewModelScope.launch {
            val res = licenseRepo.toggleRevokeKey(keyCode, !currentlyRevoked)
            res.onFailure { err ->
                _uiState.update {
                    it.copy(
                        feedbackMessage = err.localizedMessage ?: "Failed to update key status",
                        isFeedbackError = true
                    )
                }
            }
        }
    }

    fun deleteKey(keyCode: String) {
        viewModelScope.launch {
            val res = licenseRepo.deleteLicenseKey(keyCode)
            res.onSuccess {
                _uiState.update {
                    it.copy(
                        feedbackMessage = "Deleted $keyCode",
                        isFeedbackError = false
                    )
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        feedbackMessage = err.localizedMessage ?: "Failed to delete key",
                        isFeedbackError = true
                    )
                }
            }
        }
    }

    fun saveMaintenanceConfig() {
        val cur = _uiState.value
        val msg = cur.maintenanceMessage.ifBlank { "System maintenance in progress. Join Telegram for updates." }
        val tg = cur.telegramUrl.ifBlank { "https://t.me/srgamerpro" }
        viewModelScope.launch {
            _uiState.update { it.copy(isSavingMaintenance = true, feedbackMessage = null) }
            val res = licenseRepo.updateAppConfig(
                maintenanceEnabled = cur.maintenanceEnabled,
                maintenanceMessage = msg,
                telegramUrl = tg,
                proxyEnabled = cur.proxyEnabled,
                proxyList = cur.proxyList,
                autoProxyEnabled = cur.autoProxyEnabled,
                proxyCountry = cur.proxyCountry,
                aiAutoFixEnabled = cur.aiAutoFixEnabled,
                releaseVersion = cur.releaseVersion,
                gameVersion = cur.gameVersion,
                loginUrl = cur.loginUrl,
                gopUrl = cur.gopUrl,
                defaultBio = cur.defaultBio,
                nickPrefix = cur.nickPrefix
            )
            res.fold(
                onSuccess = { newVer ->
                    _uiState.update {
                        it.copy(
                            isSavingMaintenance = false,
                            configVersion = newVer,
                            feedbackMessage = if (cur.maintenanceEnabled) "Maintenance Mode ENABLED (v$newVer)" else "Maintenance Mode DISABLED (v$newVer)",
                            isFeedbackError = false
                        )
                    }
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            isSavingMaintenance = false,
                            feedbackMessage = err.localizedMessage ?: "Failed to save maintenance config",
                            isFeedbackError = true
                        )
                    }
                }
            )
        }
    }

    fun saveEngineSyncConfig() {
        val cur = _uiState.value
        val msg = cur.maintenanceMessage.ifBlank { "System maintenance in progress. Join Telegram for updates." }
        val tg = cur.telegramUrl.ifBlank { "https://t.me/srgamerpro" }
        viewModelScope.launch {
            _uiState.update { it.copy(isSavingEngineSync = true, feedbackMessage = null) }
            val res = licenseRepo.updateAppConfig(
                maintenanceEnabled = cur.maintenanceEnabled,
                maintenanceMessage = msg,
                telegramUrl = tg,
                proxyEnabled = cur.proxyEnabled,
                proxyList = cur.proxyList,
                autoProxyEnabled = cur.autoProxyEnabled,
                proxyCountry = cur.proxyCountry,
                aiAutoFixEnabled = cur.aiAutoFixEnabled,
                releaseVersion = cur.releaseVersion,
                gameVersion = cur.gameVersion,
                loginUrl = cur.loginUrl,
                gopUrl = cur.gopUrl,
                defaultBio = cur.defaultBio,
                nickPrefix = cur.nickPrefix
            )
            res.fold(
                onSuccess = { newVer ->
                    _uiState.update {
                        it.copy(
                            isSavingEngineSync = false,
                            configVersion = newVer,
                            feedbackMessage = "Online update v$newVer pushed to all user devices!",
                            isFeedbackError = false
                        )
                    }
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            isSavingEngineSync = false,
                            feedbackMessage = err.localizedMessage ?: "Failed to push online update",
                            isFeedbackError = true
                        )
                    }
                }
            )
        }
    }

    class Factory(
        private val context: Context
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return AdminViewModel(
                licenseRepo = FirebaseLicenseRepository(context.applicationContext)
            ) as T
        }
    }
}
