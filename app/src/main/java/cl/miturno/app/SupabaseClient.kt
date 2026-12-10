package cl.miturno.app

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets

object SupabaseClient {
    private const val TAG = "SupabaseClient"
    private const val PREFS_NAME = "mi_turno_session"
    private const val KEY_ACCESS_TOKEN = "access_token"
    private const val KEY_REFRESH_TOKEN = "refresh_token"
    private const val KEY_USER_ID = "user_id"

    private val supabaseUrl: String = BuildConfig.SUPABASE_URL
    private val anonKey: String = BuildConfig.SUPABASE_ANON_KEY

    private val authUrl = "$supabaseUrl/auth/v1"
    private val restUrl = "$supabaseUrl/rest/v1"

    var currentUserId: String? = null
    var accessToken: String? = null
    private var refreshToken: String? = null
    private var prefs: SharedPreferences? = null

    fun init(context: Context) {
        prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        accessToken = prefs?.getString(KEY_ACCESS_TOKEN, null)
        refreshToken = prefs?.getString(KEY_REFRESH_TOKEN, null)
        currentUserId = prefs?.getString(KEY_USER_ID, null)
    }

    private fun saveTokens(access: String, refresh: String, userId: String) {
        prefs?.edit()
            ?.putString(KEY_ACCESS_TOKEN, access)
            ?.putString(KEY_REFRESH_TOKEN, refresh)
            ?.putString(KEY_USER_ID, userId)
            ?.apply()
    }

    private fun clearTokens() {
        prefs?.edit()?.clear()?.apply()
    }

    private fun buildAuthHeaders(conn: HttpURLConnection, includeAuth: Boolean = true) {
        conn.setRequestProperty("apikey", anonKey)
        conn.setRequestProperty("Authorization", "Bearer ${if (includeAuth) accessToken else anonKey}")
        conn.setRequestProperty("Content-Type", "application/json")
        conn.setRequestProperty("Prefer", "return=representation")
    }

    private suspend fun doRequest(
        method: String,
        urlString: String,
        jsonBody: String? = null,
        includeAuth: Boolean = true
    ): String = withContext(Dispatchers.IO) {
        val url = URL(urlString)
        val conn = url.openConnection() as HttpURLConnection
        conn.requestMethod = method
        conn.doOutput = jsonBody != null
        conn.connectTimeout = 15000
        conn.readTimeout = 15000

        buildAuthHeaders(conn, includeAuth)

        if (jsonBody != null) {
            conn.doOutput = true
            val output: OutputStream = conn.outputStream
            output.write(jsonBody.toByteArray(StandardCharsets.UTF_8))
            output.flush()
            output.close()
        }

        val responseCode = conn.responseCode
        val inputStream = if (responseCode >= 400) conn.errorStream else conn.inputStream
        val response = inputStream?.bufferedReader()?.use { it.readText() } ?: ""
        inputStream?.close()
        conn.disconnect()

        // Auto-refresh on 401 Unauthorized
        if (responseCode == 401 && includeAuth) {
            Log.d(TAG, "Got 401, attempting token refresh")
            val refreshed = refreshSession()
            if (refreshed) {
                // Retry the request with new token
                return@withContext doRequest(method, urlString, jsonBody, includeAuth)
            }
        }

        if (responseCode >= 400) {
            Log.e(TAG, "HTTP $responseCode: $response")
            throw Exception("HTTP $responseCode: $response")
        }
        response
    }

    // ============ AUTH METHODS ============

    suspend fun signUp(email: String, password: String, fullName: String = ""): Boolean = withContext(Dispatchers.IO) {
        try {
            val body = JSONObject().apply {
                put("email", email)
                put("password", password)
                if (fullName.isNotBlank()) {
                    put("data", JSONObject().put("name", fullName))
                }
            }.toString()

            val response = doRequest("POST", "$authUrl/signup", body, includeAuth = false)
            val json = JSONObject(response)
            accessToken = json.getString("access_token")
            refreshToken = json.getString("refresh_token")
            currentUserId = json.getJSONObject("user").getString("id")
            saveTokens(accessToken!!, refreshToken!!, currentUserId!!)
            true
        } catch (e: Exception) {
            Log.e(TAG, "signUp failed", e)
            false
        }
    }

    suspend fun signIn(email: String, password: String): Boolean = withContext(Dispatchers.IO) {
        try {
            val body = JSONObject().apply {
                put("email", email)
                put("password", password)
            }.toString()

            val response = doRequest("POST", "$authUrl/token?grant_type=password", body, includeAuth = false)
            val json = JSONObject(response)
            accessToken = json.getString("access_token")
            refreshToken = json.getString("refresh_token")
            currentUserId = json.getJSONObject("user").getString("id")
            saveTokens(accessToken!!, refreshToken!!, currentUserId!!)
            true
        } catch (e: Exception) {
            Log.e(TAG, "signIn failed", e)
            false
        }
    }

    suspend fun signInAnonymously(): Boolean = withContext(Dispatchers.IO) {
        try {
            val body = "{}"

            val response = doRequest("POST", "$authUrl/signup", body, includeAuth = false)
            val json = JSONObject(response)
            accessToken = json.getString("access_token")
            refreshToken = json.getString("refresh_token")
            currentUserId = json.getJSONObject("user").getString("id")
            saveTokens(accessToken!!, refreshToken!!, currentUserId!!)
            true
        } catch (e: Exception) {
            Log.e(TAG, "signInAnonymously failed", e)
            false
        }
    }

    fun signOut() {
        accessToken = null
        refreshToken = null
        currentUserId = null
        clearTokens()
    }

    suspend fun refreshSession(): Boolean = withContext(Dispatchers.IO) {
        if (refreshToken.isNullOrBlank()) return@withContext false
        try {
            val body = JSONObject().put("refresh_token", refreshToken).toString()
            val response = doRequest("POST", "$authUrl/token?grant_type=refresh_token", body, includeAuth = false)
            val json = JSONObject(response)
            accessToken = json.getString("access_token")
            refreshToken = json.getString("refresh_token")
            currentUserId = json.getJSONObject("user").getString("id")
            saveTokens(accessToken!!, refreshToken!!, currentUserId!!)
            true
        } catch (e: Exception) {
            Log.e(TAG, "refreshSession failed", e)
            false
        }
    }

    // ============ POSTGREST METHODS ============

    suspend fun get(table: String, query: String): String {
        val queryString = if (query.isNotEmpty()) "?$query" else ""
        return doRequest("GET", "$restUrl/$table$queryString")
    }

    suspend fun post(table: String, jsonBody: String): String {
        return doRequest("POST", "$restUrl/$table", jsonBody)
    }

    suspend fun patch(table: String, query: String, jsonBody: String): String {
        val queryString = if (query.isNotEmpty()) "?$query" else ""
        return doRequest("PATCH", "$restUrl/$table$queryString", jsonBody)
    }
}