package com.ilieinc.harborlauncher.sync

import android.util.Log
import com.android.launcher3.BuildConfig
import com.ilieinc.harborlauncher.sync.core.CloudProbe
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Finds the real reason behind a Firestore "unavailable" error.
 *
 * The Firestore SDK reports project problems (API turned off, no database) as "client is offline". This
 * asks the Firestore REST API directly, without credentials, and turns its answer into a message.
 */
object CloudDiagnostics {
    private const val TAG = "CloudDiagnostics"
    private const val TIMEOUT_MS = 8_000

    /** A message explaining the problem, or null when Firestore itself looks fine (so it is the connection). */
    suspend fun explainUnavailable(): String? = withContext(Dispatchers.IO) {
        val projectId = BuildConfig.FIREBASE_PROJECT_ID
        if (projectId.isBlank()) return@withContext null
        val response = try {
            probe(projectId)
        } catch (e: IOException) {
            Log.i(TAG, "probe failed, treating as a connection problem", e)
            return@withContext null
        } catch (e: Exception) {
            Log.w(TAG, "probe failed", e)
            return@withContext null
        }
        Log.i(TAG, "probe: HTTP ${response.code} ${response.status} ${response.reasons} ${response.message}")
        when (CloudProbe.classify(response.code, response.status, response.reasons, response.message)) {
            CloudProbe.Verdict.API_DISABLED ->
                "Cloud Firestore is not set up in Firebase project \"$projectId\". In the Firebase console, " +
                    "open Firestore Database, create the database, then publish firestore.rules."

            CloudProbe.Verdict.NO_DATABASE ->
                "Firebase project \"$projectId\" has no Firestore database yet. In the Firebase console, open " +
                    "Firestore Database and create the (default) database, then publish firestore.rules."

            CloudProbe.Verdict.NO_PROJECT ->
                "Firebase project \"$projectId\" was not found. This build has the wrong Firebase project id."

            CloudProbe.Verdict.REACHABLE -> null

            CloudProbe.Verdict.OTHER ->
                "The cloud answered with an error: " + (response.message ?: "HTTP ${response.code}")
        }
    }

    private class Response(val code: Int, val status: String?, val reasons: List<String>, val message: String?)

    private fun probe(projectId: String): Response {
        // Any document path works: without credentials, a working database answers with a rules denial.
        val url = URL("https://firestore.googleapis.com/v1/projects/$projectId/databases/(default)/documents/probe/probe")
        val connection = url.openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = TIMEOUT_MS
            connection.readTimeout = TIMEOUT_MS
            connection.requestMethod = "GET"
            val code = connection.responseCode
            val body = (if (code in 200..299) connection.inputStream else connection.errorStream)
                ?.bufferedReader()?.use { it.readText() }
                .orEmpty()
            return parse(code, body)
        } finally {
            connection.disconnect()
        }
    }

    private fun parse(code: Int, body: String): Response {
        val error = runCatching { JSONObject(body).optJSONObject("error") }.getOrNull()
            ?: return Response(code, null, emptyList(), null)
        val reasons = buildList {
            val details = error.optJSONArray("details")
            for (i in 0 until (details?.length() ?: 0)) {
                details?.optJSONObject(i)?.optString("reason")?.takeIf { it.isNotEmpty() }?.let(::add)
            }
        }
        return Response(
            code,
            error.optString("status").takeIf { it.isNotEmpty() },
            reasons,
            error.optString("message").takeIf { it.isNotEmpty() },
        )
    }
}
