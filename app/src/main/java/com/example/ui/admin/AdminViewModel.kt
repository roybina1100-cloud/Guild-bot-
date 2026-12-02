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
    val hasCloudAdminPermission: Boolean = false,
    val isCheckingPermission: Boolean = true,
    val maxDevicesText: String = "1",
    val durationText: String = "60",
    val durationUnit: DurationUnit = DurationUnit.MINUTES,
    val isGeneratingKey: Boolean = false,
    val lastGeneratedKey: String? = null,
    val maintenanceEnabled: Boolean = false,
    val maintenanceMessage: String = "System maintenance in progress. Join Telegram for updates.",
    val telegramUrl: String = "https://t.me/srgamerpro",
    val isSavingMaintenance: Boolean = false,
    val feedbackMessage: String? = null,
    val isFeedbackError: Boolean = false
)

class AdminViewModel(
    private val adminUid: String,
    private val adminEmail: String?,
    private val emailVerified: Boolean,
    private val licenseRepo: FirebaseLicenseRepository
) : ViewModel() {

    private val isBootstrap = adminUid.isNotBlank() &&
        licenseRepo.isBootstrapAdminEmail(adminEmail, emailVerified)

    val keysState: StateFlow<UiState<List<LicenseKeyDoc>>> =
        if (adminUid.isNotBlank()) {
            licenseRepo.observeLicenseKeys(isBootstrap, adminUid)
                .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), UiState.Loading)
        } else {
            MutableStateFlow<UiState<List<LicenseKeyDoc>>>(UiState.Success(emptyList())).asStateFlow()
        }

    private val _uiState = MutableStateFlow(AdminPanelUiState())
    val uiState: StateFlow<AdminPanelUiState> = _uiState.asStateFlow()

    private var maintInitialized = false

    init {
        viewModelScope.launch {
            if (adminUid.isBlank()) {
                _uiState.update {
                    it.copy(
                        hasCloudAdminPermission = false,
                        isCheckingPermission = false
                    )
                }
            } else {
                val allowed = licenseRepo.checkFirestoreAdminAccess(adminUid, adminEmail, emailVerified)
                _uiState.update {
                    it.copy(
                        hasCloudAdminPermission = allowed,
                        isCheckingPermission = false
                    )
                }
            }
        }
        viewModelScope.launch {
            licenseRepo.observeAppConfig().collect { cfg: AppConfigDoc ->
                if (!maintInitialized) {
                    maintInitialized = true
                    _uiState.update {
                        it.copy(
                            maintenanceEnabled = cfg.maintenanceEnabled,
                            maintenanceMessage = cfg.maintenanceMessage,
                            telegramUrl = cfg.telegramUrl
                        )
                    }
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

    fun clearFeedback() {
        _uiState.update { it.copy(feedbackMessage = null) }
    }

    private fun requireCloudAdminReady(): Boolean {
        val cur = _uiState.value
        if (adminUid.isBlank() || !cur.hasCloudAdminPermission) {
            _uiState.update {
                it.copy(
                    feedbackMessage = if (adminUid.isBlank()) {
                        "Connect your Admin Google account above first before creating or modifying cloud keys."
                    } else {
                        "Cloud admin permission required ($adminEmail is not authorized)."
                    },
                    isFeedbackError = true
                )
            }
            return false
        }
        return true
    }

    fun generateKey() {
        if (!requireCloudAdminReady()) return
        val cur = _uiState.value
        val devices = (cur.maxDevicesText.toIntOrNull() ?: 1).coerceIn(1, 1000)
        val rawDur = (cur.durationText.toLongOrNull() ?: 1L).coerceAtLeast(1L)
        val totalMinutes = (rawDur * cur.durationUnit.multiplierMinutes).coerceIn(1L, 5_256_000L)

        viewModelScope.launch {
            _uiState.update { it.copy(isGeneratingKey = true, feedbackMessage = null) }
            val result = licenseRepo.createLicenseKey(
                adminUid = adminUid,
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
        if (!requireCloudAdminReady()) return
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
        if (!requireCloudAdminReady()) return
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
        if (!requireCloudAdminReady()) return
        val cur = _uiState.value
        val msg = cur.maintenanceMessage.ifBlank { "System maintenance in progress. Join Telegram for updates." }
        val tg = cur.telegramUrl.ifBlank { "https://t.me/srgamerpro" }
        viewModelScope.launch {
            _uiState.update { it.copy(isSavingMaintenance = true, feedbackMessage = null) }
            val res = licenseRepo.updateAppConfig(
                adminUid = adminUid,
                maintenanceEnabled = cur.maintenanceEnabled,
                maintenanceMessage = msg,
                telegramUrl = tg
            )
            res.fold(
                onSuccess = {
                    _uiState.update {
                        it.copy(
                            isSavingMaintenance = false,
                            feedbackMessage = if (cur.maintenanceEnabled) "Maintenance Mode ENABLED" else "Maintenance Mode DISABLED",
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

    class Factory(
        private val context: Context,
        private val adminUid: String,
        private val adminEmail: String?,
        private val emailVerified: Boolean
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return AdminViewModel(
                adminUid = adminUid,
                adminEmail = adminEmail,
                emailVerified = emailVerified,
                licenseRepo = FirebaseLicenseRepository(context.applicationContext)
            ) as T
        }
    }
}
