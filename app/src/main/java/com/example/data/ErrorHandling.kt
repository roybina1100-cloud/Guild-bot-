package com.example.data

import android.util.Log
import org.json.JSONObject

enum class OperationType(val value: String) {
    CREATE("create"),
    UPDATE("update"),
    DELETE("delete"),
    LIST("list"),
    GET("get"),
    WRITE("write")
}

object ErrorHandling {
    private const val TAG = "FirestoreError"

    fun handleFirestoreError(
        error: Exception,
        operationType: OperationType,
        path: String
    ): Exception {
        val payload = JSONObject().apply {
            put("error", error.message ?: error.toString())
            put("operationType", operationType.value)
            put("path", path)
        }
        Log.e(TAG, "Firestore Error: $payload", error)
        return RuntimeException("Firestore Error: $payload", error)
    }
}
