package com.example.data.remote

import com.example.data.model.SupabaseConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.TimeUnit

data class ApiResult(
    val isSuccess: Boolean,
    val code: Int,
    val body: String,
    val errorMessage: String? = null
)

data class ResolvedEvidenceMime(
    val category: String, // "image" | "video" | "audio" | "document"
    val mimeType: String,
    val extension: String
)

object EvidenceMimeResolver {
    private val extToMimeAndCategory = mapOf(
        // Images
        "jpg" to ("image/jpeg" to "image"),
        "jpeg" to ("image/jpeg" to "image"),
        "png" to ("image/png" to "image"),
        "webp" to ("image/webp" to "image"),
        "gif" to ("image/gif" to "image"),
        "svg" to ("image/svg+xml" to "image"),
        "heic" to ("image/jpeg" to "image"),
        "heif" to ("image/jpeg" to "image"),
        // Videos
        "mp4" to ("video/mp4" to "video"),
        "m4v" to ("video/x-m4v" to "video"),
        "webm" to ("video/webm" to "video"),
        "mov" to ("video/quicktime" to "video"),
        "3gp" to ("video/mp4" to "video"),
        // Audio
        "m4a" to ("audio/mp4" to "audio"),
        "mp3" to ("audio/mpeg" to "audio"),
        "wav" to ("audio/wav" to "audio"),
        "ogg" to ("audio/ogg" to "audio"),
        "oga" to ("audio/ogg" to "audio"),
        "aac" to ("audio/aac" to "audio"),
        "weba" to ("audio/webm" to "audio"),
        "amr" to ("audio/mp4" to "audio"),
        // Documents
        "pdf" to ("application/pdf" to "document"),
        "doc" to ("application/msword" to "document"),
        "docx" to ("application/vnd.openxmlformats-officedocument.wordprocessingml.document" to "document"),
        "txt" to ("text/plain" to "document")
    )

    private val allowedMimes = setOf(
        "image/jpeg", "image/png", "image/webp", "image/svg+xml", "image/gif",
        "audio/mpeg", "audio/mp3", "audio/wav", "audio/x-wav", "audio/mp4",
        "audio/x-m4a", "audio/webm", "audio/ogg", "audio/aac",
        "video/mp4", "video/webm", "video/quicktime", "video/ogg", "video/x-m4v",
        "application/pdf", "application/msword",
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        "text/plain"
    )

    fun resolve(
        fileName: String?,
        rawMimeType: String?,
        hintCategory: String? = null
    ): ResolvedEvidenceMime {
        val cleanName = fileName?.trim().orEmpty()
        val ext = cleanName.substringAfterLast('.', "")
            .lowercase(Locale.US)
            .takeIf { it.isNotBlank() && it.length <= 8 }
            .orEmpty()

        val baseMime = rawMimeType?.substringBefore(';')?.trim()?.lowercase(Locale.US).orEmpty()
        val hint = hintCategory?.trim()?.lowercase(Locale.US).orEmpty()

        // 1. Check explicit extension mapping first when baseMime is missing or generic
        val fromExt = extToMimeAndCategory[ext]
        if (baseMime.isBlank() || baseMime == "application/octet-stream" || baseMime !in allowedMimes) {
            if (fromExt != null) {
                val (mappedMime, mappedCat) = fromExt
                val resolvedExt = when (ext) {
                    "heic", "heif" -> "jpg"
                    "3gp" -> "mp4"
                    "amr" -> "m4a"
                    else -> ext
                }
                return ResolvedEvidenceMime(mappedCat, mappedMime, resolvedExt)
            }
        }

        // 2. Normalize valid allowed MIME types
        if (baseMime in allowedMimes) {
            val cat = when {
                baseMime.startsWith("image/") -> "image"
                baseMime.startsWith("video/") -> "video"
                baseMime.startsWith("audio/") -> "audio"
                else -> "document"
            }
            val resolvedExt = ext.takeIf { it in extToMimeAndCategory } ?: defaultExtForMime(baseMime)
            return ResolvedEvidenceMime(cat, baseMime, resolvedExt)
        }

        // 3. Broad prefix or hint fallback to bucket-whitelisted canonical MIME
        return when {
            baseMime.startsWith("image/") || hint == "image" ->
                ResolvedEvidenceMime("image", "image/jpeg", "jpg")
            baseMime.startsWith("video/") || hint == "video" ->
                ResolvedEvidenceMime("video", "video/mp4", "mp4")
            baseMime.startsWith("audio/") || hint == "audio" ->
                ResolvedEvidenceMime("audio", "audio/mp4", "m4a")
            else ->
                ResolvedEvidenceMime("document", "application/pdf", "pdf")
        }
    }

    private fun defaultExtForMime(mime: String): String = when (mime) {
        "image/jpeg" -> "jpg"
        "image/png" -> "png"
        "image/webp" -> "webp"
        "image/gif" -> "gif"
        "image/svg+xml" -> "svg"
        "video/mp4" -> "mp4"
        "video/webm" -> "webm"
        "video/quicktime" -> "mov"
        "video/x-m4v" -> "m4v"
        "audio/mpeg", "audio/mp3" -> "mp3"
        "audio/wav", "audio/x-wav" -> "wav"
        "audio/mp4", "audio/x-m4a" -> "m4a"
        "audio/ogg" -> "ogg"
        "audio/aac" -> "aac"
        "audio/webm" -> "weba"
        "application/msword" -> "doc"
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document" -> "docx"
        "text/plain" -> "txt"
        else -> "pdf"
    }
}

class SupabaseApiClient {

    private val client = OkHttpClient.Builder()
        .connectTimeout(25, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(120, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    fun encodeStoragePath(objectPath: String): String {
        return objectPath
            .trim()
            .trimStart('/')
            .split('/')
            .filter { it.isNotBlank() && it != "." && it != ".." }
            .joinToString("/") { segment ->
                URLEncoder.encode(segment, "UTF-8").replace("+", "%20")
            }
    }

    suspend fun computeSha1Hex(file: File): String = withContext(Dispatchers.IO) {
        val digest = MessageDigest.getInstance("SHA-1")
        val buffer = ByteArray(64 * 1024)
        FileInputStream(file).use { fis ->
            while (true) {
                val read = fis.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        digest.digest().joinToString("") { "%02x".format(it) }
    }

    suspend fun requestJson(
        config: SupabaseConfig,
        method: String,
        path: String,
        bodyJson: String? = null,
        accessToken: String? = null,
        extraHeaders: Map<String, String> = emptyMap()
    ): ApiResult = withContext(Dispatchers.IO) {
        if (!config.isConfigured) {
            return@withContext ApiResult(
                isSuccess = false,
                code = 400,
                body = "",
                errorMessage = "Supabase connection is not configured."
            )
        }
        val cleanBase = config.url.trimEnd('/')
        val cleanPath = if (path.startsWith("/")) path else "/$path"
        val url = "$cleanBase$cleanPath"

        val reqBody = when {
            bodyJson != null -> bodyJson.toRequestBody(jsonMediaType)
            method.uppercase() in listOf("POST", "PUT", "PATCH") -> "{}".toRequestBody(jsonMediaType)
            else -> null
        }

        val builder = Request.Builder()
            .url(url)
            .header("apikey", config.anonKey)
            .header("Accept", "application/json")

        val bearer = accessToken?.takeIf { it.isNotBlank() } ?: config.anonKey
        builder.header("Authorization", "Bearer $bearer")

        extraHeaders.forEach { (k, v) -> builder.header(k, v) }
        builder.method(method.uppercase(), reqBody)

        try {
            client.newCall(builder.build()).execute().use { resp ->
                val respBody = resp.body?.string().orEmpty()
                if (resp.isSuccessful) {
                    ApiResult(true, resp.code, respBody, null)
                } else {
                    ApiResult(false, resp.code, respBody, extractError(respBody, resp.code))
                }
            }
        } catch (e: Exception) {
            ApiResult(false, 0, "", e.message ?: "Network request failed.")
        }
    }

    suspend fun requestExternalJson(
        url: String,
        method: String = "POST",
        bodyJson: String? = null,
        headers: Map<String, String> = emptyMap()
    ): ApiResult = withContext(Dispatchers.IO) {
        val reqBody = when {
            bodyJson != null -> bodyJson.toRequestBody(jsonMediaType)
            method.uppercase() in listOf("POST", "PUT", "PATCH") -> "{}".toRequestBody(jsonMediaType)
            else -> null
        }
        val builder = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
        headers.forEach { (k, v) -> builder.header(k, v) }
        builder.method(method.uppercase(), reqBody)

        try {
            client.newCall(builder.build()).execute().use { resp ->
                val respBody = resp.body?.string().orEmpty()
                if (resp.isSuccessful) {
                    ApiResult(true, resp.code, respBody, null)
                } else {
                    ApiResult(false, resp.code, respBody, extractError(respBody, resp.code))
                }
            }
        } catch (e: Exception) {
            ApiResult(false, 0, "", e.message ?: "External request failed.")
        }
    }

    suspend fun uploadSupabaseFile(
        config: SupabaseConfig,
        bucket: String,
        objectPath: String,
        file: File,
        mimeType: String,
        accessToken: String?
    ): ApiResult = withContext(Dispatchers.IO) {
        if (!config.isConfigured) {
            return@withContext ApiResult(false, 400, "", "Supabase connection is not configured.")
        }
        val cleanBase = config.url.trimEnd('/')
        val encodedPath = encodeStoragePath(objectPath)
        val url = "$cleanBase/storage/v1/object/$bucket/$encodedPath"
        val cleanMime = mimeType.substringBefore(';').trim().ifBlank { "image/jpeg" }
        val reqBody = file.asRequestBody(cleanMime.toMediaType())
        val bearer = accessToken?.takeIf { it.isNotBlank() } ?: config.anonKey

        val req = Request.Builder()
            .url(url)
            .header("apikey", config.anonKey)
            .header("Authorization", "Bearer $bearer")
            .header("x-upsert", "true")
            .header("cache-control", "3600")
            .post(reqBody)
            .build()

        try {
            client.newCall(req).execute().use { resp ->
                val respBody = resp.body?.string().orEmpty()
                if (resp.isSuccessful) {
                    ApiResult(true, resp.code, respBody, null)
                } else {
                    ApiResult(false, resp.code, respBody, extractError(respBody, resp.code))
                }
            }
        } catch (e: Exception) {
            ApiResult(false, 0, "", e.message ?: "Supabase storage upload failed.")
        }
    }

    suspend fun uploadRawToUrl(
        uploadUrl: String,
        file: File,
        mimeType: String,
        headers: Map<String, String>
    ): ApiResult = withContext(Dispatchers.IO) {
        val cleanMime = mimeType.substringBefore(';').trim().ifBlank { "application/octet-stream" }
        val reqBody = file.asRequestBody(cleanMime.toMediaType())
        val builder = Request.Builder().url(uploadUrl)
        headers.forEach { (k, v) -> builder.header(k, v) }
        builder.post(reqBody)

        try {
            client.newCall(builder.build()).execute().use { resp ->
                val respBody = resp.body?.string().orEmpty()
                if (resp.isSuccessful) {
                    ApiResult(true, resp.code, respBody, null)
                } else {
                    ApiResult(false, resp.code, respBody, extractError(respBody, resp.code))
                }
            }
        } catch (e: Exception) {
            ApiResult(false, 0, "", e.message ?: "Direct cloud upload failed.")
        }
    }

    private fun extractError(rawBody: String, statusCode: Int): String {
        if (rawBody.isBlank()) return "Server error ($statusCode)"
        return try {
            val obj = JSONObject(rawBody)
            obj.optString("error_description").takeIf { it.isNotBlank() }
                ?: obj.optString("msg").takeIf { it.isNotBlank() }
                ?: obj.optString("message").takeIf { it.isNotBlank() }
                ?: obj.optString("error").takeIf { it.isNotBlank() }
                ?: obj.optString("hint").takeIf { it.isNotBlank() }
                ?: "Request error ($statusCode)"
        } catch (_: Exception) {
            rawBody.take(180)
        }
    }

    fun parseJsonArraySafe(raw: String): JSONArray = try {
        JSONArray(raw)
    } catch (_: Exception) {
        JSONArray()
    }

    fun parseJsonObjectSafe(raw: String): JSONObject = try {
        JSONObject(raw)
    } catch (_: Exception) {
        JSONObject()
    }
}
