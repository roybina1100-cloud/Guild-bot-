package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.srTermHostDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "sr_termhost_prefs"
)

data class CachedLicenseState(
    val keyCode: String = "",
    val expiresAtMillis: Long = 0L,
    val activeDevices: Int = 0,
    val maxDevices: Int = 1,
    val region: String = "BD",
    val clanId: String = "",
    val localProxy: String = "",
    val proxyCountry: String = "AUTO"
) {
    val isLocallyActive: Boolean
        get() = keyCode.isNotBlank() && expiresAtMillis > System.currentTimeMillis()
}

class LocalPrefsRepository(private val context: Context) {

    private val appContext = context.applicationContext

    private object Keys {
        val KEY_CODE = stringPreferencesKey("active_key_code")
        val KEY_EXPIRES_MS = longPreferencesKey("active_key_expires_ms")
        val KEY_ACTIVE_DEVICES = intPreferencesKey("active_key_devices")
        val KEY_MAX_DEVICES = intPreferencesKey("active_key_max_devices")
        val REGION = stringPreferencesKey("selected_region")
        val CLAN_ID = stringPreferencesKey("saved_clan_id")
        val LOCAL_PROXY = stringPreferencesKey("local_proxy")
        val PROXY_COUNTRY = stringPreferencesKey("proxy_country")
    }

    val stateFlow: Flow<CachedLicenseState> = appContext.srTermHostDataStore.data.map { prefs ->
        CachedLicenseState(
            keyCode = prefs[Keys.KEY_CODE] ?: "",
            expiresAtMillis = prefs[Keys.KEY_EXPIRES_MS] ?: 0L,
            activeDevices = prefs[Keys.KEY_ACTIVE_DEVICES] ?: 0,
            maxDevices = prefs[Keys.KEY_MAX_DEVICES] ?: 1,
            region = prefs[Keys.REGION] ?: "BD",
            clanId = prefs[Keys.CLAN_ID] ?: "",
            localProxy = prefs[Keys.LOCAL_PROXY] ?: "",
            proxyCountry = prefs[Keys.PROXY_COUNTRY] ?: "AUTO"
        )
    }

    suspend fun getSnapshot(): CachedLicenseState = stateFlow.first()

    suspend fun saveActiveKey(
        keyCode: String,
        expiresAtMillis: Long,
        activeDevices: Int,
        maxDevices: Int
    ) {
        appContext.srTermHostDataStore.edit { prefs ->
            prefs[Keys.KEY_CODE] = keyCode
            prefs[Keys.KEY_EXPIRES_MS] = expiresAtMillis
            prefs[Keys.KEY_ACTIVE_DEVICES] = activeDevices
            prefs[Keys.KEY_MAX_DEVICES] = maxDevices
        }
    }

    suspend fun clearActiveKey() {
        appContext.srTermHostDataStore.edit { prefs ->
            prefs.remove(Keys.KEY_CODE)
            prefs.remove(Keys.KEY_EXPIRES_MS)
            prefs.remove(Keys.KEY_ACTIVE_DEVICES)
            prefs.remove(Keys.KEY_MAX_DEVICES)
        }
    }

    suspend fun saveRegion(region: String) {
        val clean = if (region.equals("IND", ignoreCase = true)) "IND" else "BD"
        appContext.srTermHostDataStore.edit { prefs ->
            prefs[Keys.REGION] = clean
        }
    }

    suspend fun saveClanId(clanId: String) {
        appContext.srTermHostDataStore.edit { prefs ->
            prefs[Keys.CLAN_ID] = clanId.trim()
        }
    }

    suspend fun saveLocalProxy(proxy: String) {
        appContext.srTermHostDataStore.edit { prefs ->
            prefs[Keys.LOCAL_PROXY] = proxy.trim().take(240)
        }
    }

    suspend fun saveProxyCountry(country: String) {
        val clean = country.trim().uppercase().filter { it.isLetterOrDigit() }.ifBlank { "AUTO" }.take(8)
        appContext.srTermHostDataStore.edit { prefs ->
            prefs[Keys.PROXY_COUNTRY] = clean
        }
    }
}
