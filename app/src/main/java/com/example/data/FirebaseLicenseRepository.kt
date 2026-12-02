package com.example.data

import android.content.Context
import com.example.R
import com.google.firebase.Timestamp
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.tasks.await
import java.security.SecureRandom
import java.util.Date

class FirebaseLicenseRepository(private val db: FirebaseFirestore) {

    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    companion object {
        private const val ADMIN_ACTOR = "sr_admin"
        private const val APP_CONFIG_COLLECTION = "app_config"
        private const val APP_CONFIG_DOC = "settings"
        private const val LICENSE_KEYS_COLLECTION = "license_keys"
        private const val KEY_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        private val rng = SecureRandom()
    }

    fun observeAppConfig(): Flow<AppConfigDoc> = callbackFlow {
        val docRef = db.collection(APP_CONFIG_COLLECTION).document(APP_CONFIG_DOC)
        val reg = docRef.addSnapshotListener { snap, err ->
            if (err != null) {
                ErrorHandling.handleFirestoreError(err, OperationType.GET, "$APP_CONFIG_COLLECTION/$APP_CONFIG_DOC")
                trySend(AppConfigDoc())
                return@addSnapshotListener
            }
            val parsed = snap?.toObject(AppConfigDoc::class.java) ?: AppConfigDoc()
            trySend(parsed)
        }
        awaitClose { reg.remove() }
    }

    fun observeLicenseKeys(): Flow<UiState<List<LicenseKeyDoc>>> = callbackFlow {
        val query = db.collection(LICENSE_KEYS_COLLECTION)
            .whereEqualTo("createdBy", ADMIN_ACTOR)
        val reg = query.addSnapshotListener { snap, err ->
            if (err != null) {
                ErrorHandling.handleFirestoreError(err, OperationType.LIST, LICENSE_KEYS_COLLECTION)
                trySend(UiState.Error(err.localizedMessage ?: "Failed to load license keys"))
                return@addSnapshotListener
            }
            val list = snap?.documents
                ?.mapNotNull { it.toObject(LicenseKeyDoc::class.java) }
                ?.sortedByDescending { it.createdAt?.toDate()?.time ?: 0L }
                ?: emptyList()
            trySend(UiState.Success(list))
        }
        awaitClose { reg.remove() }
    }

    suspend fun verifyAndBindKey(rawKeyCode: String, deviceId: String): KeyActivationResult {
        val keyCode = rawKeyCode.trim().uppercase()
        if (!keyCode.matches(Regex("^SR-GAMER-[A-Z0-9]{4,16}$"))) {
            return KeyActivationResult.Invalid("Invalid key format. Expected SR-GAMER-XXXX.")
        }
        val docRef = db.collection(LICENSE_KEYS_COLLECTION).document(keyCode)
        return try {
            val result = db.runTransaction { tx ->
                val snap = tx.get(docRef)
                if (!snap.exists()) {
                    throw KeyValidationException("License key does not exist.")
                }
                val doc = snap.toObject(LicenseKeyDoc::class.java)
                    ?: throw KeyValidationException("Malformed license key record.")
                if (doc.revoked) {
                    throw KeyValidationException("This license key has been revoked by admin.")
                }

                val nowMs = System.currentTimeMillis()
                val existingExpiry = doc.expiresAt
                if (existingExpiry != null && existingExpiry.toDate().time <= nowMs) {
                    throw KeyValidationException("This license key has expired.")
                }

                val devices = doc.activeDevices.toMutableList()
                val maxDev = doc.maxDevices.toInt().coerceAtLeast(1)

                if (devices.contains(deviceId)) {
                    val expMs = existingExpiry?.toDate()?.time
                        ?: (nowMs + doc.durationMinutes.coerceAtLeast(1L) * 60_000L)
                    KeyActivationResult.Valid(doc, expMs, devices.size, maxDev)
                } else {
                    if (devices.size >= maxDev) {
                        throw KeyValidationException("Device limit reached (${devices.size}/$maxDev devices bound).")
                    }
                    devices.add(deviceId)
                    if (doc.firstActivatedAt == null || doc.expiresAt == null) {
                        val expMs = nowMs + doc.durationMinutes.coerceAtLeast(1L) * 60_000L
                        val expTs = Timestamp(Date(expMs))
                        tx.update(
                            docRef,
                            mapOf(
                                "activeDevices" to devices,
                                "firstActivatedAt" to FieldValue.serverTimestamp(),
                                "expiresAt" to expTs,
                                "updatedAt" to FieldValue.serverTimestamp()
                            )
                        )
                        KeyActivationResult.Valid(
                            doc.copy(activeDevices = devices, expiresAt = expTs),
                            expMs,
                            devices.size,
                            maxDev
                        )
                    } else {
                        val expMs = doc.expiresAt.toDate().time
                        tx.update(
                            docRef,
                            mapOf(
                                "activeDevices" to devices,
                                "updatedAt" to FieldValue.serverTimestamp()
                            )
                        )
                        KeyActivationResult.Valid(
                            doc.copy(activeDevices = devices),
                            expMs,
                            devices.size,
                            maxDev
                        )
                    }
                }
            }.await()
            result
        } catch (e: KeyValidationException) {
            KeyActivationResult.Invalid(e.message ?: "Invalid license key.")
        } catch (e: Exception) {
            ErrorHandling.handleFirestoreError(e, OperationType.UPDATE, "$LICENSE_KEYS_COLLECTION/$keyCode")
            val msg = when {
                e is FirebaseFirestoreException && e.code == FirebaseFirestoreException.Code.PERMISSION_DENIED ->
                    "Key verification denied (expired, revoked, or device limit full)."
                else -> e.localizedMessage ?: "Failed to verify license key."
            }
            KeyActivationResult.Invalid(msg)
        }
    }

    suspend fun revalidateActiveKey(keyCode: String, deviceId: String): KeyActivationResult {
        val clean = keyCode.trim().uppercase()
        if (clean.isBlank()) return KeyActivationResult.Invalid("No key active.")
        return verifyAndBindKey(clean, deviceId)
    }

    fun generateRandomKeyCode(): String {
        val suffix = buildString(8) {
            repeat(8) {
                append(KEY_ALPHABET[rng.nextInt(KEY_ALPHABET.length)])
            }
        }
        return "SR-GAMER-$suffix"
    }

    suspend fun createLicenseKey(
        maxDevices: Int,
        durationMinutes: Long
    ): Result<LicenseKeyDoc> {
        val boundedDevices = maxDevices.coerceIn(1, 1000).toLong()
        val boundedMinutes = durationMinutes.coerceIn(1L, 5_256_000L)
        val keyCode = generateRandomKeyCode()
        val docRef = db.collection(LICENSE_KEYS_COLLECTION).document(keyCode)

        val payload = hashMapOf<String, Any>(
            "keyCode" to keyCode,
            "maxDevices" to boundedDevices,
            "durationMinutes" to boundedMinutes,
            "activeDevices" to emptyList<String>(),
            "revoked" to false,
            "createdBy" to ADMIN_ACTOR,
            "createdAt" to FieldValue.serverTimestamp(),
            "updatedAt" to FieldValue.serverTimestamp()
        )
        return try {
            docRef.set(payload).await()
            Result.success(
                LicenseKeyDoc(
                    id = keyCode,
                    keyCode = keyCode,
                    maxDevices = boundedDevices,
                    durationMinutes = boundedMinutes,
                    activeDevices = emptyList(),
                    revoked = false,
                    createdBy = ADMIN_ACTOR
                )
            )
        } catch (e: Exception) {
            ErrorHandling.handleFirestoreError(e, OperationType.CREATE, "$LICENSE_KEYS_COLLECTION/$keyCode")
            Result.failure(e)
        }
    }

    suspend fun toggleRevokeKey(keyCode: String, revoked: Boolean): Result<Unit> {
        val docRef = db.collection(LICENSE_KEYS_COLLECTION).document(keyCode)
        return try {
            docRef.update(
                mapOf(
                    "revoked" to revoked,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: Exception) {
            ErrorHandling.handleFirestoreError(e, OperationType.UPDATE, "$LICENSE_KEYS_COLLECTION/$keyCode")
            Result.failure(e)
        }
    }

    suspend fun deleteLicenseKey(keyCode: String): Result<Unit> {
        val docRef = db.collection(LICENSE_KEYS_COLLECTION).document(keyCode)
        return try {
            docRef.delete().await()
            Result.success(Unit)
        } catch (e: Exception) {
            ErrorHandling.handleFirestoreError(e, OperationType.DELETE, "$LICENSE_KEYS_COLLECTION/$keyCode")
            Result.failure(e)
        }
    }

    suspend fun updateAppConfig(
        maintenanceEnabled: Boolean,
        maintenanceMessage: String,
        telegramUrl: String
    ): Result<Unit> {
        val docRef = db.collection(APP_CONFIG_COLLECTION).document(APP_CONFIG_DOC)
        return try {
            db.runTransaction { tx ->
                val snap = tx.get(docRef)
                val cleanMsg = maintenanceMessage.trim().take(500)
                val cleanTg = telegramUrl.trim().take(300)
                if (!snap.exists()) {
                    tx.set(
                        docRef,
                        mapOf(
                            "maintenanceEnabled" to maintenanceEnabled,
                            "maintenanceMessage" to cleanMsg,
                            "telegramUrl" to cleanTg,
                            "updatedBy" to ADMIN_ACTOR,
                            "createdAt" to FieldValue.serverTimestamp(),
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    )
                } else {
                    tx.update(
                        docRef,
                        mapOf(
                            "maintenanceEnabled" to maintenanceEnabled,
                            "maintenanceMessage" to cleanMsg,
                            "telegramUrl" to cleanTg,
                            "updatedBy" to ADMIN_ACTOR,
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    )
                }
            }.await()
            Result.success(Unit)
        } catch (e: Exception) {
            ErrorHandling.handleFirestoreError(e, OperationType.WRITE, "$APP_CONFIG_COLLECTION/$APP_CONFIG_DOC")
            Result.failure(e)
        }
    }

    private class KeyValidationException(message: String) : Exception(message)
}
