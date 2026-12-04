package com.example.security

import android.content.Context
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Encrypted local vault and runtime persistence manager.
 * All embedded bot datasets and dynamic credentials stay encrypted inside sr_vault.bin
 * and AES-256-GCM files in internal storage; zero plaintext .py/.json files are exposed.
 */
object CryptoVault {

    private const val VAULT_ASSET = "sr_vault.bin"
    private const val MAGIC_0: Byte = 0x53 // 'S'
    private const val MAGIC_1: Byte = 0x52 // 'R'
    private const val MAGIC_2: Byte = 0x56 // 'V'
    private const val MAGIC_3: Byte = 0x54 // 'T'

    private const val MASTER_GATE_HASH =
        "51427e28cd094a84ff033fad7c66613e35197a5ae23f65dfda3ac9e96675c13c"
    private const val CONSOLE_GATE_HASH =
        "d8005b216aea0fb14404e78d5175f961e3ec54fe8b7e9fbcdd5e73c8382f3d3c"
    private const val GATE_PREFIX = "SR_TH_GATE_V1:"

    private val lock = Any()
    private var cachedRoot: JSONObject? = null
    private val rng = SecureRandom()

    private fun deriveVaultKey(): ByteArray {
        val p1 = intArrayOf(
            0x6A, 0x3F, 0x91, 0xC4, 0x28, 0xE7, 0x55, 0x19,
            0xB2, 0x4D, 0x83, 0xF1, 0x0E, 0x76, 0xA9, 0x32
        )
        val p2 = intArrayOf(
            0x39, 0x6D, 0xE2, 0x8B, 0x71, 0xB4, 0x06, 0x4A,
            0xE5, 0x1F, 0xD0, 0xA3, 0x5D, 0x24, 0xFA, 0x61
        )
        val raw16 = ByteArray(16) { idx -> (p1[idx] xor p2[idx]).toByte() }
        val salt = "SR-TERMHOST-V1::".toByteArray(Charsets.UTF_8) +
            byteArrayOf(0x4B, 0x9E.toByte(), 0x12, 0x77)
        return MessageDigest.getInstance("SHA-256").run {
            update(raw16)
            update(salt)
            digest()
        }
    }

    private fun sha256Hex(text: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(text.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    fun isMasterAdminTrigger(input: String): Boolean {
        val clean = input.trim()
        if (clean.isEmpty()) return false
        return MessageDigest.isEqual(
            sha256Hex(GATE_PREFIX + clean).toByteArray(Charsets.UTF_8),
            MASTER_GATE_HASH.toByteArray(Charsets.UTF_8)
        )
    }

    fun isConsoleAdminTrigger(input: String): Boolean {
        val clean = input.trim()
        if (clean.isEmpty()) return false
        return MessageDigest.isEqual(
            sha256Hex(GATE_PREFIX + clean).toByteArray(Charsets.UTF_8),
            CONSOLE_GATE_HASH.toByteArray(Charsets.UTF_8)
        )
    }

    private fun decryptGcmGz(blob: ByteArray): ByteArray {
        require(blob.size > 4 + 12 + 16) { "Invalid encrypted vault blob size" }
        require(
            blob[0] == MAGIC_0 &&
                blob[1] == MAGIC_1 &&
                blob[2] == MAGIC_2 &&
                blob[3] == MAGIC_3
        ) { "Invalid vault header" }

        val nonce = blob.copyOfRange(4, 16)
        val cipherAndTag = blob.copyOfRange(16, blob.size)
        val keySpec = SecretKeySpec(deriveVaultKey(), "AES")
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, keySpec, GCMParameterSpec(128, nonce))
        val compressed = cipher.doFinal(cipherAndTag)

        GZIPInputStream(ByteArrayInputStream(compressed)).use { gz ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(8192)
            while (true) {
                val read = gz.read(buf)
                if (read <= 0) break
                out.write(buf, 0, read)
            }
            return out.toByteArray()
        }
    }

    private fun encryptGcmGz(plain: ByteArray): ByteArray {
        val gzOut = ByteArrayOutputStream()
        GZIPOutputStream(gzOut).use { gz -> gz.write(plain) }
        val compressed = gzOut.toByteArray()

        val nonce = ByteArray(12).also { rng.nextBytes(it) }
        val keySpec = SecretKeySpec(deriveVaultKey(), "AES")
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, keySpec, GCMParameterSpec(128, nonce))
        val cipherAndTag = cipher.doFinal(compressed)

        val out = ByteArrayOutputStream(4 + nonce.size + cipherAndTag.size)
        out.write(byteArrayOf(MAGIC_0, MAGIC_1, MAGIC_2, MAGIC_3))
        out.write(nonce)
        out.write(cipherAndTag)
        return out.toByteArray()
    }

    private fun loadBaseVault(context: Context): JSONObject {
        synchronized(lock) {
            cachedRoot?.let { return it }
            val rawBytes = context.applicationContext.assets.open(VAULT_ASSET).use { input ->
                input.readBytes()
            }
            val jsonText = String(decryptGcmGz(rawBytes), Charsets.UTF_8)
            val parsed = JSONObject(jsonText)
            cachedRoot = parsed
            return parsed
        }
    }

    private fun vaultDir(context: Context): File {
        val dir = File(context.applicationContext.filesDir, ".sr_sec_store")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    private fun readEncryptedJson(context: Context, fileName: String): String? {
        val file = File(vaultDir(context), fileName)
        if (!file.exists()) return null
        return runCatching {
            val bytes = file.readBytes()
            String(decryptGcmGz(bytes), Charsets.UTF_8)
        }.getOrNull()
    }

    private fun writeEncryptedJson(context: Context, fileName: String, content: String) {
        synchronized(lock) {
            val dir = vaultDir(context)
            val target = File(dir, fileName)
            val tmp = File(dir, "$fileName.tmp")
            tmp.writeBytes(encryptGcmGz(content.toByteArray(Charsets.UTF_8)))
            if (target.exists()) target.delete()
            tmp.renameTo(target)
        }
    }

    fun encryptStringToBase64(plainText: String): String {
        val raw = encryptGcmGz(plainText.toByteArray(Charsets.UTF_8))
        return android.util.Base64.encodeToString(raw, android.util.Base64.NO_WRAP)
    }

    fun decryptBase64ToString(b64: String): String? {
        if (b64.isBlank()) return null
        return runCatching {
            val raw = android.util.Base64.decode(b64.trim(), android.util.Base64.DEFAULT)
            String(decryptGcmGz(raw), Charsets.UTF_8)
        }.getOrNull()
    }

    fun ensureRuntimeSandboxInitialized(context: Context): List<String> {
        synchronized(lock) {
            val dir = vaultDir(context)
            val base = loadBaseVault(context)
            val created = mutableListOf<String>()

            fun ensureFile(name: String, defaultJson: () -> String) {
                val f = File(dir, name)
                val validExisting = f.exists() && runCatching {
                    decryptGcmGz(f.readBytes())
                    true
                }.getOrDefault(false)
                if (!validExisting) {
                    writeEncryptedJson(context, name, defaultJson())
                    created.add(name)
                }
            }

            ensureFile("vault_accounts.enc") {
                (base.optJSONArray("accounts") ?: JSONArray()).toString()
            }
            ensureFile("vault_devices.enc") {
                (base.optJSONObject("devices") ?: JSONObject()).toString()
            }
            ensureFile("vault_glory.enc") {
                val g = base.optJSONObject("glory")?.optInt("glory", 0) ?: 0
                JSONObject().apply {
                    put("glory", g)
                    put("updated_at", System.currentTimeMillis())
                }.toString()
            }
            ensureFile("vault_clans.enc") {
                (base.optJSONArray("clan_state") ?: JSONArray()).toString()
            }
            ensureFile("vault_tokens.enc") {
                (base.optJSONObject("token_cache") ?: JSONObject()).toString()
            }
            ensureFile("vault_teams.enc") {
                (base.optJSONObject("teams") ?: JSONObject()).toString()
            }
            ensureFile("vault_clan_history.enc") {
                (base.optJSONObject("clan_history") ?: JSONObject()).toString()
            }
            getOrCreateDeviceFingerprint(context)
            return created
        }
    }

    fun loadAccounts(context: Context): JSONArray {
        val runtime = readEncryptedJson(context, "vault_accounts.enc")
        if (!runtime.isNullOrBlank()) {
            runCatching { return JSONArray(runtime) }
        }
        val base = loadBaseVault(context)
        val arr = base.optJSONArray("accounts") ?: JSONArray()
        return JSONArray(arr.toString())
    }

    fun saveAccounts(context: Context, accounts: JSONArray) {
        writeEncryptedJson(context, "vault_accounts.enc", accounts.toString())
    }

    fun loadDevices(context: Context): JSONObject {
        val runtime = readEncryptedJson(context, "vault_devices.enc")
        if (!runtime.isNullOrBlank()) {
            runCatching { return JSONObject(runtime) }
        }
        val base = loadBaseVault(context)
        val obj = base.optJSONObject("devices") ?: JSONObject()
        return JSONObject(obj.toString())
    }

    fun saveDevices(context: Context, devices: JSONObject) {
        writeEncryptedJson(context, "vault_devices.enc", devices.toString())
    }

    fun loadGloryCount(context: Context): Int {
        val runtime = readEncryptedJson(context, "vault_glory.enc")
        if (!runtime.isNullOrBlank()) {
            runCatching { return JSONObject(runtime).optInt("glory", 0) }
        }
        val base = loadBaseVault(context)
        return base.optJSONObject("glory")?.optInt("glory", 0) ?: 0
    }

    fun saveGloryCount(context: Context, glory: Int) {
        val obj = JSONObject().apply {
            put("glory", glory)
            put("updated_at", System.currentTimeMillis())
        }
        writeEncryptedJson(context, "vault_glory.enc", obj.toString())
    }

    fun loadClanJoinedSet(context: Context): MutableSet<String> {
        val runtime = readEncryptedJson(context, "vault_clans.enc")
        val rawJson = runtime ?: loadBaseVault(context).opt("clan_state")?.toString()
        val out = mutableSetOf<String>()
        if (!rawJson.isNullOrBlank()) {
            runCatching {
                val arr = JSONArray(rawJson)
                for (i in 0 until arr.length()) {
                    val v = arr.optString(i, "").trim()
                    if (v.isNotEmpty()) out.add(v)
                }
            }
        }
        return out
    }

    fun saveClanJoinedSet(context: Context, joined: Set<String>) {
        val arr = JSONArray()
        joined.sorted().forEach { arr.put(it) }
        writeEncryptedJson(context, "vault_clans.enc", arr.toString())
    }

    fun loadTokenCache(context: Context): JSONObject {
        val runtime = readEncryptedJson(context, "vault_tokens.enc")
        if (!runtime.isNullOrBlank()) {
            runCatching { return JSONObject(runtime) }
        }
        val base = loadBaseVault(context)
        val obj = base.optJSONObject("token_cache") ?: JSONObject()
        return JSONObject(obj.toString())
    }

    fun saveTokenCache(context: Context, cache: JSONObject) {
        writeEncryptedJson(context, "vault_tokens.enc", cache.toString())
    }

    fun loadTeams(context: Context): JSONObject {
        val runtime = readEncryptedJson(context, "vault_teams.enc")
        if (!runtime.isNullOrBlank()) {
            runCatching { return JSONObject(runtime) }
        }
        val base = loadBaseVault(context)
        val obj = base.optJSONObject("teams") ?: JSONObject()
        return JSONObject(obj.toString())
    }

    fun saveTeams(context: Context, teams: JSONObject) {
        writeEncryptedJson(context, "vault_teams.enc", teams.toString())
    }

    fun exportCloudEncryptedBlobs(context: Context): Map<String, Any> {
        ensureRuntimeSandboxInitialized(context)
        val accountsStr = loadAccounts(context).toString()
        val devicesStr = loadDevices(context).toString()
        val clansArr = JSONArray().apply { loadClanJoinedSet(context).sorted().forEach { put(it) } }
        val teamsStr = loadTeams(context).toString()
        val dirFiles = vaultDir(context).listFiles()
            ?.map { it.name }
            ?.filter { it.endsWith(".enc") }
            ?.sorted()
            ?.take(20)
            ?: listOf("vault_accounts.enc", "vault_devices.enc", "vault_glory.enc", "vault_clans.enc")
        return mapOf(
            "encryptedAccountsBlob" to encryptStringToBase64(accountsStr),
            "encryptedDevicesBlob" to encryptStringToBase64(devicesStr),
            "encryptedClanStateBlob" to encryptStringToBase64(clansArr.toString()),
            "encryptedTeamsBlob" to encryptStringToBase64(teamsStr),
            "autoCreatedFiles" to dirFiles
        )
    }

    fun mergeCloudWorkspace(
        context: Context,
        encryptedAccountsBlob: String,
        encryptedDevicesBlob: String,
        encryptedClanStateBlob: String,
        encryptedTeamsBlob: String,
        remoteGlory: Int
    ): Int {
        ensureRuntimeSandboxInitialized(context)
        var addedAccounts = 0

        decryptBase64ToString(encryptedAccountsBlob)?.let { jsonStr ->
            runCatching {
                val remoteArr = JSONArray(jsonStr)
                val localArr = loadAccounts(context)
                val byUid = LinkedHashMap<String, JSONObject>()
                for (i in 0 until localArr.length()) {
                    val o = localArr.optJSONObject(i) ?: continue
                    val u = o.optString("uid", "").trim()
                    if (u.isNotEmpty()) byUid[u] = o
                }
                for (i in 0 until remoteArr.length()) {
                    val o = remoteArr.optJSONObject(i) ?: continue
                    val u = o.optString("uid", "").trim()
                    if (u.isNotEmpty() && !byUid.containsKey(u)) {
                        byUid[u] = o
                        addedAccounts++
                    }
                }
                if (addedAccounts > 0) {
                    val merged = JSONArray()
                    byUid.values.forEach { merged.put(it) }
                    saveAccounts(context, merged)
                }
            }
        }

        decryptBase64ToString(encryptedDevicesBlob)?.let { jsonStr ->
            runCatching {
                val remoteDev = JSONObject(jsonStr)
                val localDev = loadDevices(context)
                var changed = false
                remoteDev.keys().forEach { k ->
                    if (!localDev.has(k)) {
                        localDev.put(k, remoteDev.opt(k))
                        changed = true
                    }
                }
                if (changed) saveDevices(context, localDev)
            }
        }

        decryptBase64ToString(encryptedClanStateBlob)?.let { jsonStr ->
            runCatching {
                val remoteClans = JSONArray(jsonStr)
                val mergedSet = loadClanJoinedSet(context)
                val prevSize = mergedSet.size
                for (i in 0 until remoteClans.length()) {
                    val item = remoteClans.optString(i, "").trim()
                    if (item.isNotEmpty()) mergedSet.add(item)
                }
                if (mergedSet.size > prevSize) {
                    saveClanJoinedSet(context, mergedSet)
                }
            }
        }

        decryptBase64ToString(encryptedTeamsBlob)?.let { jsonStr ->
            runCatching {
                val remoteTeams = JSONObject(jsonStr)
                val localTeams = loadTeams(context)
                var changed = false
                remoteTeams.keys().forEach { k ->
                    if (!localTeams.has(k)) {
                        localTeams.put(k, remoteTeams.opt(k))
                        changed = true
                    }
                }
                if (changed) saveTeams(context, localTeams)
            }
        }

        val localGlory = loadGloryCount(context)
        if (remoteGlory > localGlory) {
            saveGloryCount(context, remoteGlory)
        }
        return addedAccounts
    }

    data class EncryptedModuleMeta(
        val name: String,
        val bytes: Int,
        val sha256Prefix: String
    )

    fun getScriptManifestSummary(context: Context): List<EncryptedModuleMeta> {
        val base = loadBaseVault(context)
        val arr = base.optJSONArray("script_manifest") ?: return emptyList()
        val out = mutableListOf<EncryptedModuleMeta>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val name = o.optString("name", "").trim()
            if (name.isNotEmpty()) {
                out.add(
                    EncryptedModuleMeta(
                        name = name,
                        bytes = o.optInt("bytes", 0),
                        sha256Prefix = o.optString("sha256", "")
                    )
                )
            }
        }
        return out
    }

    fun getSandboxEncFiles(context: Context): List<String> {
        ensureRuntimeSandboxInitialized(context)
        return vaultDir(context).listFiles()
            ?.filter { it.isFile && it.name.endsWith(".enc") }
            ?.sortedBy { it.name }
            ?.map { "${it.name} (${it.length()} B, AES-256-GCM)" }
            ?: emptyList()
    }

    fun getOrCreateDeviceFingerprint(context: Context): String {
        val existing = readEncryptedJson(context, "vault_devid.enc")
        if (!existing.isNullOrBlank() && existing.length in 8..120) {
            return existing.trim()
        }
        val rawSeed = "${Build.BRAND}-${Build.MODEL}-${UUID.randomUUID()}"
        val shortHash = sha256Hex(rawSeed).take(24).uppercase()
        val deviceId = "DEV-$shortHash"
        writeEncryptedJson(context, "vault_devid.enc", deviceId)
        return deviceId
    }
}
