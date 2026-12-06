package com.cliplist.app.data

import android.content.Context
import android.net.Uri
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

@Serializable
private data class ShareRequestBody(
    val url: String,
    val notes: String = "",
    val ai_mode: String? = null,
)

@Serializable
private data class RescanRequestBody(
    val ai_mode: String? = null,
)

@Serializable
private data class ItemCreateBody(
    val title: String,
    val details: String = "",
    val item_type: String = "idea",
    val group_name: String = "",
    val url: String = "",
)

class ClipListApi(private val baseClient: OkHttpClient) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    private val fastProbeClient: OkHttpClient = baseClient.newBuilder()
        .connectTimeout(1800, TimeUnit.MILLISECONDS)
        .readTimeout(2500, TimeUnit.MILLISECONDS)
        .build()

    fun health(baseUrl: String, apiKey: String = "", fastProbe: Boolean = false): HealthResponse {
        val client = if (fastProbe) fastProbeClient else baseClient
        val req = buildRequest("$baseUrl/health", apiKey).get().build()
        return executeJson(client, req)
    }

    fun sync(baseUrl: String, apiKey: String = ""): SyncResponse {
        val req = buildRequest("$baseUrl/sync", apiKey).get().build()
        return executeJson(baseClient, req)
    }

    fun shareUrl(baseUrl: String, apiKey: String = "", url: String, notes: String = ""): ShareResponse {
        val body = json.encodeToString(ShareRequestBody(url = url, notes = notes)).toRequestBody(jsonMediaType)
        val req = buildRequest("$baseUrl/sources/share", apiKey).post(body).build()
        return executeJson(baseClient, req)
    }

    fun uploadScreenshots(
        context: Context,
        baseUrl: String,
        apiKey: String = "",
        uris: List<Uri>,
        url: String = "",
        notes: String = "",
    ): ShareResponse {
        val mp = MultipartBody.Builder().setType(MultipartBody.FORM)
        if (url.isNotBlank()) mp.addFormDataPart("url", url)
        if (notes.isNotBlank()) mp.addFormDataPart("notes", notes)
        uris.take(10).forEachIndexed { idx, uri ->
            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return@forEachIndexed
            val mime = context.contentResolver.getType(uri) ?: "image/jpeg"
            val ext = if (mime.contains("png")) "png" else if (mime.contains("webp")) "webp" else "jpg"
            mp.addFormDataPart(
                name = "files",
                filename = "shot_%02d.%s".format(idx, ext),
                body = bytes.toRequestBody(mime.toMediaType()),
            )
        }
        val req = buildRequest("$baseUrl/sources/upload", apiKey).post(mp.build()).build()
        return executeJson(baseClient, req)
    }

    fun getSource(baseUrl: String, apiKey: String = "", remoteId: Long): SourceDetail {
        val req = buildRequest("$baseUrl/sources/$remoteId", apiKey).get().build()
        return executeJson(baseClient, req)
    }

    fun rescanSource(baseUrl: String, apiKey: String = "", remoteId: Long): SourceSummary {
        val body = json.encodeToString(RescanRequestBody()).toRequestBody(jsonMediaType)
        val req = buildRequest("$baseUrl/sources/$remoteId/rescan", apiKey).post(body).build()
        return executeJson(baseClient, req)
    }

    fun addItem(
        baseUrl: String,
        apiKey: String = "",
        remoteSourceId: Long,
        title: String,
        details: String,
        url: String,
    ): IdeaItem {
        val body = json.encodeToString(
            ItemCreateBody(title = title, details = details, url = url),
        ).toRequestBody(jsonMediaType)
        val req = buildRequest("$baseUrl/sources/$remoteSourceId/items", apiKey).post(body).build()
        return executeJson(baseClient, req)
    }

    fun patchItem(
        baseUrl: String,
        apiKey: String = "",
        remoteItemId: Long,
        title: String? = null,
        details: String? = null,
        userNotes: String? = null,
        isChecked: Boolean? = null,
    ): IdeaItem {
        val payload: JsonObject = buildJsonObject {
            if (title != null) put("title", title)
            if (details != null) put("details", details)
            if (userNotes != null) put("user_notes", userNotes)
            if (isChecked != null) put("is_checked", isChecked)
        }
        val req = buildRequest("$baseUrl/items/$remoteItemId", apiKey)
            .patch(payload.toString().toRequestBody(jsonMediaType))
            .build()
        return executeJson(baseClient, req)
    }

    fun deleteItem(baseUrl: String, apiKey: String = "", remoteItemId: Long) {
        val req = buildRequest("$baseUrl/items/$remoteItemId", apiKey).delete().build()
        executeRaw(baseClient, req)
    }

    fun deleteSource(baseUrl: String, apiKey: String = "", remoteId: Long) {
        val req = buildRequest("$baseUrl/sources/$remoteId", apiKey).delete().build()
        executeRaw(baseClient, req)
    }

    private fun buildRequest(url: String, apiKey: String): Request.Builder {
        val b = Request.Builder().url(url)
        val k = apiKey.trim()
        if (k.isNotBlank()) {
            b.header("Authorization", "Bearer $k")
            b.header("X-API-Key", k)
        }
        return b
    }

    private inline fun <reified T> executeJson(client: OkHttpClient, req: Request): T {
        val raw = executeRaw(client, req)
        return json.decodeFromString(raw)
    }

    private fun executeRaw(client: OkHttpClient, req: Request): String {
        client.newCall(req).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                val msg = runCatching {
                    val obj = json.decodeFromString<JsonObject>(text)
                    obj["detail"]?.toString()?.trim('"')
                }.getOrNull()?.takeIf { it.isNotBlank() } ?: "Server error HTTP ${resp.code}"
                throw IOException(msg)
            }
            return text
        }
    }
}
