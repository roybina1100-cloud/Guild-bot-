package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.security.CryptoVault
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    @Test
    fun `read string from context`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val appName = context.getString(R.string.app_name)
        assertEquals("SR TermHost", appName)
    }

    @Test
    fun `encrypted vault loads all 13 uploaded files and auto creates encrypted sandbox`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val secDir = File(context.filesDir, ".sr_sec_store")
        secDir.deleteRecursively()

        val created = CryptoVault.ensureRuntimeSandboxInitialized(context)
        assertTrue(created.contains("vault_accounts.enc"))
        assertTrue(created.contains("vault_devices.enc"))
        assertTrue(created.contains("vault_glory.enc"))
        assertTrue(created.contains("vault_clans.enc"))
        assertTrue(created.contains("vault_tokens.enc"))
        assertTrue(created.contains("vault_teams.enc"))
        assertTrue(created.contains("vault_clan_history.enc"))

        // Verify .enc files on disk are AES-256-GCM encrypted (SRVT header) and not plaintext JSON
        val accountsEncBytes = File(secDir, "vault_accounts.enc").readBytes()
        assertTrue(accountsEncBytes.size > 32)
        assertEquals('S'.code.toByte(), accountsEncBytes[0])
        assertEquals('R'.code.toByte(), accountsEncBytes[1])
        assertEquals('V'.code.toByte(), accountsEncBytes[2])
        assertEquals('T'.code.toByte(), accountsEncBytes[3])
        assertFalse(String(accountsEncBytes, Charsets.UTF_8).contains("8526830801"))

        val accounts = CryptoVault.loadAccounts(context)
        assertEquals(4, accounts.length())
        val uids = (0 until accounts.length()).map { accounts.getJSONObject(it).getString("uid") }
        assertTrue(uids.containsAll(listOf("8526830801", "8526830859", "8526830916", "8526830971")))

        val devices = CryptoVault.loadDevices(context)
        assertEquals(8, devices.length())

        val clans = CryptoVault.loadClanJoinedSet(context)
        assertTrue(clans.containsAll(listOf("8526304099", "8526830971")))

        val scripts = CryptoVault.getScriptManifestSummary(context)
        assertEquals(10, scripts.size)
        val scriptNames = scripts.map { it.name }.toSet()
        assertTrue(
            scriptNames.containsAll(
                listOf(
                    "main.py",
                    "br_engine.py",
                    "guest_generator.py",
                    "homor_rudp.py",
                    "message_ids.py",
                    "data_pb2.py",
                    "infoClan_pb2.py",
                    "reqClan_pb2.py",
                    "StartMatch_pb2.py",
                    "thunderFF_pb2.py"
                )
            )
        )
    }

    @Test
    fun `cloud encrypted blobs round trip and merge cleanly`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        CryptoVault.ensureRuntimeSandboxInitialized(context)

        val extraAcc = JSONArray().apply {
            put(
                JSONObject().apply {
                    put("uid", "9990001122")
                    put("password", "TEST_PWD_123")
                    put("account_id", "9990001122")
                    put("name", "SRx_9990")
                    put("region", "IND")
                    put("server", "INDIA")
                }
            )
        }
        val remoteAccBlob = CryptoVault.encryptStringToBase64(extraAcc.toString())
        val remoteDevBlob = CryptoVault.encryptStringToBase64("{\"9990001122\":{\"device_id\":\"DEV123\"}}")
        val remoteClanBlob = CryptoVault.encryptStringToBase64("[\"9990001122:3051630715\"]")
        val remoteTeamsBlob = CryptoVault.encryptStringToBase64("{\"team_1\":[\"9990001122\"]}")

        val added = CryptoVault.mergeCloudWorkspace(
            context = context,
            encryptedAccountsBlob = remoteAccBlob,
            encryptedDevicesBlob = remoteDevBlob,
            encryptedClanStateBlob = remoteClanBlob,
            encryptedTeamsBlob = remoteTeamsBlob,
            remoteGlory = 42
        )
        assertEquals(1, added)
        assertEquals(42, CryptoVault.loadGloryCount(context))
        assertTrue(CryptoVault.loadClanJoinedSet(context).contains("9990001122:3051630715"))

        val exported = CryptoVault.exportCloudEncryptedBlobs(context)
        val decAccounts = CryptoVault.decryptBase64ToString(exported["encryptedAccountsBlob"] as String)
        assertNotNull(decAccounts)
        assertTrue(decAccounts!!.contains("9990001122"))

        val parsed = com.example.engine.BotAccountRecord.fromJson(
            JSONObject("""{"uid":"8526830801","password":"PASS","account_id":"8526830801","nickname":"SRxTest","server":"INDIA","level":2,"exp":48}""")
        )
        assertNotNull(parsed)
        assertEquals("IND", parsed!!.region)
        assertEquals("INDIA", parsed.serverName)
        assertEquals("SRxTest", parsed.name)
    }
}
