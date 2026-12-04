package com.example.ai

import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.UnknownException
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import java.io.IOException

data class RuntimeHealthReport(
    val sdkInt: Int,
    val abiInfo: String,
    val vaultVerified: Boolean,
    val region: String,
    val releaseVersion: String,
    val gameVersion: String,
    val loginUrl: String,
    val gopUrl: String,
    val proxyStatus: String,
    val preferredCountry: String,
    val liveProxyCount: Int,
    val dnsDiagnostics: String,
    val recentErrors: List<String>
)

enum class AiFixAction {
    NO_ACTION,
    REFRESH_COUNTRY_PROXIES,
    ROTATE_PROXY_COUNTRY,
    SWITCH_TO_DIRECT_ROUTE,
    CLEAR_DNS_AND_VERSION_CACHE,
    INCREASE_RETRY_BACKOFF,
    SWITCH_LOGIN_MIRROR;

    companion object {
        fun parse(raw: String): AiFixAction =
            entries.firstOrNull { it.name.equals(raw.trim(), ignoreCase = true) } ?: REFRESH_COUNTRY_PROXIES
    }
}

data class AiFixPlan(
    val diagnosis: String,
    val action: AiFixAction,
    val targetCountry: String,
    val overrideLoginUrl: String,
    val backoffMs: Long,
    val summaryForUser: String
)

sealed interface AiFixResult {
    data class Success(val plan: AiFixPlan) : AiFixResult
    data class Error(val message: String) : AiFixResult
}

class AiAutoFixAgent {

    companion object {
        private const val TAG = "AiAutoFixAgent"
        private const val PRIMARY_TIMEOUT_MS = 25_000L
        private const val FALLBACK_TIMEOUT_MS = 35_000L

        private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
        private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
        private val TRANSIENT_SERVER_ERROR_PHRASES = listOf(
            "unavailable",
            "overloaded",
            "high demand",
            "resource exhausted",
            "resource_exhausted",
            "quota",
            "rate limit",
            "too many requests",
            "deadline exceeded",
            "timeout",
            "timed out",
            "reset",
            "eof",
            "closed",
            "unable to resolve host",
            "failed to connect"
        )
    }

    private val planSchema = Schema.obj(
        properties = mapOf(
            "diagnosis" to Schema.string(description = "Root cause of the connectivity, proxy, or runtime error"),
            "recommendedAction" to Schema.enumeration(
                values = AiFixAction.entries.map { it.name },
                description = "Best automated runtime remediation step"
            ),
            "targetCountry" to Schema.string(description = "Recommended ISO country code such as AUTO, SG, IN, BD, ID, US, or ALL"),
            "overrideLoginUrl" to Schema.string(description = "Fallback login URL if current login host fails, or empty string"),
            "backoffMs" to Schema.integer(description = "Recommended retry backoff in milliseconds between 400 and 8000"),
            "summaryForUser" to Schema.string(description = "Concise one-line status message for the console")
        )
    )

    private fun buildConfig(level: ThinkingLevel) = generationConfig {
        responseMimeType = "application/json"
        responseSchema = planSchema
        maxOutputTokens = 4096
        thinkingConfig = thinkingConfig {
            thinkingLevel = level
        }
    }

    private val primaryModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-4-hydrogen",
            generationConfig = buildConfig(ThinkingLevel.LOW)
        )
    }

    private val fallbackModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.5-flash-lite",
            generationConfig = buildConfig(ThinkingLevel.MINIMAL)
        )
    }

    private fun isNonTransientAuthOrBadRequest(e: Throwable): Boolean {
        val chainText = generateSequence(e) { it.cause }
            .joinToString(" | ") { "${it::class.java.simpleName}: ${it.message.orEmpty()}" }
            .lowercase()
        return "app check" in chainText ||
            "appcheck" in chainText ||
            "permission_denied" in chainText ||
            NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(chainText)
    }

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (isNonTransientAuthOrBadRequest(e)) {
            return false
        }
        if (e is RequestTimeoutException || e is QuotaExceededException) {
            return true
        }
        if (e is ServerException || e is UnknownException) {
            val causes = generateSequence<Throwable>(e) { it.cause }.toList()
            if (causes.any { it is IOException }) {
                return true
            }
            val combined = causes.joinToString(" ") { it.message.orEmpty() }.lowercase()
            return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(combined) ||
                TRANSIENT_SERVER_ERROR_PHRASES.any { phrase -> phrase in combined }
        }
        return false
    }

    private fun buildErrorSummary(e: Throwable): String {
        val root = generateSequence(e) { it.cause }.lastOrNull()
        val msg = e.localizedMessage?.takeIf { it.isNotBlank() } ?: e::class.java.simpleName
        return if (root != null && root !== e) {
            val rootMsg = root.localizedMessage?.takeIf { it.isNotBlank() } ?: root::class.java.simpleName
            "$msg (${root::class.java.simpleName}: $rootMsg)"
        } else {
            msg
        }
    }

    private suspend fun <T> runWithFallback(block: suspend (GenerativeModel) -> T): T {
        try {
            return withTimeout(PRIMARY_TIMEOUT_MS) { block(primaryModel) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary AI model timed out after ${PRIMARY_TIMEOUT_MS}ms; failing over", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) {
                throw e
            }
            Log.w(TAG, "Primary AI model hit transient error (${buildErrorSummary(e)}); failing over", e)
        }
        return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallbackModel) }
    }

    suspend fun diagnoseAndRecommend(report: RuntimeHealthReport): AiFixResult {
        val prompt = buildString {
            appendLine("You are the automated reliability diagnostic engine for SR TermHost (Android app).")
            appendLine("Analyze this sanitized runtime & APK health telemetry and choose ONE concrete runtime remediation action.")
            appendLine("Android SDK: API ${report.sdkInt} | ABIs: ${report.abiInfo}")
            appendLine("Encrypted Vault OK: ${report.vaultVerified}")
            appendLine("Region: ${report.region} | Release: ${report.releaseVersion} | Game: ${report.gameVersion}")
            appendLine("Login URL: ${report.loginUrl} | GOP URL: ${report.gopUrl}")
            appendLine("Proxy Status: ${report.proxyStatus} | Preferred Country: ${report.preferredCountry} | Live Proxies: ${report.liveProxyCount}")
            appendLine("DNS Probe: ${report.dnsDiagnostics}")
            appendLine("Recent Errors:")
            if (report.recentErrors.isEmpty()) {
                appendLine("- None reported")
            } else {
                report.recentErrors.takeLast(8).forEach { err ->
                    appendLine("- $err")
                }
            }
            appendLine("Rules:")
            appendLine("- If no errors and vault+DNS+proxies are healthy, return NO_ACTION.")
            appendLine("- If HTTP 403/429, Datadome block, or proxy timeout occurred, choose REFRESH_COUNTRY_PROXIES or ROTATE_PROXY_COUNTRY (suggest SG, ID, IN, BD, US, or ALL).")
            appendLine("- If UnknownHostException / SSL / DNS issue occurred, choose CLEAR_DNS_AND_VERSION_CACHE or SWITCH_TO_DIRECT_ROUTE.")
            appendLine("- If Login server fails repeatedly while GOP succeeds, choose SWITCH_LOGIN_MIRROR (https://loginbp.ggpolarbear.com/ or https://loginbp.ppmainecoonghj.com/).")
            appendLine("- Never include credentials or secrets.")
        }

        return try {
            val jsonText = runWithFallback { model ->
                try {
                    val buffer = StringBuilder()
                    model.generateContentStream(prompt).collect { chunk ->
                        buffer.append(chunk.text.orEmpty())
                    }
                    buffer.toString()
                } catch (streamErr: UnknownException) {
                    if (isNonTransientAuthOrBadRequest(streamErr)) throw streamErr
                    currentCoroutineContext().ensureActive()
                    Log.w(TAG, "Stream failed (${buildErrorSummary(streamErr)}); retrying unary call", streamErr)
                    model.generateContent(prompt).text.orEmpty()
                }
            }
            if (jsonText.isBlank()) {
                return AiFixResult.Error("AI diagnostic returned an empty response.")
            }
            val json = JSONObject(jsonText)
            val plan = AiFixPlan(
                diagnosis = json.optString("diagnosis", "Routine health check completed."),
                action = AiFixAction.parse(json.optString("recommendedAction", "NO_ACTION")),
                targetCountry = json.optString("targetCountry", "AUTO").trim().uppercase().ifBlank { "AUTO" },
                overrideLoginUrl = json.optString("overrideLoginUrl", "").trim(),
                backoffMs = json.optLong("backoffMs", 1200L).coerceIn(400L, 8000L),
                summaryForUser = json.optString("summaryForUser", "Health check completed.")
            )
            AiFixResult.Success(plan)
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "AI auto-fix diagnosis timed out", e)
            AiFixResult.Error("AI health check timed out.")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val summary = buildErrorSummary(e)
            Log.e(TAG, "AI auto-fix diagnosis failed: $summary", e)
            AiFixResult.Error(summary)
        }
    }
}
