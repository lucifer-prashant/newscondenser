package com.condense.api

import com.condense.CondenseApp
import com.condense.R
import com.condense.data.CondenseResult
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

object Backend {
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build()

    private val baseUrl: String by lazy {
        CondenseApp.instance.getString(R.string.backend_base_url).trimEnd('/')
    }

    suspend fun condense(url: String, forceRefresh: Boolean = false): CondenseResult = withContext(Dispatchers.IO) {
        val user = FirebaseAuth.getInstance().currentUser
            ?: error("Not signed in")
        val token = user.getIdToken(false).await().token
            ?: error("No ID token")

        val json = JSONObject().put("url", url)
        if (forceRefresh) json.put("refresh", true)
        val body = json.toString().toRequestBody("application/json".toMediaType())
        val req = Request.Builder()
            .url("$baseUrl/api/condense")
            .header("Authorization", "Bearer $token")
            .post(body)
            .build()

        client.newCall(req).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                val err = runCatching { JSONObject(text).optString("error") }.getOrNull()
                error(err?.takeIf { it.isNotBlank() } ?: "HTTP ${resp.code}")
            }
            val j = JSONObject(text)
            val tagsArr = j.optJSONArray("tags")
            val tagsList = if (tagsArr != null) {
                (0 until tagsArr.length()).map { tagsArr.getString(it) }
            } else emptyList()
            CondenseResult(
                urlHash = j.getString("urlHash"),
                url = j.getString("url"),
                title = j.getString("title"),
                favicon = j.optString("favicon"),
                nuke = j.optString("nuke").ifBlank { j.getString("tldr") },
                tldr = j.getString("tldr"),
                brief = j.getString("brief"),
                tags = tagsList.ifEmpty { listOf("other") },
                originalChars = j.optInt("originalChars", 0),
                originalWords = j.optInt("originalWords", 0),
                condenseMs = j.optInt("condenseMs", 0),
                cached = j.optBoolean("cached", false),
            )
        }
    }
}
