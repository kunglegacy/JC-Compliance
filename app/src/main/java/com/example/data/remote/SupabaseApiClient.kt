package com.example.data.remote

import com.example.data.model.SupabaseConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class ApiResult(
    val isSuccess: Boolean,
    val code: Int,
    val body: String,
    val errorMessage: String? = null
)

class SupabaseApiClient {

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(45, TimeUnit.SECONDS)
        .build()

    private val mediaClient = client.newBuilder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(180, TimeUnit.SECONDS)
        .callTimeout(240, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    private val apiNoRedirectClient = client.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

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
        val cleanBase = config.normalizedUrl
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

    suspend fun uploadBinary(
        config: SupabaseConfig,
        bucket: String,
        objectPath: String,
        bytes: ByteArray,
        mimeType: String,
        accessToken: String?
    ): ApiResult = withContext(Dispatchers.IO) {
        if (!config.isConfigured) {
            return@withContext ApiResult(false, 400, "", "Supabase connection is not configured.")
        }
        val cleanBase = config.normalizedUrl
        val url = "$cleanBase/storage/v1/object/$bucket/${objectPath.trimStart('/')}"
        val reqBody = bytes.toRequestBody(mimeType.toMediaType())
        val bearer = accessToken?.takeIf { it.isNotBlank() } ?: config.anonKey

        val req = Request.Builder()
            .url(url)
            .header("apikey", config.anonKey)
            .header("Authorization", "Bearer $bearer")
            .header("Content-Type", mimeType)
            .header("x-upsert", "true")
            .post(reqBody)
            .build()

        try {
            mediaClient.newCall(req).execute().use { resp ->
                val respBody = resp.body?.string().orEmpty()
                if (resp.isSuccessful) {
                    ApiResult(true, resp.code, respBody, null)
                } else {
                    ApiResult(false, resp.code, respBody, extractError(respBody, resp.code))
                }
            }
        } catch (e: Exception) {
            ApiResult(false, 0, "", e.message ?: "Evidence upload failed.")
        }
    }

    suspend fun postRawBytesToUrl(
        fullUrl: String,
        bytes: ByteArray,
        headers: Map<String, String>,
        contentType: String = "application/octet-stream"
    ): ApiResult = sendRawBytesToUrl("POST", fullUrl, bytes, headers, contentType)

    suspend fun putRawBytesToUrl(
        fullUrl: String,
        bytes: ByteArray,
        headers: Map<String, String>,
        contentType: String = "application/octet-stream"
    ): ApiResult = sendRawBytesToUrl("PUT", fullUrl, bytes, headers, contentType)

    private suspend fun sendRawBytesToUrl(
        method: String,
        fullUrl: String,
        bytes: ByteArray,
        headers: Map<String, String>,
        contentType: String
    ): ApiResult = withContext(Dispatchers.IO) {
        val mediaType = runCatching { contentType.toMediaType() }
            .getOrElse { "application/octet-stream".toMediaType() }
        val reqBody = bytes.toRequestBody(mediaType)
        try {
            executeWithSafeRedirect(mediaClient, fullUrl, headers) { targetUrl, hdrs ->
                val builder = Request.Builder()
                    .url(targetUrl)
                    .header("Content-Type", contentType)
                    .header("Accept", "application/json")
                hdrs.forEach { (k, v) -> builder.header(k, v) }
                builder.method(method.uppercase(), reqBody)
                builder.build()
            }.use { resp ->
                val respBody = resp.body?.string().orEmpty()
                if (resp.isSuccessful) {
                    ApiResult(true, resp.code, respBody, null)
                } else {
                    ApiResult(false, resp.code, respBody, extractError(respBody, resp.code))
                }
            }
        } catch (e: Exception) {
            ApiResult(false, 0, "", e.message ?: "B2 backend upload failed.")
        }
    }

    suspend fun postJsonToUrl(
        fullUrl: String,
        bodyJson: String,
        headers: Map<String, String>
    ): ApiResult = withContext(Dispatchers.IO) {
        val reqBody = bodyJson.toRequestBody(jsonMediaType)
        try {
            executeWithSafeRedirect(apiNoRedirectClient, fullUrl, headers) { targetUrl, hdrs ->
                val builder = Request.Builder()
                    .url(targetUrl)
                    .header("Content-Type", "application/json")
                    .header("Accept", "application/json")
                hdrs.forEach { (k, v) -> builder.header(k, v) }
                builder.post(reqBody)
                builder.build()
            }.use { resp ->
                val respBody = resp.body?.string().orEmpty()
                if (resp.isSuccessful) {
                    ApiResult(true, resp.code, respBody, null)
                } else {
                    ApiResult(false, resp.code, respBody, extractError(respBody, resp.code))
                }
            }
        } catch (e: Exception) {
            ApiResult(false, 0, "", e.message ?: "B2 backend request failed.")
        }
    }

    suspend fun downloadToFile(
        fullUrl: String,
        targetFile: java.io.File,
        headers: Map<String, String> = emptyMap()
    ): Result<java.io.File> = withContext(Dispatchers.IO) {
        try {
            executeWithSafeRedirect(mediaClient, fullUrl, headers) { targetUrl, hdrs ->
                val builder = Request.Builder().url(targetUrl).get()
                hdrs.forEach { (k, v) -> builder.header(k, v) }
                builder.build()
            }.use { resp ->
                if (!resp.isSuccessful) {
                    val err = resp.body?.string().orEmpty()
                    return@withContext Result.failure(Exception(extractError(err, resp.code)))
                }
                val body = resp.body
                    ?: return@withContext Result.failure(Exception("Empty download response."))
                targetFile.parentFile?.mkdirs()
                body.byteStream().use { input ->
                    targetFile.outputStream().use { output ->
                        input.copyTo(output)
                    }
                }
                Result.success(targetFile)
            }
        } catch (e: Exception) {
            Result.failure(Exception(e.message ?: "Download failed."))
        }
    }

    suspend fun postJsonDownloadToFile(
        fullUrl: String,
        bodyJson: String,
        targetFile: java.io.File,
        headers: Map<String, String> = emptyMap()
    ): Result<java.io.File> = withContext(Dispatchers.IO) {
        val reqBody = bodyJson.toRequestBody(jsonMediaType)
        try {
            executeWithSafeRedirect(mediaClient, fullUrl, headers) { targetUrl, hdrs ->
                val builder = Request.Builder()
                    .url(targetUrl)
                    .header("Content-Type", "application/json")
                hdrs.forEach { (k, v) -> builder.header(k, v) }
                builder.post(reqBody)
                builder.build()
            }.use { resp ->
                if (!resp.isSuccessful) {
                    val err = resp.body?.string().orEmpty()
                    return@withContext Result.failure(Exception(extractError(err, resp.code)))
                }
                val body = resp.body
                    ?: return@withContext Result.failure(Exception("Generated file response was empty."))
                targetFile.parentFile?.mkdirs()
                body.byteStream().use { input ->
                    targetFile.outputStream().use { output ->
                        input.copyTo(output)
                    }
                }
                if (!targetFile.exists() || targetFile.length() == 0L) {
                    return@withContext Result.failure(Exception("Generated PowerPoint file was empty."))
                }
                Result.success(targetFile)
            }
        } catch (e: Exception) {
            Result.failure(Exception(e.message ?: "Presentation generation failed."))
        }
    }

    private fun executeWithSafeRedirect(
        httpClient: OkHttpClient,
        initialUrl: String,
        initialHeaders: Map<String, String>,
        buildRequest: (String, Map<String, String>) -> Request
    ): okhttp3.Response {
        var currentUrl = initialUrl
        var currentHeaders = initialHeaders
        repeat(4) {
            val resp = httpClient.newCall(buildRequest(currentUrl, currentHeaders)).execute()
            val isRedirect = resp.code == 301 || resp.code == 302 || resp.code == 303 || resp.code == 307 || resp.code == 308
            val location = resp.header("Location")?.trim()
            if (!isRedirect || location.isNullOrBlank()) {
                return resp
            }
            val resolvedNext = runCatching {
                java.net.URI(currentUrl).resolve(location).toString()
            }.getOrNull() ?: return resp

            val curUri = runCatching { java.net.URI(currentUrl) }.getOrNull()
            val nextUri = runCatching { java.net.URI(resolvedNext) }.getOrNull()
            val curHost = curUri?.host?.lowercase().orEmpty().removePrefix("www.")
            val nextHost = nextUri?.host?.lowercase().orEmpty().removePrefix("www.")
            val isSameDomain = curHost.isNotBlank() && curHost == nextHost
            val isHttpsUpgrade = curUri?.scheme.equals("http", true) && nextUri?.scheme.equals("https", true)

            if (!isSameDomain || (nextUri?.scheme.equals("http", true) && !curUri?.scheme.equals("http", true))) {
                currentHeaders = currentHeaders.filterKeys { key ->
                    !key.equals("Authorization", ignoreCase = true) &&
                        !key.equals("x-supabase-url", ignoreCase = true) &&
                        !key.equals("x-supabase-anon-key", ignoreCase = true)
                }
            } else if (isHttpsUpgrade || isSameDomain) {
                // Keep auth headers cleanly across same-domain www/HTTPS canonicalization
                currentHeaders = initialHeaders
            }
            resp.close()
            currentUrl = resolvedNext
        }
        return httpClient.newCall(buildRequest(currentUrl, currentHeaders)).execute()
    }

    private fun extractError(rawBody: String, statusCode: Int): String {
        val cleanTrimmed = rawBody.trim()
        if (cleanTrimmed.isBlank()) {
            return when (statusCode) {
                401 -> "Authentication rejected (HTTP 401). Please sign out and sign in again."
                403 -> "Upload forbidden (HTTP 403). Verify account permissions."
                404 -> "Backend API route not found (HTTP 404). Verify API_BASE_URL in Settings."
                413 -> "File too large for server proxy (HTTP 413). Exceeds 4.5 MB serverless limit."
                else -> "Server error (HTTP $statusCode)"
            }
        }
        return try {
            val obj = JSONObject(cleanTrimmed)
            val msg = obj.optString("error_description").takeIf { it.isNotBlank() }
                ?: obj.optString("msg").takeIf { it.isNotBlank() }
                ?: obj.optString("message").takeIf { it.isNotBlank() }
                ?: obj.optString("error").takeIf { it.isNotBlank() }
                ?: obj.optString("hint").takeIf { it.isNotBlank() }
            if (!msg.isNullOrBlank()) {
                if (statusCode == 401 || statusCode == 403 || statusCode == 413) "$msg (HTTP $statusCode)" else msg
            } else {
                "Request error (HTTP $statusCode)"
            }
        } catch (_: Exception) {
            val lower = cleanTrimmed.lowercase()
            when {
                statusCode == 413 || lower.contains("entity too large") || lower.contains("function_payload_too_large") ->
                    "File exceeds server upload limit (HTTP 413)."
                lower.startsWith("<!doctype") || lower.startsWith("<html") ->
                    when (statusCode) {
                        404 -> "Web storage endpoint not found (HTTP 404). Check Web Storage API Base URL."
                        401 -> "Unauthorized response from web backend (HTTP 401)."
                        else -> "Unexpected HTML response from web server (HTTP $statusCode). Check API_BASE_URL."
                    }
                else -> "${cleanTrimmed.take(160)} (HTTP $statusCode)"
            }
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

