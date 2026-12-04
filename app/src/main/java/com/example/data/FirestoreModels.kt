package com.example.data

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

@Keep
@IgnoreExtraProperties
data class AppConfigDoc(
    @DocumentId val id: String = "settings",
    val maintenanceEnabled: Boolean = false,
    val maintenanceMessage: String = "System maintenance in progress. Join Telegram for updates.",
    val telegramUrl: String = "https://t.me/srgamerpro",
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
    val updatedBy: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class LicenseKeyDoc(
    @DocumentId val id: String = "",
    val keyCode: String = "",
    val maxDevices: Long = 1L,
    val durationMinutes: Long = 60L,
    val activeDevices: List<String> = emptyList(),
    val revoked: Boolean = false,
    val createdBy: String = "",
    val firstActivatedAt: Timestamp? = null,
    val expiresAt: Timestamp? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class AdminUserDoc(
    @DocumentId val id: String = "",
    val role: String = "admin"
)

@Keep
@IgnoreExtraProperties
data class BotWorkspaceDoc(
    @DocumentId val id: String = "",
    val workspaceId: String = "",
    val gloryCount: Long = 0L,
    val matchesCompleted: Long = 0L,
    val activeRegion: String = "BD",
    val activeClanId: String = "",
    val encryptedAccountsBlob: String = "",
    val encryptedDevicesBlob: String = "",
    val encryptedClanStateBlob: String = "",
    val encryptedTeamsBlob: String = "",
    val autoCreatedFiles: List<String> = emptyList(),
    val syncVersion: Long = 1L,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

sealed class UiState<out T> {
    data object Loading : UiState<Nothing>()
    data class Success<T>(val data: T) : UiState<T>()
    data class Error(val message: String) : UiState<Nothing>()
}

sealed class KeyActivationResult {
    data class Valid(
        val key: LicenseKeyDoc,
        val expiresAtMillis: Long,
        val activeDevicesCount: Int,
        val maxDevices: Int
    ) : KeyActivationResult()

    data class Invalid(val reason: String) : KeyActivationResult()
}
