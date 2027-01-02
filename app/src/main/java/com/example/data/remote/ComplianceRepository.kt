package com.example.data.remote

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Base64
import android.util.Log
import com.example.data.local.AcademicWeekEngine
import com.example.data.local.ComplianceTaxonomy
import com.example.data.model.AcademicDisciplineGroup
import com.example.data.model.Classroom
import com.example.data.model.ComplianceCheck
import com.example.data.model.ComplianceDivision
import com.example.data.model.ComplianceNotification
import com.example.data.model.ComplianceReport
import com.example.data.model.DirectorateUser
import com.example.data.model.GroupReportMember
import com.example.data.model.ReportResolutionStatus
import com.example.data.model.StaffMember
import com.example.data.model.SubjectItem
import com.example.data.model.SupabaseConfig
import com.example.data.model.SystemSettings
import com.example.data.model.UserRole
import com.example.data.model.UserSession
import com.example.domain.MediaCompressor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

data class SecretQuestionInfo(
    val found: Boolean,
    val hasQuestion: Boolean,
    val secretQuestion: String,
    val status: String = "active"
)

data class UserSyncStatus(
    val hasSecretQuestion: Boolean,
    val secretQuestion: String,
    val avatarUrl: String = ""
)

data class UploadedEvidenceResult(
    val storedUrl: String,
    val storagePath: String,
    val fileName: String,
    val mimeType: String,
    val category: String,
    val provider: String
)

private data class B2RuntimeConfig(
    val keyId: String,
    val applicationKey: String,
    val bucketName: String,
    val bucketId: String,
    val bucketType: String,
    val apiUrl: String,
    val downloadUrl: String
) {
    val isUsable: Boolean
        get() = keyId.isNotBlank() && applicationKey.isNotBlank() && bucketName.isNotBlank()
}

private data class B2AuthSession(
    val authorizationToken: String,
    val apiUrl: String,
    val downloadUrl: String,
    val bucketId: String,
    val bucketName: String,
    val bucketType: String,
    val authorizedAtMillis: Long
)

class ComplianceRepository(
    private val context: Context,
    private val api: SupabaseApiClient = SupabaseApiClient()
) {
    companion object {
        private const val GROUP_TAG_PREFIX = "GRP_JSON:"
        private const val SIGNED_URL_TTL_MS = 25 * 60 * 1000L
        private const val B2_AUTH_TTL_MS = 6 * 60 * 60 * 1000L
    }

    @Volatile
    private var discoveredWebAppUrl: String = ""

    @Volatile
    private var cachedB2Auth: B2AuthSession? = null

    @Volatile
    private var b2RuntimeProbeAttemptedForToken: String = ""

    @Volatile
    private var cachedB2Runtime: B2RuntimeConfig? = null

    private val signedUrlCache = ConcurrentHashMap<String, Pair<String, Long>>()

    private fun enc(value: String): String = URLEncoder.encode(value, "UTF-8")

    private fun effectiveWebAppUrl(config: SupabaseConfig): String {
        return config.webAppUrl.trim().trimEnd('/')
            .ifBlank { discoveredWebAppUrl.trim().trimEnd('/') }
    }

    private fun isOwnerEmail(email: String): Boolean {
        val e = email.trim().lowercase(Locale.US)
        return e == "ifeanyiof360@gmail.com" || e == "ifeanyiof777@gmail.com" || e.startsWith("ifeanyiof")
    }

    private fun isUuid(value: String?): Boolean {
        val s = value?.trim().orEmpty()
        return Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$").matches(s)
    }

    fun sanitizeCheckIdForDb(rawCheckId: String?): String? {
        val id = rawCheckId?.trim().orEmpty()
        if (id.isBlank()) return null
        val upper = id.uppercase(Locale.US)
        if (upper == "CUSTOM" || upper == "NONE-LISTED" || upper.startsWith("USR-") || upper.startsWith("TEMP-") || upper.startsWith("NEW-")) {
            return null
        }
        if (ComplianceTaxonomy.allBuiltInChecks.any { it.id.equals(id, ignoreCase = true) }) {
            return ComplianceTaxonomy.allBuiltInChecks.first { it.id.equals(id, ignoreCase = true) }.id
        }
        if (Regex("^(ACA|OPR|SEC|CDS|DIS|CHK)[0-9_A-Z]+$").matches(upper)) {
            return upper
        }
        return null
    }

    // ---------------------------------------------------------------------
    // AUTHENTICATION & PROFILE SYNC
    // ---------------------------------------------------------------------
    suspend fun signIn(config: SupabaseConfig, email: String, password: String): Result<UserSession> {
        val cleanEmail = email.trim().lowercase(Locale.US)
        val payload = JSONObject().apply {
            put("email", cleanEmail)
            put("password", password)
        }.toString()

        var res = api.requestJson(config, "POST", "/auth/v1/token?grant_type=password", payload)
        if (!res.isSuccess && res.errorMessage.orEmpty().lowercase(Locale.US).contains("email not confirmed")) {
            val rpcPayload = JSONObject().apply { put("target_email", cleanEmail) }.toString()
            api.requestJson(config, "POST", "/rest/v1/rpc/confirm_user_email", rpcPayload)
            res = api.requestJson(config, "POST", "/auth/v1/token?grant_type=password", payload)
        }
        if (!res.isSuccess) {
            return Result.failure(Exception(res.errorMessage ?: "Invalid credentials"))
        }

        val obj = api.parseJsonObjectSafe(res.body)
        val accessToken = obj.optString("access_token")
        val refreshToken = obj.optString("refresh_token")
        val userObj = obj.optJSONObject("user") ?: JSONObject()
        val userId = userObj.optString("id")
        val resolvedEmail = userObj.optString("email", cleanEmail)
        val meta = userObj.optJSONObject("user_metadata") ?: JSONObject()
        val metaName = meta.optString("display_name").ifBlank { meta.optString("full_name") }
        val metaAvatar = meta.optString("avatar_url")

        val roleInfo = fetchUserRoleRecord(config, accessToken, userId, resolvedEmail, metaName, metaAvatar)
        if (roleInfo.status.equals("suspended", ignoreCase = true) ||
            roleInfo.status.equals("inactive", ignoreCase = true)
        ) {
            return Result.failure(Exception("This account has been suspended. Contact the Directorate Administrator."))
        }

        return Result.success(
            UserSession(
                userId = userId,
                email = resolvedEmail,
                accessToken = accessToken,
                refreshToken = refreshToken,
                displayName = roleInfo.displayName.ifBlank { resolvedEmail.substringBefore("@") },
                staffNumber = roleInfo.staffNumber,
                role = roleInfo.role,
                status = roleInfo.status,
                isVerified = roleInfo.isVerified,
                isOwner = roleInfo.isOwner,
                avatarUrl = roleInfo.avatarUrl
            )
        )
    }

    suspend fun verifyPassword(config: SupabaseConfig, email: String, password: String): Boolean {
        val payload = JSONObject().apply {
            put("email", email.trim().lowercase(Locale.US))
            put("password", password)
        }.toString()
        val res = api.requestJson(config, "POST", "/auth/v1/token?grant_type=password", payload)
        return res.isSuccess
    }

    suspend fun refreshSession(config: SupabaseConfig, current: UserSession): Result<UserSession> {
        if (current.refreshToken.isBlank()) return Result.failure(Exception("No refresh token"))
        val payload = JSONObject().apply { put("refresh_token", current.refreshToken) }.toString()
        val res = api.requestJson(config, "POST", "/auth/v1/token?grant_type=refresh_token", payload)
        if (!res.isSuccess) return Result.failure(Exception(res.errorMessage ?: "Session expired"))
        val obj = api.parseJsonObjectSafe(res.body)
        val access = obj.optString("access_token")
        val refresh = obj.optString("refresh_token", current.refreshToken)
        if (access.isBlank()) return Result.failure(Exception("Session expired"))
        return Result.success(current.copy(accessToken = access, refreshToken = refresh))
    }

    // ---------------------------------------------------------------------
    // UNIFIED APPRAISAL SECRET KEY & CROSS-APP SYNC (`admin-manage-user`)
    // ---------------------------------------------------------------------
    private suspend fun invokeUnifiedUserFunction(
        config: SupabaseConfig,
        payload: JSONObject,
        accessToken: String? = null
    ): Result<JSONObject> {
        val res = api.requestJson(
            config = config,
            method = "POST",
            path = "/functions/v1/admin-manage-user",
            bodyJson = payload.toString(),
            accessToken = accessToken
        )
        val obj = api.parseJsonObjectSafe(res.body)
        if (!res.isSuccess || obj.has("error")) {
            val errMsg = obj.optString("error").ifBlank { res.errorMessage ?: "Request failed (${res.code})." }
            return Result.failure(Exception(errMsg))
        }
        return Result.success(obj)
    }

    suspend fun getSecretQuestionByEmail(
        config: SupabaseConfig,
        email: String
    ): Result<SecretQuestionInfo> {
        val payload = JSONObject().apply {
            put("action", "get_secret_question")
            put("email", email.trim().lowercase(Locale.US))
        }
        return invokeUnifiedUserFunction(config, payload).map { obj ->
            SecretQuestionInfo(
                found = obj.optBoolean("found", false),
                hasQuestion = obj.optBoolean("has_question", false),
                secretQuestion = obj.optString("secret_question").takeIf { it != "null" }.orEmpty(),
                status = obj.optString("status", "active")
            )
        }
    }

    suspend fun resetPasswordWithSecret(
        config: SupabaseConfig,
        email: String,
        secretAnswer: String,
        newPassword: String
    ): Result<Unit> {
        val payload = JSONObject().apply {
            put("action", "reset_password_with_secret")
            put("email", email.trim().lowercase(Locale.US))
            put("secret_answer", secretAnswer.trim())
            put("new_password", newPassword)
        }
        return invokeUnifiedUserFunction(config, payload).map { Unit }
    }

    suspend fun getMySecretQuestion(
        config: SupabaseConfig,
        accessToken: String
    ): Result<SecretQuestionInfo> {
        val payload = JSONObject().apply {
            put("action", "get_my_secret_question")
        }
        return invokeUnifiedUserFunction(config, payload, accessToken).map { obj ->
            SecretQuestionInfo(
                found = true,
                hasQuestion = obj.optBoolean("has_question", false),
                secretQuestion = obj.optString("secret_question").takeIf { it != "null" }.orEmpty()
            )
        }
    }

    suspend fun setMySecretQuestion(
        config: SupabaseConfig,
        accessToken: String,
        question: String,
        answer: String,
        currentPassword: String = ""
    ): Result<String> {
        val payload = JSONObject().apply {
            put("action", "set_my_secret_question")
            put("question", question.trim())
            put("answer", answer.trim())
            if (currentPassword.isNotBlank()) {
                put("current_password", currentPassword)
            }
        }
        return invokeUnifiedUserFunction(config, payload, accessToken).map { obj ->
            obj.optString("secret_question", question.trim())
        }
    }

    suspend fun changePasswordWithSecret(
        config: SupabaseConfig,
        accessToken: String,
        secretAnswer: String,
        newPassword: String
    ): Result<Unit> {
        val payload = JSONObject().apply {
            put("action", "change_password_with_secret")
            put("secret_answer", secretAnswer.trim())
            put("new_password", newPassword)
        }
        return invokeUnifiedUserFunction(config, payload, accessToken).map { Unit }
    }

    suspend fun adminResetSecretQuestion(
        config: SupabaseConfig,
        accessToken: String,
        targetUserId: String
    ): Result<Unit> {
        val payload = JSONObject().apply {
            put("action", "reset_secret_question")
            put("user_id", targetUserId.trim())
        }
        return invokeUnifiedUserFunction(config, payload, accessToken).map { Unit }
    }

    suspend fun fetchUserSyncProfiles(
        config: SupabaseConfig,
        accessToken: String,
        includeAll: Boolean
    ): Result<Map<String, UserSyncStatus>> {
        val payload = JSONObject().apply {
            put("action", "get_user_sync_profiles")
            put("include_all", includeAll)
        }
        return invokeUnifiedUserFunction(config, payload, accessToken).map { obj ->
            val map = mutableMapOf<String, UserSyncStatus>()
            val profilesObj = obj.optJSONObject("profiles")
            if (profilesObj != null) {
                val keys = profilesObj.keys()
                while (keys.hasNext()) {
                    val uid = keys.next()
                    val row = profilesObj.optJSONObject(uid) ?: continue
                    map[uid] = UserSyncStatus(
                        hasSecretQuestion = row.optBoolean("has_secret_question", false),
                        secretQuestion = row.optString("secret_question").takeIf { it != "null" }.orEmpty(),
                        avatarUrl = row.optString("avatar_url").takeIf { it != "null" }.orEmpty()
                    )
                }
            }
            map
        }
    }

    private fun normalizeTermName(raw: String): String {
        val lower = raw.trim().lowercase(Locale.US)
        return when {
            lower.contains("second") || lower.startsWith("2nd") -> "Second Term"
            lower.contains("third") || lower.startsWith("3rd") -> "Third Term"
            else -> "First Term"
        }
    }

    suspend fun checkAndLogOtpSendRemote(
        config: SupabaseConfig,
        email: String,
        deviceId: String,
        purpose: String
    ): Result<Unit> {
        val cleanEmail = email.trim().lowercase(Locale.US)
        val payload = JSONObject().apply {
            put("p_email", cleanEmail)
            put("p_device_id", deviceId.trim())
            put("p_purpose", purpose.trim())
        }.toString()
        val res = api.requestJson(config, "POST", "/rest/v1/rpc/ac_check_and_log_otp_send", payload)
        if (!res.isSuccess) return Result.success(Unit) // Fallback to local limiter if unreachable
        return try {
            val obj = JSONObject(res.body)
            val allowed = obj.optBoolean("allowed", true)
            if (!allowed) {
                val hrs = obj.optInt("retry_hours", 24).coerceIn(1, 24)
                val hrLabel = if (hrs == 1) "1 hour" else "$hrs hours"
                val reason = obj.optString("reason", "email")
                val msg = if (reason == "device") {
                    "You have reached the daily code limit (3 per 24 hours) on this browser/device. Please try again in $hrLabel."
                } else {
                    "You have reached the daily code limit (3 per 24 hours) for $cleanEmail. Please try again in $hrLabel."
                }
                Result.failure(Exception(msg))
            } else {
                Result.success(Unit)
            }
        } catch (_: Exception) {
            Result.success(Unit)
        }
    }

    suspend fun sendPasswordResetEmail(config: SupabaseConfig, email: String): Result<Unit> {
        val cleanEmail = email.trim().lowercase(Locale.US)
        val payload = JSONObject().apply { put("email", cleanEmail) }.toString()
        val res = api.requestJson(config, "POST", "/auth/v1/recover", payload)
        return if (res.isSuccess) Result.success(Unit)
        else Result.failure(Exception(res.errorMessage ?: "Failed to send password reset code."))
    }

    suspend fun sendEmailOtpForSecretReset(config: SupabaseConfig, email: String): Result<Unit> {
        val cleanEmail = email.trim().lowercase(Locale.US)
        val payload = JSONObject().apply {
            put("email", cleanEmail)
            put("create_user", false)
        }.toString()
        val res = api.requestJson(config, "POST", "/auth/v1/otp", payload)
        return if (res.isSuccess) Result.success(Unit)
        else Result.failure(Exception(res.errorMessage ?: "Failed to send verification code."))
    }

    suspend fun verifyEmailOtpToken(
        config: SupabaseConfig,
        email: String,
        code: String,
        preferredType: String = "recovery"
    ): Result<String> {
        val cleanEmail = email.trim().lowercase(Locale.US)
        val cleanCode = code.filter { it.isDigit() }
        if (cleanCode.length < 6) {
            return Result.failure(Exception("Enter the 8-digit verification code from your email."))
        }
        val order = if (preferredType == "email") listOf("email", "recovery") else listOf("recovery", "email")
        var lastError = "Invalid or expired verification code."
        for (otpType in order) {
            val payload = JSONObject().apply {
                put("email", cleanEmail)
                put("token", cleanCode)
                put("type", otpType)
            }.toString()
            val res = api.requestJson(config, "POST", "/auth/v1/verify", payload)
            if (res.isSuccess) {
                val obj = try { JSONObject(res.body) } catch (_: Exception) { JSONObject() }
                val token = obj.optString("access_token").trim()
                if (token.isNotBlank()) return Result.success(token)
            } else {
                lastError = res.errorMessage ?: lastError
            }
        }
        return Result.failure(Exception(lastError))
    }

    suspend fun updatePassword(
        config: SupabaseConfig,
        accessToken: String,
        newPassword: String
    ): Result<Unit> {
        val payload = JSONObject().apply { put("password", newPassword) }.toString()
        val res = api.requestJson(config, "PUT", "/auth/v1/user", payload, accessToken)
        return if (res.isSuccess) Result.success(Unit)
        else Result.failure(Exception(res.errorMessage ?: "Unable to update password."))
    }

    suspend fun updateProfileOnServer(
        config: SupabaseConfig,
        session: UserSession,
        newDisplayName: String,
        newAvatarUrl: String? = null
    ) {
        val cleanName = newDisplayName.trim()
        val cleanAvatar = newAvatarUrl?.trim()?.takeIf {
            it.startsWith("http") || it.startsWith("/api/") || it.startsWith("avatars/")
        }

        val rpcPayload = JSONObject().apply {
            if (cleanName.isNotBlank()) put("new_display_name", cleanName)
            if (cleanAvatar != null) put("new_avatar_url", cleanAvatar)
        }.toString()
        api.requestJson(config, "POST", "/rest/v1/rpc/update_my_profile", rpcPayload, session.accessToken)

        val userMeta = JSONObject().apply {
            if (cleanName.isNotBlank()) put("display_name", cleanName)
            if (cleanAvatar != null) put("avatar_url", cleanAvatar)
        }
        api.requestJson(
            config,
            "PUT",
            "/auth/v1/user",
            JSONObject().apply { put("data", userMeta) }.toString(),
            session.accessToken
        )

        val rolePayload = JSONObject().apply {
            if (cleanName.isNotBlank()) put("display_name", cleanName)
            if (cleanAvatar != null) put("avatar_url", cleanAvatar)
        }
        if (rolePayload.length() > 0) {
            api.requestJson(
                config,
                "PATCH",
                "/rest/v1/user_roles?user_id=eq.${enc(session.userId)}",
                rolePayload.toString(),
                session.accessToken
            )
        }
    }

    suspend fun uploadAvatarUri(
        config: SupabaseConfig,
        session: UserSession,
        uri: Uri
    ): Result<String> = withContext(Dispatchers.IO) {
        val compressed = MediaCompressor.compressAvatarUri(context, uri).getOrElse { err ->
            return@withContext Result.failure(err)
        }
        val ts = System.currentTimeMillis()
        val objectPath = "avatars/${session.userId}/avatar_$ts.jpg"
        val uploaded = uploadObjectToCloud(
            config = config,
            token = session.accessToken,
            objectPath = objectPath,
            file = compressed.file,
            fileName = "avatar_$ts.jpg",
            mimeType = "image/jpeg",
            category = "avatar",
            reportId = null
        )
        uploaded.map { it.storedUrl }
    }

    suspend fun signOut(config: SupabaseConfig, accessToken: String) {
        api.requestJson(config, "POST", "/auth/v1/logout", null, accessToken)
    }

    suspend fun fetchCurrentUserProfile(
        config: SupabaseConfig,
        session: UserSession
    ): DirectorateUser {
        return fetchUserRoleRecord(
            config = config,
            accessToken = session.accessToken,
            userId = session.userId,
            email = session.email,
            fallbackName = session.displayName,
            fallbackAvatar = session.avatarUrl
        )
    }

    private suspend fun fetchUserRoleRecord(
        config: SupabaseConfig,
        accessToken: String,
        userId: String,
        email: String,
        fallbackName: String,
        fallbackAvatar: String = ""
    ): DirectorateUser {
        val isOwner = isOwnerEmail(email)
        val res = api.requestJson(
            config,
            "GET",
            "/rest/v1/user_roles?user_id=eq.${enc(userId)}&select=*",
            accessToken = accessToken
        )
        if (res.isSuccess) {
            val arr = api.parseJsonArraySafe(res.body)
            if (arr.length() > 0) {
                val obj = arr.getJSONObject(0)
                val roleStr = obj.optString("role", "standard")
                val effectiveRole = if (isOwner) UserRole.SUPER_ADMIN else UserRole.fromKey(roleStr)
                return DirectorateUser(
                    userId = userId,
                    email = obj.optString("email", email),
                    displayName = obj.optString("display_name").takeIf { it.isNotBlank() && it != "null" } ?: fallbackName,
                    staffNumber = obj.optString("staff_number").takeIf { it != "null" }.orEmpty(),
                    role = effectiveRole,
                    status = obj.optString("status", "active"),
                    isVerified = obj.optBoolean("is_verified", true),
                    isOwner = isOwner || obj.optBoolean("is_owner", false),
                    isFounder = obj.optBoolean("is_founder", false),
                    department = obj.optString("department").takeIf { it.isNotBlank() && it != "null" } ?: "Directorate Quality Assurance",
                    avatarUrl = obj.optString("avatar_url").takeIf { it.isNotBlank() && it != "null" } ?: fallbackAvatar
                )
            }
        }
        return DirectorateUser(
            userId = userId,
            email = email,
            displayName = fallbackName,
            staffNumber = "",
            role = if (isOwner) UserRole.SUPER_ADMIN else UserRole.STANDARD,
            status = "active",
            isVerified = true,
            isOwner = isOwner,
            isFounder = isOwner,
            avatarUrl = fallbackAvatar
        )
    }

    // ---------------------------------------------------------------------
    // SYSTEM SETTINGS (Synced 1-for-1 with public.system_settings key/value table)
    // ---------------------------------------------------------------------
    suspend fun fetchSettings(config: SupabaseConfig, token: String): SystemSettings {
        val sysRes = api.requestJson(config, "GET", "/rest/v1/system_settings?select=key,value", accessToken = token)
        if (sysRes.isSuccess) {
            val arr = api.parseJsonArraySafe(sysRes.body)
            if (arr.length() > 0) {
                val kv = mutableMapOf<String, String>()
                for (i in 0 until arr.length()) {
                    val row = arr.optJSONObject(i) ?: continue
                    val k = row.optString("key")
                    val v = row.optString("value")
                    if (k.isNotBlank() && v != "null") {
                        kv[k] = v
                    }
                }
                val webUrl = kv["web_app_url"].orEmpty().ifBlank { kv["app_base_url"].orEmpty() }.trim()
                if (webUrl.startsWith("http", ignoreCase = true)) {
                    discoveredWebAppUrl = webUrl.trimEnd('/')
                }
                return SystemSettings(
                    academicSession = kv["current_session"]?.ifBlank { null }
                        ?: kv["academic_session"]?.ifBlank { null }
                        ?: "2026/2027",
                    activeTerm = kv["current_term"]?.ifBlank { null }
                        ?: kv["active_term"]?.ifBlank { null }
                        ?: "First Term",
                    termStartDate = kv["term_start_date"]?.ifBlank { null }
                        ?: AcademicWeekEngine.getAnchorStartDateForWeek(1),
                    manualWeekOverride = kv["manual_week_override"]?.ifBlank { null } ?: "none",
                    schoolName = kv["school_name"]?.ifBlank { null } ?: "JCBest Schools International",
                    webAppUrl = webUrl
                )
            }
        }

        // Legacy fallback if an older deployment still uses public.settings
        val res = api.requestJson(config, "GET", "/rest/v1/settings?select=*&limit=1", accessToken = token)
        if (res.isSuccess) {
            val arr = api.parseJsonArraySafe(res.body)
            if (arr.length() > 0) {
                val obj = arr.getJSONObject(0)
                return SystemSettings(
                    academicSession = obj.optString("academic_session").ifBlank { "2026/2027" },
                    activeTerm = obj.optString("active_term").ifBlank { "First Term" },
                    termStartDate = obj.optString("term_start_date").ifBlank { AcademicWeekEngine.getAnchorStartDateForWeek(1) },
                    manualWeekOverride = obj.optString("manual_week_override").ifBlank { "none" }
                )
            }
        }
        return SystemSettings(
            termStartDate = AcademicWeekEngine.getAnchorStartDateForWeek(1)
        )
    }

    suspend fun updateSettings(config: SupabaseConfig, token: String, settings: SystemSettings): Result<SystemSettings> {
        val computedWeek = AcademicWeekEngine.calculateAcademicWeek(settings)
        val weekRaw = if (computedWeek.isEndOfTerm) "end_of_term" else computedWeek.weekNumber.toString()

        val rows = JSONArray().apply {
            put(JSONObject().apply { put("key", "current_session"); put("value", settings.academicSession.trim()) })
            put(JSONObject().apply { put("key", "current_term"); put("value", settings.activeTerm.trim()) })
            put(JSONObject().apply { put("key", "term_start_date"); put("value", settings.termStartDate.trim()) })
            put(JSONObject().apply { put("key", "manual_week_override"); put("value", settings.manualWeekOverride.trim()) })
            put(JSONObject().apply { put("key", "current_week"); put("value", weekRaw) })
            put(JSONObject().apply { put("key", "school_name"); put("value", settings.schoolName.trim().ifBlank { "JCBest Schools International" }) })
            if (settings.webAppUrl.isNotBlank()) {
                put(JSONObject().apply { put("key", "web_app_url"); put("value", settings.webAppUrl.trim().trimEnd('/')) })
                discoveredWebAppUrl = settings.webAppUrl.trim().trimEnd('/')
            }
        }

        val sysRes = api.requestJson(
            config,
            "POST",
            "/rest/v1/system_settings?on_conflict=key",
            rows.toString(),
            token,
            mapOf("Prefer" to "resolution=merge-duplicates,return=representation")
        )
        if (sysRes.isSuccess) {
            return Result.success(settings)
        }

        return Result.failure(Exception(sysRes.errorMessage ?: "Failed to update system settings."))
    }

    suspend fun purgeEvidenceBucket(config: SupabaseConfig, token: String): Result<Int> {
        val listPayload = JSONObject().apply {
            put("prefix", "evidence")
            put("limit", 1000)
        }.toString()
        val listRes = api.requestJson(config, "POST", "/storage/v1/object/list/compliance-evidence", listPayload, token)
        if (!listRes.isSuccess) {
            return Result.failure(Exception(listRes.errorMessage ?: "Unable to inspect evidence bucket."))
        }
        val items = api.parseJsonArraySafe(listRes.body)
        val prefixes = mutableListOf<String>()
        for (i in 0 until items.length()) {
            val item = items.optJSONObject(i) ?: continue
            val name = item.optString("name")
            if (name.isNotBlank()) {
                prefixes.add("evidence/$name")
            }
        }
        if (prefixes.isEmpty()) return Result.success(0)

        var deleted = 0
        for (prefix in prefixes) {
            val subPayload = JSONObject().apply {
                put("prefix", prefix)
                put("limit", 200)
            }.toString()
            val subRes = api.requestJson(config, "POST", "/storage/v1/object/list/compliance-evidence", subPayload, token)
            if (subRes.isSuccess) {
                val subArr = api.parseJsonArraySafe(subRes.body)
                val pathsToDelete = mutableListOf<String>()
                for (j in 0 until subArr.length()) {
                    val subItem = subArr.optJSONObject(j) ?: continue
                    val n = subItem.optString("name")
                    if (n.isNotBlank()) pathsToDelete.add("$prefix/$n")
                }
                if (pathsToDelete.isNotEmpty()) {
                    val delPayload = JSONObject().apply {
                        put("prefixes", JSONArray(pathsToDelete))
                    }.toString()
                    val delRes = api.requestJson(config, "DELETE", "/storage/v1/object/compliance-evidence", delPayload, token)
                    if (delRes.isSuccess) deleted += pathsToDelete.size
                }
            }
        }
        return Result.success(deleted)
    }

    // ---------------------------------------------------------------------
    // STAFF DIRECTORY & ACADEMIC DISCIPLINE GROUPS
    // ---------------------------------------------------------------------
    suspend fun fetchAcademicDisciplineGroups(
        config: SupabaseConfig,
        token: String
    ): List<AcademicDisciplineGroup> {
        val res = api.requestJson(
            config,
            "GET",
            "/rest/v1/academic_discipline_groups?select=*&order=order_index.asc",
            accessToken = token
        )
        if (!res.isSuccess) {
            Log.e("JCBestSync", "fetchAcademicDisciplineGroups failed (${res.code}): ${res.errorMessage}")
            return listOf(
                AcademicDisciplineGroup("life_sciences", "Life Sciences", orderIndex = 1),
                AcademicDisciplineGroup("physical_sciences", "Physical Sciences", orderIndex = 2),
                AcademicDisciplineGroup("social_sciences", "Social Sciences", orderIndex = 3),
                AcademicDisciplineGroup("languages", "Languages", orderIndex = 4)
            )
        }
        val arr = api.parseJsonArraySafe(res.body)
        if (arr.length() == 0) {
            return listOf(
                AcademicDisciplineGroup("life_sciences", "Life Sciences", orderIndex = 1),
                AcademicDisciplineGroup("physical_sciences", "Physical Sciences", orderIndex = 2),
                AcademicDisciplineGroup("social_sciences", "Social Sciences", orderIndex = 3),
                AcademicDisciplineGroup("languages", "Languages", orderIndex = 4)
            )
        }
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val name = o.optString("name").trim()
                if (name.isNotBlank()) {
                    add(
                        AcademicDisciplineGroup(
                            id = o.optString("id"),
                            name = name,
                            description = o.optString("description").takeIf { it != "null" }.orEmpty(),
                            orderIndex = o.optInt("order_index", i)
                        )
                    )
                }
            }
        }
    }

    suspend fun fetchStaffResult(config: SupabaseConfig, token: String): Result<List<StaffMember>> {
        val res = api.requestJson(config, "GET", "/rest/v1/staff?select=*&order=name.asc", accessToken = token)
        if (!res.isSuccess) {
            Log.e("JCBestSync", "fetchStaff failed (${res.code}): ${res.errorMessage}")
            return Result.failure(Exception(res.errorMessage ?: "Failed to load staff (${res.code})"))
        }
        val arr = api.parseJsonArraySafe(res.body)
        val list = buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                add(parseStaff(o))
            }
        }
        Log.d("JCBestSync", "fetchStaff returned ${list.size} rows (${list.count { it.isActive }} active)")
        return Result.success(list)
    }

    suspend fun fetchStaff(config: SupabaseConfig, token: String): List<StaffMember> {
        return fetchStaffResult(config, token).getOrDefault(emptyList())
    }

    private fun parseStaff(o: JSONObject): StaffMember {
        val dept = o.optString("department").takeIf { it.isNotBlank() && it != "null" } ?: run {
            if (o.optString("category").contains("Non", ignoreCase = true)) "Operation" else "Academic"
        }
        val cat = o.optString("category").takeIf { it.isNotBlank() && it != "null" } ?: run {
            if (dept.equals("Operation", ignoreCase = true)) "Non-Academic" else "Academic"
        }
        val code = o.optString("staff_code").takeIf { it.isNotBlank() && it != "null" }
            ?: o.optString("staff_number").takeIf { it != "null" }.orEmpty()
        val activeFlag = when {
            o.optString("status").equals("Archived", ignoreCase = true) -> false
            o.has("active") && !o.isNull("active") -> o.optBoolean("active", true)
            o.has("is_active") && !o.isNull("is_active") -> o.optBoolean("is_active", true)
            else -> true
        }
        return StaffMember(
            id = o.optString("id"),
            staffNumber = o.optString("staff_number").takeIf { it.isNotBlank() && it != "null" } ?: code,
            staffCode = code,
            name = o.optString("name"),
            category = cat,
            staffGroup = o.optString("staff_group").takeIf { it.isNotBlank() && it != "null" } ?: dept,
            role = o.optString("role").takeIf { it.isNotBlank() && it != "null" } ?: "Subject Teacher",
            department = dept,
            assignedLocation = o.optString("assigned_location").takeIf { it != "null" }.orEmpty(),
            allocationLevel = o.optString("allocation_level").takeIf { it.isNotBlank() && it != "null" },
            isActive = activeFlag
        )
    }

    suspend fun upsertStaff(
        config: SupabaseConfig,
        token: String,
        staff: StaffMember,
        isNew: Boolean
    ): Result<StaffMember> {
        val payloadObj = JSONObject().apply {
            put("name", staff.name.trim())
            put("staff_code", staff.staffCode.trim())
            put("department", "Academic")
            put("staff_group", staff.staffGroup.ifBlank { "Languages" })
            put("role", staff.staffGroup.ifBlank { "Subject Teacher" })
            put("active", staff.isActive)
            put("status", if (staff.isActive) "Active" else "Archived")
        }

        val res = if (isNew) {
            api.requestJson(
                config,
                "POST",
                "/rest/v1/staff",
                payloadObj.toString(),
                token,
                mapOf("Prefer" to "return=representation")
            )
        } else {
            api.requestJson(
                config,
                "PATCH",
                "/rest/v1/staff?id=eq.${enc(staff.id)}",
                payloadObj.toString(),
                token,
                mapOf("Prefer" to "return=representation")
            )
        }

        if (!res.isSuccess) {
            return Result.failure(Exception(res.errorMessage ?: "Failed to save staff member."))
        }
        val arr = api.parseJsonArraySafe(res.body)
        return if (arr.length() > 0) Result.success(parseStaff(arr.getJSONObject(0)))
        else Result.success(staff)
    }

    suspend fun setStaffActiveStatus(
        config: SupabaseConfig,
        token: String,
        staffId: String,
        isActive: Boolean
    ): Result<Unit> {
        val payload = JSONObject().apply {
            put("active", isActive)
            put("status", if (isActive) "Active" else "Archived")
        }.toString()
        val res = api.requestJson(config, "PATCH", "/rest/v1/staff?id=eq.${enc(staffId)}", payload, token)
        return if (res.isSuccess) Result.success(Unit)
        else Result.failure(Exception(res.errorMessage ?: "Unable to update staff status."))
    }

    // ---------------------------------------------------------------------
    // CLASSES, SUBJECTS & CHECKS
    // ---------------------------------------------------------------------
    suspend fun fetchClasses(config: SupabaseConfig, token: String): List<Classroom> {
        val res = api.requestJson(config, "GET", "/rest/v1/classes?select=*&order=name.asc", accessToken = token)
        if (!res.isSuccess) return ComplianceTaxonomy.defaultClasses
        val arr = api.parseJsonArraySafe(res.body)
        if (arr.length() == 0) return ComplianceTaxonomy.defaultClasses
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                add(
                    Classroom(
                        id = o.optString("id"),
                        name = o.optString("name"),
                        section = o.optString("section").ifBlank { o.optString("school_section") }
                    )
                )
            }
        }
    }

    suspend fun fetchSubjects(config: SupabaseConfig, token: String): List<SubjectItem> {
        val res = api.requestJson(config, "GET", "/rest/v1/subjects?select=*&order=name.asc", accessToken = token)
        if (!res.isSuccess) return ComplianceTaxonomy.defaultSubjects
        val arr = api.parseJsonArraySafe(res.body)
        if (arr.length() == 0) return ComplianceTaxonomy.defaultSubjects
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                add(
                    SubjectItem(
                        id = o.optString("id"),
                        name = o.optString("name"),
                        department = o.optString("department", "Academic")
                    )
                )
            }
        }
    }

    suspend fun fetchComplianceChecks(config: SupabaseConfig, token: String): List<ComplianceCheck> {
        val res = api.requestJson(config, "GET", "/rest/v1/compliance_checks?select=*", accessToken = token)
        if (!res.isSuccess) return emptyList()
        val arr = api.parseJsonArraySafe(res.body)
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val idRaw = o.optString("id").trim()
                val idUpper = idRaw.uppercase()
                val areaId = o.optString("area_id").trim().lowercase()
                val div = when {
                    areaId == "discipline" || idUpper.startsWith("DIS") -> ComplianceDivision.DISCIPLINE
                    areaId == "academic" || idUpper.startsWith("ACA") -> ComplianceDivision.ACADEMIC
                    areaId == "cds" || idUpper.startsWith("CDS") -> ComplianceDivision.CDS
                    else -> ComplianceDivision.fromAny(o.optString("division")) ?: ComplianceDivision.ACADEMIC
                }
                val name = o.optString("name")
                if (name.isNotBlank()) {
                    add(
                        ComplianceCheck(
                            id = idRaw.ifBlank { "CHK-${UUID.randomUUID().toString().take(6)}" },
                            name = name,
                            category = o.optString("category").takeIf { it.isNotBlank() && it != "null" }
                                ?: o.optString("area_name").takeIf { it.isNotBlank() && it != "null" }
                                ?: areaId.ifBlank { div.label },
                            division = div,
                            subSection = o.optString("sub_section").takeIf { it != "null" }.orEmpty(),
                            defaultEffect = o.optString("default_effect").takeIf { it != "null" }.orEmpty(),
                            isCustom = true
                        )
                    )
                }
            }
        }
    }

    suspend fun createServerComplianceCheck(
        config: SupabaseConfig,
        token: String,
        division: ComplianceDivision,
        name: String,
        category: String
    ): Result<ComplianceCheck> {
        val payload = JSONObject().apply {
            put("name", name.trim())
            put("area_name", category.ifBlank { division.label })
            put("division", division.dbValue)
            put("active", true)
        }.toString()
        val res = api.requestJson(
            config,
            "POST",
            "/rest/v1/compliance_checks",
            payload,
            token,
            mapOf("Prefer" to "return=representation")
        )
        if (!res.isSuccess) {
            return Result.failure(Exception(res.errorMessage ?: "Unable to persist custom check to cloud."))
        }
        val arr = api.parseJsonArraySafe(res.body)
        val row = arr.optJSONObject(0) ?: return Result.failure(Exception("Empty check response"))
        return Result.success(
            ComplianceCheck(
                id = row.optString("id"),
                name = row.optString("name", name.trim()),
                category = category.ifBlank { division.label },
                division = division,
                subSection = category.ifBlank { division.label },
                isCustom = true
            )
        )
    }

    // ---------------------------------------------------------------------
    // DIRECTORATE USERS (ADMIN / SUPER_ADMIN)
    // ---------------------------------------------------------------------
    suspend fun fetchDirectorateUsers(config: SupabaseConfig, token: String): List<DirectorateUser> {
        val rpcRes = api.requestJson(config, "POST", "/rest/v1/rpc/get_directorate_users", "{}", token)
        val rawBody = if (rpcRes.isSuccess) rpcRes.body else {
            val tableRes = api.requestJson(config, "GET", "/rest/v1/user_roles?select=*&order=created_at.desc", accessToken = token)
            if (tableRes.isSuccess) tableRes.body else return emptyList()
        }
        val arr = api.parseJsonArraySafe(rawBody)
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val email = o.optString("email").takeIf { it != "null" }.orEmpty()
                val isOwner = isOwnerEmail(email) || o.optBoolean("is_owner", false)
                add(
                    DirectorateUser(
                        userId = o.optString("user_id").ifBlank { o.optString("id") },
                        email = email,
                        displayName = o.optString("display_name").takeIf { it.isNotBlank() && it != "null" } ?: email.substringBefore("@"),
                        staffNumber = o.optString("staff_number").takeIf { it != "null" }.orEmpty(),
                        role = if (isOwner) UserRole.SUPER_ADMIN else UserRole.fromKey(o.optString("role")),
                        status = o.optString("status", "Active"),
                        isVerified = o.optBoolean("is_verified", true),
                        isOwner = isOwner,
                        isFounder = o.optBoolean("is_founder", false),
                        department = o.optString("department").takeIf { it.isNotBlank() && it != "null" } ?: "Directorate Quality Assurance",
                        avatarUrl = o.optString("avatar_url").takeIf { it != "null" }.orEmpty(),
                        createdAt = o.optString("created_at")
                    )
                )
            }
        }
    }

    suspend fun updateDirectorateUserRole(
        config: SupabaseConfig,
        token: String,
        targetUserId: String,
        newRole: UserRole
    ): Result<Unit> {
        val rpcPayload = JSONObject().apply {
            put("target_user_id", targetUserId)
            put("new_role", newRole.key)
        }.toString()
        val rpcRes = api.requestJson(config, "POST", "/rest/v1/rpc/admin_set_user_role", rpcPayload, token)
        if (rpcRes.isSuccess) return Result.success(Unit)

        val payload = JSONObject().apply { put("role", newRole.key) }.toString()
        val res = api.requestJson(config, "PATCH", "/rest/v1/user_roles?user_id=eq.${enc(targetUserId)}", payload, token)
        return if (res.isSuccess) Result.success(Unit)
        else Result.failure(Exception(res.errorMessage ?: "Failed to update role."))
    }

    suspend fun updateDirectorateUserStatus(
        config: SupabaseConfig,
        token: String,
        targetUserId: String,
        newStatus: String
    ): Result<Unit> {
        val cleanStatus = if (newStatus.equals("active", ignoreCase = true)) "Active" else "Suspended"
        val edgeStatus = if (cleanStatus == "Active") "active" else "suspended"

        // Primary: unified `admin-manage-user` Edge Function (syncs Appraisal,
        // Directorate Registry, and Auth ban — handles orphan rows cleanly)
        val edgePayload = JSONObject().apply {
            put("action", "set_status")
            put("user_id", targetUserId.trim())
            put("status", edgeStatus)
        }
        val edgeRes = invokeUnifiedUserFunction(config, edgePayload, token)
        if (edgeRes.isSuccess) return Result.success(Unit)
        val edgeErr = edgeRes.exceptionOrNull()?.message.orEmpty()
        if (edgeErr.contains("owner", ignoreCase = true) ||
            edgeErr.contains("forbidden", ignoreCase = true) ||
            edgeErr.contains("own account", ignoreCase = true)
        ) {
            return Result.failure(Exception(edgeErr))
        }

        val payload = JSONObject().apply {
            put("status", cleanStatus)
            put("is_verified", cleanStatus == "Active")
        }.toString()
        val res = api.requestJson(config, "PATCH", "/rest/v1/user_roles?user_id=eq.${enc(targetUserId)}", payload, token)
        return if (res.isSuccess) Result.success(Unit)
        else Result.failure(Exception(res.errorMessage ?: "Failed to update account status."))
    }

    suspend fun deleteDirectorateUser(
        config: SupabaseConfig,
        token: String,
        targetUserId: String
    ): Result<Unit> {
        // Primary: unified `admin-manage-user` Edge Function (removes from Appraisal,
        // Directorate Registry, and Auth; cleanly deletes orphan SQL rows too)
        val edgePayload = JSONObject().apply {
            put("action", "delete")
            put("user_id", targetUserId.trim())
        }
        val edgeRes = invokeUnifiedUserFunction(config, edgePayload, token)
        if (edgeRes.isSuccess) return Result.success(Unit)
        val edgeErr = edgeRes.exceptionOrNull()?.message.orEmpty()
        if (edgeErr.contains("owner", ignoreCase = true) ||
            edgeErr.contains("forbidden", ignoreCase = true) ||
            edgeErr.contains("own account", ignoreCase = true)
        ) {
            return Result.failure(Exception(edgeErr))
        }

        val rpcPayload = JSONObject().apply { put("target_user_id", targetUserId) }.toString()
        val rpcRes = api.requestJson(config, "POST", "/rest/v1/rpc/admin_delete_user", rpcPayload, token)
        if (rpcRes.isSuccess) {
            val bodyObj = api.parseJsonObjectSafe(rpcRes.body)
            if (bodyObj.has("success") && !bodyObj.optBoolean("success", true)) {
                return Result.failure(Exception(bodyObj.optString("error", "Delete user rejected.")))
            }
            return Result.success(Unit)
        }
        return Result.failure(Exception(edgeErr.ifBlank { rpcRes.errorMessage ?: "Unable to remove account from Directorate Registry." }))
    }

    suspend fun updateDirectorateUserEmail(
        config: SupabaseConfig,
        token: String,
        targetUserId: String,
        newEmail: String
    ): Result<Unit> {
        val clean = newEmail.trim().lowercase(Locale.US)
        val rpcPayload = JSONObject().apply {
            put("target_user_id", targetUserId)
            put("new_email", clean)
        }.toString()
        val rpcRes = api.requestJson(config, "POST", "/rest/v1/rpc/admin_update_user_email", rpcPayload, token)
        if (rpcRes.isSuccess) return Result.success(Unit)

        val rolePayload = JSONObject().apply { put("email", clean) }.toString()
        val res = api.requestJson(config, "PATCH", "/rest/v1/user_roles?user_id=eq.${enc(targetUserId)}", rolePayload, token)
        return if (res.isSuccess) Result.success(Unit)
        else Result.failure(Exception(res.errorMessage ?: "Unable to update email."))
    }

    suspend fun forceResetDirectoratePassword(
        config: SupabaseConfig,
        token: String,
        targetUserId: String,
        email: String,
        newPassword: String = "12345678"
    ): Result<String> {
        // Primary: shared Appraisal `admin-manage-user` Edge Function (unified admin auth)
        val cleanEmail = email.trim().lowercase(Locale.US)
        val edgePayload = JSONObject().apply {
            put("action", "reset_password")
            if (targetUserId.isNotBlank()) put("user_id", targetUserId.trim())
            if (cleanEmail.contains("@")) put("email", cleanEmail)
            put("new_password", newPassword)
        }
        val edgeRes = invokeUnifiedUserFunction(config, edgePayload, token)
        if (edgeRes.isSuccess) {
            return Result.success("Password reset to temporary credential ($newPassword) for $email.")
        }
        val edgeErr = edgeRes.exceptionOrNull()?.message.orEmpty()
        if (edgeErr.contains("forbidden", ignoreCase = true) || edgeErr.contains("protected", ignoreCase = true)) {
            return Result.failure(Exception(edgeErr))
        }
        return Result.failure(Exception(edgeErr.ifBlank { "Password reset failed via admin-manage-user." }))
    }

    suspend fun provisionDirectorateUser(
        config: SupabaseConfig,
        token: String,
        email: String,
        password: String,
        displayName: String,
        staffNumber: String,
        role: UserRole
    ): Result<Unit> {
        val cleanEmail = email.trim().lowercase(Locale.US)
        // PRIMARY: Use the shared `admin-manage-user` Edge Function so creating a user in
        // Compliance Android automatically creates & syncs them into Appraisal too.
        val edgePayload = JSONObject().apply {
            put("action", "create")
            put("email", cleanEmail)
            put("password", password)
            put("full_name", displayName.trim())
            put("display_name", displayName.trim())
            put("role", role.key)
        }
        val edgeRes = invokeUnifiedUserFunction(config, edgePayload, token)
        if (edgeRes.isSuccess) {
            return Result.success(Unit)
        }
        return Result.failure(
            Exception(edgeRes.exceptionOrNull()?.message ?: "Unable to provision unified user account.")
        )
    }

    // ---------------------------------------------------------------------
    // NOTIFICATIONS (public.notifications table parity with Compliance Web)
    // ---------------------------------------------------------------------
    suspend fun fetchNotifications(
        config: SupabaseConfig,
        session: UserSession
    ): List<ComplianceNotification> {
        val primaryFilter = if (session.role.isAdminOrAbove) {
            "/rest/v1/notifications?or=(recipient_user_id.eq.${enc(session.userId)},recipient_role.eq.admin,recipient_role.eq.super_admin)&select=*&order=created_at.desc&limit=60"
        } else {
            "/rest/v1/notifications?recipient_user_id=eq.${enc(session.userId)}&select=*&order=created_at.desc&limit=60"
        }
        var res = api.requestJson(config, "GET", primaryFilter, accessToken = session.accessToken)
        if (!res.isSuccess) {
            val legacyFilter = if (session.role.isAdminOrAbove) {
                "/rest/v1/notifications?or=(user_id.eq.${enc(session.userId)},target_role.eq.admin,target_role.eq.super_admin)&select=*&order=created_at.desc&limit=60"
            } else {
                "/rest/v1/notifications?user_id=eq.${enc(session.userId)}&select=*&order=created_at.desc&limit=60"
            }
            res = api.requestJson(config, "GET", legacyFilter, accessToken = session.accessToken)
        }
        if (!res.isSuccess) return emptyList()
        val arr = api.parseJsonArraySafe(res.body)
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                add(
                    ComplianceNotification(
                        id = o.optString("id"),
                        userId = o.optString("recipient_user_id").takeIf { it.isNotBlank() && it != "null" }
                            ?: o.optString("user_id").takeIf { it.isNotBlank() && it != "null" },
                        targetRole = o.optString("recipient_role").takeIf { it.isNotBlank() && it != "null" }
                            ?: o.optString("target_role").takeIf { it.isNotBlank() && it != "null" },
                        reportId = o.optString("report_id").takeIf { it.isNotBlank() && it != "null" },
                        type = o.optString("type", "NEW_SUBMISSION"),
                        title = o.optString("title", "Compliance Alert"),
                        message = o.optString("body").takeIf { it.isNotBlank() && it != "null" }
                            ?: o.optString("message"),
                        isRead = o.optBoolean("is_read", false),
                        createdAt = o.optString("created_at")
                    )
                )
            }
        }
    }

    suspend fun markNotificationRead(
        config: SupabaseConfig,
        token: String,
        notificationId: String
    ) {
        val payload = JSONObject().apply { put("is_read", true) }.toString()
        api.requestJson(config, "PATCH", "/rest/v1/notifications?id=eq.${enc(notificationId)}", payload, token)
    }

    suspend fun markAllNotificationsRead(
        config: SupabaseConfig,
        session: UserSession
    ) {
        val payload = JSONObject().apply { put("is_read", true) }.toString()
        val filter = if (session.role.isAdminOrAbove) {
            "/rest/v1/notifications?or=(recipient_user_id.eq.${enc(session.userId)},recipient_role.eq.admin,recipient_role.eq.super_admin)&is_read=eq.false"
        } else {
            "/rest/v1/notifications?recipient_user_id=eq.${enc(session.userId)}&is_read=eq.false"
        }
        val res = api.requestJson(config, "PATCH", filter, payload, session.accessToken)
        if (!res.isSuccess) {
            val legacyFilter = if (session.role.isAdminOrAbove) {
                "/rest/v1/notifications?or=(user_id.eq.${enc(session.userId)},target_role.eq.admin,target_role.eq.super_admin)&is_read=eq.false"
            } else {
                "/rest/v1/notifications?user_id=eq.${enc(session.userId)}&is_read=eq.false"
            }
            api.requestJson(config, "PATCH", legacyFilter, payload, session.accessToken)
        }
    }

    suspend fun emitReportNotification(
        config: SupabaseConfig,
        token: String,
        targetUserId: String?,
        targetRole: String?,
        reportId: String,
        type: String,
        title: String,
        message: String
    ) {
        if (!isUuid(reportId)) return
        val eventKey = "${type.lowercase()}_${reportId}_${System.currentTimeMillis()}"
        val payload = JSONObject().apply {
            put("event_key", eventKey)
            put("recipient_user_id", if (isUuid(targetUserId)) targetUserId else JSONObject.NULL)
            put("recipient_role", targetRole ?: JSONObject.NULL)
            put("report_id", reportId)
            put("type", type)
            put("title", title)
            put("body", message)
            put("is_read", false)
        }.toString()
        val res = api.requestJson(
            config,
            "POST",
            "/rest/v1/notifications",
            payload,
            token,
            mapOf("Prefer" to "resolution=ignore-duplicates")
        )
        if (!res.isSuccess) {
            val legacyPayload = JSONObject().apply {
                put("user_id", if (isUuid(targetUserId)) targetUserId else JSONObject.NULL)
                put("target_role", targetRole ?: JSONObject.NULL)
                put("report_id", reportId)
                put("type", type)
                put("title", title)
                put("message", message)
                put("is_read", false)
            }.toString()
            api.requestJson(config, "POST", "/rest/v1/notifications", legacyPayload, token)
        }
    }

    // ---------------------------------------------------------------------
    // COMPLIANCE REPORTS
    // ---------------------------------------------------------------------
    suspend fun fetchReports(config: SupabaseConfig, session: UserSession): Result<List<ComplianceReport>> {
        val query = if (session.role.isAdminOrAbove) {
            "/rest/v1/compliance_reports?select=*&order=created_at.desc"
        } else {
            "/rest/v1/compliance_reports?or=(reported_by.eq.${enc(session.userId)},reporter_id.eq.${enc(session.userId)})&select=*&order=created_at.desc"
        }
        val res = api.requestJson(config, "GET", query, accessToken = session.accessToken)
        if (!res.isSuccess) {
            Log.e("JCBestSync", "fetchReports failed (${res.code}): ${res.errorMessage}")
            return Result.failure(Exception(res.errorMessage ?: "Failed to load compliance reports (${res.code})."))
        }
        val arr = api.parseJsonArraySafe(res.body)
        val list = buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                add(parseReport(o))
            }
        }
        Log.d("JCBestSync", "fetchReports returned ${list.size} rows for role=${session.role}")
        return Result.success(list)
    }

    private fun parseGroupMembers(o: JSONObject): List<GroupReportMember> {
        val result = mutableListOf<GroupReportMember>()
        val gmArr = o.optJSONArray("group_members")
        if (gmArr != null && gmArr.length() > 0) {
            for (i in 0 until gmArr.length()) {
                val item = gmArr.optJSONObject(i) ?: continue
                result.add(
                    GroupReportMember(
                        staffId = item.optString("staff_id"),
                        staffCode = item.optString("staff_code"),
                        staffName = item.optString("staff_name").ifBlank { "Staff Member" },
                        staffGroup = item.optString("staff_group", "Academic"),
                        role = item.optString("role", "Subject Teacher"),
                        classId = item.optString("class_id").takeIf { it.isNotBlank() && it != "null" },
                        className = item.optString("class_name", "None"),
                        subjectId = item.optString("subject_id").takeIf { it.isNotBlank() && it != "null" },
                        subjectName = item.optString("subject_name", "General")
                    )
                )
            }
        }
        if (result.isEmpty()) {
            val tagsArr = o.optJSONArray("exception_tags")
            if (tagsArr != null) {
                for (i in 0 until tagsArr.length()) {
                    val tag = tagsArr.optString(i)
                    if (tag.startsWith(GROUP_TAG_PREFIX)) {
                        val jsonPart = tag.removePrefix(GROUP_TAG_PREFIX)
                        val parsed = api.parseJsonArraySafe(jsonPart)
                        for (j in 0 until parsed.length()) {
                            val item = parsed.optJSONObject(j) ?: continue
                            result.add(
                                GroupReportMember(
                                    staffId = item.optString("staff_id"),
                                    staffCode = item.optString("staff_code"),
                                    staffName = item.optString("staff_name").ifBlank { "Staff Member" },
                                    staffGroup = item.optString("staff_group", "Academic"),
                                    role = item.optString("role", "Subject Teacher"),
                                    classId = item.optString("class_id").takeIf { it.isNotBlank() && it != "null" },
                                    className = item.optString("class_name", "None"),
                                    subjectId = item.optString("subject_id").takeIf { it.isNotBlank() && it != "null" },
                                    subjectName = item.optString("subject_name", "General")
                                )
                            )
                        }
                    }
                }
            }
        }
        return result
    }

    private fun parseStringArray(arr: JSONArray?): List<String> {
        if (arr == null) return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val s = arr.optString(i).trim()
                if (s.isNotBlank() && s != "null") add(s)
            }
        }
    }

    private fun parseReport(o: JSONObject): ComplianceReport {
        val incDate = o.optString("incident_date").takeIf { it.isNotBlank() && it != "null" }
            ?: o.optString("date").takeIf { it.isNotBlank() && it != "null" }
            ?: o.optString("created_at").take(10)

        val isSeen = o.optString("review_status").equals("SEEN", ignoreCase = true) ||
            o.optBoolean("is_seen", false) ||
            o.optBoolean("seen", false) ||
            (o.optString("seen_at").isNotBlank() && o.optString("seen_at") != "null")

        val divStr = o.optString("division").takeIf { it.isNotBlank() && it != "null" }
            ?: o.optString("department").takeIf { it.isNotBlank() && it != "null" }
            ?: "Academic"

        val groupMembers = parseGroupMembers(o)
        val isGroup = o.optBoolean("is_group_report", false) || groupMembers.isNotEmpty()

        val evUrls = parseStringArray(o.optJSONArray("evidence_urls"))
        val evTypes = parseStringArray(o.optJSONArray("evidence_types"))
        val primaryEvidenceUrl = o.optString("evidence_url").takeIf { it.isNotBlank() && it != "null" }
            ?: evUrls.firstOrNull()
        val primaryEvidenceType = o.optString("evidence_type").takeIf { it.isNotBlank() && it != "null" && it != "none" }
            ?: evTypes.firstOrNull()
            ?: if (!primaryEvidenceUrl.isNullOrBlank()) EvidenceMimeResolver.resolve(primaryEvidenceUrl, null).category else "none"

        return ComplianceReport(
            id = o.optString("id"),
            reportNumber = o.optString("report_number").takeIf { it.isNotBlank() && it != "null" } ?: o.optString("id").take(8).uppercase(Locale.US),
            reportedBy = o.optString("reported_by").takeIf { it.isNotBlank() && it != "null" } ?: o.optString("reporter_id"),
            reporterName = o.optString("reporter_name").takeIf { it.isNotBlank() && it != "null" } ?: o.optString("reporting_officer"),
            reporterRole = o.optString("reporter_role", "standard"),
            incidentDate = incDate,
            weekNumber = o.optInt("week_number", 1),
            term = normalizeTermName(o.optString("term").takeIf { it.isNotBlank() && it != "null" } ?: "First Term"),
            staffId = o.optString("staff_id").takeIf { it.isNotBlank() && it != "null" },
            staffName = o.optString("staff_name").takeIf { it.isNotBlank() && it != "null" },
            staffCode = o.optString("staff_code").takeIf { it.isNotBlank() && it != "null" },
            staffCategory = o.optString("staff_category").takeIf { it.isNotBlank() && it != "null" },
            staffGroup = o.optString("staff_group").takeIf { it.isNotBlank() && it != "null" },
            role = o.optString("role").takeIf { it.isNotBlank() && it != "null" },
            department = o.optString("department").takeIf { it.isNotBlank() && it != "null" },
            assignedLocation = o.optString("assigned_location").takeIf { it.isNotBlank() && it != "null" },
            checkId = o.optString("check_id").takeIf { it.isNotBlank() && it != "null" },
            classId = o.optString("class_id").takeIf { it.isNotBlank() && it != "null" },
            className = o.optString("class_name").takeIf { it.isNotBlank() && it != "null" },
            subjectId = o.optString("subject_id").takeIf { it.isNotBlank() && it != "null" },
            subject = o.optString("subject").takeIf { it.isNotBlank() && it != "null" },
            isGroupReport = isGroup,
            groupMembers = groupMembers,
            severity = o.optString("severity").takeIf { it.isNotBlank() && it != "null" } ?: "MEDIUM",
            exceptionText = o.optString("exception").takeIf { it.isNotBlank() && it != "null" } ?: o.optString("exception_text"),
            effectText = o.optString("effect").takeIf { it.isNotBlank() && it != "null" } ?: o.optString("effect_text"),
            category = o.optString("category").takeIf { it.isNotBlank() && it != "null" } ?: divStr,
            division = divStr,
            targetType = o.optString("target_type", "staff"),
            complianceCheck = o.optString("compliance_check").takeIf { it.isNotBlank() && it != "null" } ?: o.optString("category"),
            evidenceUrl = primaryEvidenceUrl,
            evidenceType = primaryEvidenceType,
            evidenceName = o.optString("evidence_name").takeIf { it.isNotBlank() && it != "null" }
                ?: primaryEvidenceUrl?.substringAfterLast('/')?.substringBefore('?'),
            evidenceUrls = if (evUrls.isNotEmpty()) evUrls else listOfNotNull(primaryEvidenceUrl),
            evidenceTypes = if (evTypes.isNotEmpty()) evTypes else if (primaryEvidenceUrl != null) listOf(primaryEvidenceType) else emptyList(),
            status = ReportResolutionStatus.fromKey(o.optString("status")),
            isSeen = isSeen,
            seenAt = o.optString("seen_at").takeIf { it.isNotBlank() && it != "null" },
            seenBy = o.optString("seen_by").takeIf { it.isNotBlank() && it != "null" },
            resolutionNotes = o.optString("resolution_notes").takeIf { it.isNotBlank() && it != "null" },
            resolvedBy = o.optString("resolved_by").takeIf { it.isNotBlank() && it != "null" },
            resolvedAt = o.optString("resolved_at").takeIf { it.isNotBlank() && it != "null" },
            createdAt = o.optString("created_at")
        )
    }

    suspend fun createReport(
        config: SupabaseConfig,
        session: UserSession,
        payload: JSONObject
    ): Result<ComplianceReport> {
        val current = JSONObject(payload.toString())
        val optionalCols = listOf(
            "role", "staff_group", "department", "assigned_location",
            "evidence_name", "evidence_urls", "evidence_types",
            "is_group_report", "group_members", "session"
        )

        var res = api.requestJson(
            config,
            "POST",
            "/rest/v1/compliance_reports",
            current.toString(),
            session.accessToken,
            mapOf("Prefer" to "return=representation")
        )

        // Handle check_id foreign-key constraint if custom check ID isn't in public.compliance_checks
        if (!res.isSuccess && res.errorMessage.orEmpty().contains("check_id", ignoreCase = true)) {
            current.put("check_id", JSONObject.NULL)
            res = api.requestJson(
                config,
                "POST",
                "/rest/v1/compliance_reports",
                current.toString(),
                session.accessToken,
                mapOf("Prefer" to "return=representation")
            )
        }

        if (!res.isSuccess) {
            val errLow = res.errorMessage.orEmpty().lowercase(Locale.US)
            var stripped = false
            optionalCols.forEach { col ->
                if (errLow.contains(col)) {
                    current.remove(col)
                    stripped = true
                }
            }
            if (!stripped && (errLow.contains("column") || errLow.contains("schema cache"))) {
                optionalCols.forEach { current.remove(it) }
                stripped = true
            }
            if (stripped) {
                res = api.requestJson(
                    config,
                    "POST",
                    "/rest/v1/compliance_reports",
                    current.toString(),
                    session.accessToken,
                    mapOf("Prefer" to "return=representation")
                )
            }
        }

        if (!res.isSuccess) {
            return Result.failure(Exception(res.errorMessage ?: "Failed to submit compliance report."))
        }
        val arr = api.parseJsonArraySafe(res.body)
        if (arr.length() == 0) {
            return Result.failure(Exception("Report saved but response could not be parsed."))
        }
        val created = parseReport(arr.getJSONObject(0))

        // Emit server notification for Directorate Admins matching Compliance Web
        emitReportNotification(
            config = config,
            token = session.accessToken,
            targetUserId = null,
            targetRole = "admin",
            reportId = created.id,
            type = "NEW_SUBMISSION",
            title = "New ${created.division} Exception",
            message = "${created.reporterName} reported ${created.complianceCheck} (${created.staffName ?: created.division})."
        )

        return Result.success(created)
    }

    suspend fun updateReport(
        config: SupabaseConfig,
        token: String,
        reportId: String,
        updates: JSONObject
    ): Result<ComplianceReport> {
        val current = JSONObject(updates.toString())
        val optionalCols = listOf(
            "evidence_name", "evidence_urls", "evidence_types",
            "is_group_report", "group_members", "session"
        )

        var res = api.requestJson(
            config,
            "PATCH",
            "/rest/v1/compliance_reports?id=eq.${enc(reportId)}",
            current.toString(),
            token,
            mapOf("Prefer" to "return=representation")
        )

        if (!res.isSuccess && res.errorMessage.orEmpty().contains("check_id", ignoreCase = true)) {
            current.put("check_id", JSONObject.NULL)
            res = api.requestJson(
                config,
                "PATCH",
                "/rest/v1/compliance_reports?id=eq.${enc(reportId)}",
                current.toString(),
                token,
                mapOf("Prefer" to "return=representation")
            )
        }

        if (!res.isSuccess) {
            val errLow = res.errorMessage.orEmpty().lowercase(Locale.US)
            var stripped = false
            optionalCols.forEach { col ->
                if (errLow.contains(col)) {
                    current.remove(col)
                    stripped = true
                }
            }
            if (!stripped && (errLow.contains("column") || errLow.contains("schema cache"))) {
                optionalCols.forEach { current.remove(it) }
                stripped = true
            }
            if (stripped) {
                res = api.requestJson(
                    config,
                    "PATCH",
                    "/rest/v1/compliance_reports?id=eq.${enc(reportId)}",
                    current.toString(),
                    token,
                    mapOf("Prefer" to "return=representation")
                )
            }
        }

        if (!res.isSuccess) {
            return Result.failure(Exception(res.errorMessage ?: "Failed to update report."))
        }
        val arr = api.parseJsonArraySafe(res.body)
        return if (arr.length() > 0) Result.success(parseReport(arr.getJSONObject(0)))
        else Result.failure(Exception("Report update returned no data."))
    }

    suspend fun setReportSeenState(
        config: SupabaseConfig,
        session: UserSession,
        reportId: String,
        seen: Boolean
    ): Result<ComplianceReport> {
        val updates = JSONObject().apply {
            if (seen) {
                put("review_status", "SEEN")
                put("is_seen", true)
                put("seen", true)
                put("seen_at", java.time.Instant.now().toString())
                put("seen_by", session.displayName.ifBlank { session.email })
            } else {
                put("review_status", "UNSEEN")
                put("is_seen", false)
                put("seen", false)
                put("seen_at", JSONObject.NULL)
                put("seen_by", JSONObject.NULL)
            }
        }
        val updated = updateReport(config, session.accessToken, reportId, updates)
        updated.onSuccess { report ->
            if (report.reportedBy.isNotBlank() && report.reportedBy != session.userId) {
                if (seen) {
                    emitReportNotification(
                        config = config,
                        token = session.accessToken,
                        targetUserId = report.reportedBy,
                        targetRole = null,
                        reportId = report.id,
                        type = "SEEN",
                        title = "Exception Marked as Seen",
                        message = "Your ${report.complianceCheck} report (${report.reportNumber}) has been seen by the Directorate."
                    )
                } else {
                    emitReportNotification(
                        config = config,
                        token = session.accessToken,
                        targetUserId = report.reportedBy,
                        targetRole = null,
                        reportId = report.id,
                        type = "NEEDS_REVIEW",
                        title = "Exception Marked for Review",
                        message = "Your ${report.complianceCheck} report (${report.reportNumber}) has been marked as Needs Review by ${session.displayName.ifBlank { session.email }}."
                    )
                }
            }
        }
        return updated
    }

    suspend fun updateReportResolution(
        config: SupabaseConfig,
        session: UserSession,
        reportId: String,
        status: ReportResolutionStatus,
        notes: String
    ): Result<ComplianceReport> {
        val updates = JSONObject().apply {
            put("status", status.key)
            put("resolution_notes", notes.trim())
            if (status == ReportResolutionStatus.RESOLVED) {
                put("resolved_by", session.displayName.ifBlank { session.email })
                put("resolved_at", java.time.Instant.now().toString())
            }
        }
        val updated = updateReport(config, session.accessToken, reportId, updates)
        updated.onSuccess { report ->
            if (report.reportedBy.isNotBlank() && report.reportedBy != session.userId) {
                val noteTrimmed = notes.trim()
                val isEvidenceFlag = noteTrimmed.lowercase().contains("evidence") &&
                    (noteTrimmed.lowercase().contains("flag") || noteTrimmed.lowercase().contains("reject") || status == ReportResolutionStatus.ACTION_REQUIRED)
                val notifType = if (status == ReportResolutionStatus.ACTION_REQUIRED || status == ReportResolutionStatus.REJECTED) {
                    "ACTION_REQUIRED"
                } else {
                    "ACCEPTED"
                }
                val title = when {
                    isEvidenceFlag -> "Evidence Rejected — Review Required"
                    status == ReportResolutionStatus.REJECTED -> "Exception Rejected — Review Required"
                    status == ReportResolutionStatus.ACTION_REQUIRED -> "Action Required on Exception"
                    else -> "Exception Accepted"
                }
                val body = when {
                    isEvidenceFlag -> "The evidence for your report ${report.reportNumber} (${report.complianceCheck}) was flagged/rejected.${if (noteTrimmed.isNotEmpty()) " Note: $noteTrimmed" else ""}"
                    status == ReportResolutionStatus.REJECTED -> "Your report ${report.reportNumber} (${report.complianceCheck}) was rejected and needs review.${if (noteTrimmed.isNotEmpty()) " Note: $noteTrimmed" else ""}"
                    status == ReportResolutionStatus.ACTION_REQUIRED -> "Your report ${report.reportNumber} (${report.complianceCheck}) requires action.${if (noteTrimmed.isNotEmpty()) " Note: $noteTrimmed" else ""}"
                    else -> "Your report ${report.reportNumber} (${report.complianceCheck}) has been accepted."
                }
                emitReportNotification(
                    config = config,
                    token = session.accessToken,
                    targetUserId = report.reportedBy,
                    targetRole = null,
                    reportId = report.id,
                    type = notifType,
                    title = title,
                    message = body
                )
            }
        }
        return updated
    }

    suspend fun deleteReport(
        config: SupabaseConfig,
        token: String,
        reportId: String
    ): Result<Unit> {
        val res = api.requestJson(
            config,
            "DELETE",
            "/rest/v1/compliance_reports?id=eq.${enc(reportId)}",
            accessToken = token
        )
        return if (res.isSuccess) Result.success(Unit)
        else Result.failure(Exception(res.errorMessage ?: "Failed to delete report."))
    }

    // ---------------------------------------------------------------------
    // STORAGE (EVIDENCE UPLOAD, COMPRESSION & CROSS-PLATFORM VIEWING)
    // ---------------------------------------------------------------------
    suspend fun uploadEvidenceFile(
        config: SupabaseConfig,
        token: String,
        reportNumber: String,
        file: File,
        mimeType: String,
        hintCategory: String? = null,
        onStageProgress: (String, Int) -> Unit = { _, _ -> },
        onProgress: (Int) -> Unit = {}
    ): Result<UploadedEvidenceResult> = withContext(Dispatchers.IO) {
        if (!file.exists() || file.length() <= 0L) {
            return@withContext Result.failure(Exception("Selected evidence file could not be found or is empty."))
        }
        prepareAndUploadEvidence(
            config = config,
            token = token,
            reportNumber = reportNumber,
            sourceFile = file,
            rawFileName = file.name,
            rawMimeType = mimeType,
            hintCategory = hintCategory,
            onStageProgress = onStageProgress,
            onProgress = onProgress
        )
    }

    suspend fun uploadEvidenceUri(
        config: SupabaseConfig,
        token: String,
        reportNumber: String,
        uri: Uri,
        fallbackMime: String,
        hintCategory: String? = null,
        onStageProgress: (String, Int) -> Unit = { _, _ -> },
        onProgress: (Int) -> Unit = {}
    ): Result<UploadedEvidenceResult> = withContext(Dispatchers.IO) {
        val rawMime = runCatching { context.contentResolver.getType(uri) }.getOrNull() ?: fallbackMime
        val displayName = resolveUriDisplayName(uri) ?: "evidence_${System.currentTimeMillis()}"
        val preResolved = EvidenceMimeResolver.resolve(displayName, rawMime, hintCategory)

        val tempDir = File(context.cacheDir, "upload_staging").apply { if (!exists()) mkdirs() }
        val basePart = displayName.substringBeforeLast('.')
            .replace(Regex("[^a-zA-Z0-9_-]"), "_")
            .take(28)
            .ifBlank { "evidence" }
        val stagedFile = File(tempDir, "${basePart}_${System.currentTimeMillis()}.${preResolved.extension}")

        val copied = runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(stagedFile).use { output -> input.copyTo(output) }
            }
            stagedFile.exists() && stagedFile.length() > 0L
        }.getOrDefault(false)

        if (!copied) {
            return@withContext Result.failure(Exception("Unable to read selected evidence file from device storage."))
        }

        val result = prepareAndUploadEvidence(
            config = config,
            token = token,
            reportNumber = reportNumber,
            sourceFile = stagedFile,
            rawFileName = displayName,
            rawMimeType = rawMime,
            hintCategory = hintCategory ?: preResolved.category,
            onStageProgress = onStageProgress,
            onProgress = onProgress
        )
        runCatching { stagedFile.delete() }
        result
    }

    private suspend fun prepareAndUploadEvidence(
        config: SupabaseConfig,
        token: String,
        reportNumber: String,
        sourceFile: File,
        rawFileName: String,
        rawMimeType: String?,
        hintCategory: String?,
        onStageProgress: (String, Int) -> Unit = { _, _ -> },
        onProgress: (Int) -> Unit = {}
    ): Result<UploadedEvidenceResult> = withContext(Dispatchers.IO) {
        var resolved = EvidenceMimeResolver.resolve(rawFileName, rawMimeType, hintCategory)
        var effectiveFile = sourceFile
        var tempCompressedFile: File? = null

        // Compress images & large videos automatically before upload (emit "compressing" stage first)
        if (resolved.category == "image" && resolved.extension !in listOf("svg", "gif")) {
            onStageProgress("compressing", 20)
            MediaCompressor.compressImageFile(context, sourceFile).onSuccess { comp ->
                if (comp.file.exists() && comp.file.length() > 0L) {
                    effectiveFile = comp.file
                    if (comp.file.absolutePath != sourceFile.absolutePath) {
                        tempCompressedFile = comp.file
                    }
                    resolved = ResolvedEvidenceMime("image", comp.mimeType, "jpg")
                }
            }
            onStageProgress("compressing", 100)
        } else if (resolved.category == "video" && sourceFile.length() > 500 * 1024L) {
            onStageProgress("compressing", 15)
            MediaCompressor.compressVideoFile(context, sourceFile).onSuccess { comp ->
                if (comp.file.exists() && comp.file.length() > 0L) {
                    effectiveFile = comp.file
                    if (comp.file.absolutePath != sourceFile.absolutePath) {
                        tempCompressedFile = comp.file
                    }
                    resolved = ResolvedEvidenceMime("video", "video/mp4", "mp4")
                }
            }
            onStageProgress("compressing", 100)
        }

        val maxBytes = when (resolved.category) {
            "image" -> 20L * 1024L * 1024L
            "audio" -> 30L * 1024L * 1024L
            "video" -> 100L * 1024L * 1024L
            else -> 25L * 1024L * 1024L
        }
        if (effectiveFile.length() > maxBytes) {
            tempCompressedFile?.let { runCatching { it.delete() } }
            val maxMb = maxBytes / (1024L * 1024L)
            return@withContext Result.failure(
                Exception("Evidence file exceeds the ${maxMb}MB limit for ${resolved.category} attachments.")
            )
        }

        val safeBase = rawFileName
            .substringBeforeLast('.')
            .replace(Regex("[^a-zA-Z0-9_-]"), "_")
            .take(32)
            .ifBlank { "evidence" }
        val finalFileName = "$safeBase.${resolved.extension}"
        val rand = UUID.randomUUID().toString().replace("-", "").take(16)
        val safeReportRef = reportNumber.replace(Regex("[^a-zA-Z0-9_-]"), "_").ifBlank { "audit" }
        val objectPath = "evidence/$safeReportRef/$rand/$finalFileName"

        val uploaded = uploadObjectToCloud(
            config = config,
            token = token,
            objectPath = objectPath,
            file = effectiveFile,
            fileName = finalFileName,
            mimeType = resolved.mimeType,
            category = resolved.category,
            reportId = safeReportRef,
            onProgress = { pct ->
                onStageProgress("uploading", pct)
                onProgress(pct)
            }
        )

        tempCompressedFile?.let { runCatching { it.delete() } }
        uploaded
    }

    private suspend fun uploadObjectToCloud(
        config: SupabaseConfig,
        token: String,
        objectPath: String,
        file: File,
        fileName: String,
        mimeType: String,
        category: String,
        reportId: String?,
        onProgress: (Int) -> Unit = {}
    ): Result<UploadedEvidenceResult> = withContext(Dispatchers.IO) {
        // UNIFIED UPLOADER: Stream JSON payload via HttpURLConnection with REAL byte progress
        // and no premature timeout while bytes continue flowing on slow networks.
        try {
            val fileBytes = file.readBytes()
            val dataBase64 = android.util.Base64.encodeToString(fileBytes, android.util.Base64.NO_WRAP)
            val payloadBytes = JSONObject().apply {
                if (category == "avatar") {
                    put("action", "upload_avatar")
                }
                put("fileName", fileName)
                put("contentType", mimeType)
                put("dataBase64", dataBase64)
                if (!reportId.isNullOrBlank() && category != "avatar") {
                    put("reportId", reportId)
                }
            }.toString().toByteArray(Charsets.UTF_8)

            val endpoint = java.net.URL("${config.url.trimEnd('/')}/functions/v1/b2-upload")
            val conn = (endpoint.openConnection() as java.net.HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 45_000
                readTimeout = 0 // Patient read timeout so slow uploads finish cleanly
                setFixedLengthStreamingMode(payloadBytes.size)
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("apikey", config.anonKey)
                setRequestProperty("Authorization", "Bearer $token")
            }

            conn.outputStream.use { out ->
                val chunkSize = 16 * 1024
                var offset = 0
                val total = payloadBytes.size.coerceAtLeast(1)
                while (offset < payloadBytes.size) {
                    val count = minOf(chunkSize, payloadBytes.size - offset)
                    out.write(payloadBytes, offset, count)
                    offset += count
                    val pct = ((offset.toLong() * 99L) / total.toLong()).toInt().coerceIn(1, 99)
                    onProgress(pct)
                }
                out.flush()
            }

            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            conn.disconnect()

            if (code in 200..299) {
                onProgress(100)
                val obj = JSONObject(body)
                val errTxt = obj.optString("error").takeIf { it.isNotBlank() && it != "null" }
                if (errTxt != null) {
                    return@withContext Result.failure(Exception(errTxt))
                }
                val objectKey = obj.optString("objectKey").takeIf { it.isNotBlank() } ?: objectPath
                val storedUrl = obj.optString("signedUrl").takeIf { it.isNotBlank() && it != "null" }
                    ?: obj.optString("url").takeIf { it.isNotBlank() && it != "null" }
                    ?: return@withContext Result.failure(Exception("Backblaze upload returned no URL."))
                return@withContext Result.success(
                    UploadedEvidenceResult(
                        storedUrl = storedUrl,
                        storagePath = objectKey,
                        fileName = obj.optString("fileName").takeIf { it.isNotBlank() } ?: fileName,
                        mimeType = obj.optString("contentType").takeIf { it.isNotBlank() } ?: mimeType,
                        category = if (category == "avatar") "image" else category,
                        provider = "backblaze"
                    )
                )
            }
            return@withContext Result.failure(
                Exception("Upload failed ($code). Please tap Resend.")
            )
        } catch (e: Exception) {
            return@withContext Result.failure(Exception(e.message ?: "Network error while uploading evidence."))
        }
    }

    private suspend fun uploadViaWebAppB2(
        config: SupabaseConfig,
        token: String,
        webBase: String,
        objectPath: String,
        file: File,
        fileName: String,
        mimeType: String,
        category: String,
        reportId: String?
    ): Result<UploadedEvidenceResult> {
        val commonHeaders = mapOf(
            "Authorization" to "Bearer $token",
            "x-supabase-url" to config.url,
            "x-supabase-anon-key" to config.anonKey
        )

        // Direct handshake: /api/storage/b2/upload-url -> B2 uploadUrl -> /api/storage/b2/confirm-upload
        val initBody = JSONObject().apply {
            put("path", objectPath)
            put("contentType", mimeType)
            put("supabaseUrl", config.url)
            put("supabaseAnonKey", config.anonKey)
        }.toString()

        val initRes = api.requestExternalJson("$webBase/api/storage/b2/upload-url", "POST", initBody, commonHeaders)
        if (initRes.isSuccess) {
            val initJson = api.parseJsonObjectSafe(initRes.body)
            val uploadUrl = initJson.optString("uploadUrl")
            val uploadAuthToken = initJson.optString("uploadAuthToken")
            val encodedPath = initJson.optString("encodedPath").ifBlank { api.encodeStoragePath(objectPath) }

            if (uploadUrl.isNotBlank() && uploadAuthToken.isNotBlank()) {
                val sha1 = api.computeSha1Hex(file)
                val b2Up = api.uploadRawToUrl(
                    uploadUrl = uploadUrl,
                    file = file,
                    mimeType = mimeType,
                    headers = mapOf(
                        "Authorization" to uploadAuthToken,
                        "X-Bz-File-Name" to encodedPath,
                        "Content-Type" to mimeType,
                        "X-Bz-Content-Sha1" to sha1
                    )
                )
                if (b2Up.isSuccess) {
                    val b2Obj = api.parseJsonObjectSafe(b2Up.body)
                    val confirmBody = JSONObject().apply {
                        put("path", objectPath)
                        put("b2FileId", b2Obj.optString("fileId"))
                        put("fileName", fileName)
                        put("contentType", mimeType)
                        put("size", file.length())
                        put("sha1", sha1)
                        put("category", if (category == "avatar") "avatar" else "evidence")
                        if (!reportId.isNullOrBlank()) put("reportId", reportId)
                        put("supabaseUrl", config.url)
                        put("supabaseAnonKey", config.anonKey)
                    }.toString()
                    api.requestExternalJson("$webBase/api/storage/b2/confirm-upload", "POST", confirmBody, commonHeaders)
                    val proxyPath = "/api/storage/b2/file?path=${enc(objectPath)}"
                    return Result.success(
                        UploadedEvidenceResult(
                            storedUrl = proxyPath,
                            storagePath = objectPath,
                            fileName = fileName,
                            mimeType = mimeType,
                            category = if (category == "avatar") "image" else category,
                            provider = "backblaze"
                        )
                    )
                }
            }
        }

        // Proxy fallback: /api/storage/b2/upload
        val proxyHeaders = commonHeaders + buildMap {
            put("x-object-path", enc(objectPath))
            put("x-content-type", mimeType)
            put("x-file-name", enc(fileName))
            put("x-category", if (category == "avatar") "avatar" else "evidence")
            if (!reportId.isNullOrBlank()) put("x-report-id", reportId)
        }
        val proxyRes = api.uploadRawToUrl("$webBase/api/storage/b2/upload", file, mimeType, proxyHeaders)
        if (proxyRes.isSuccess) {
            val proxyPath = "/api/storage/b2/file?path=${enc(objectPath)}"
            return Result.success(
                UploadedEvidenceResult(
                    storedUrl = proxyPath,
                    storagePath = objectPath,
                    fileName = fileName,
                    mimeType = mimeType,
                    category = if (category == "avatar") "image" else category,
                    provider = "backblaze"
                )
            )
        }
        return Result.failure(Exception(proxyRes.errorMessage ?: "Web B2 upload unavailable"))
    }

    private suspend fun getOrAuthorizeDirectB2(
        config: SupabaseConfig,
        token: String
    ): B2AuthSession? {
        val now = System.currentTimeMillis()
        cachedB2Auth?.let { existing ->
            if (now - existing.authorizedAtMillis < B2_AUTH_TTL_MS) return existing
        }

        val runtime = cachedB2Runtime ?: run {
            if (b2RuntimeProbeAttemptedForToken == token) return null
            b2RuntimeProbeAttemptedForToken = token
            val rpcRes = api.requestJson(config, "POST", "/rest/v1/rpc/admin_get_b2_runtime_config", "{}", token)
            if (!rpcRes.isSuccess) return null
            val obj = api.parseJsonObjectSafe(rpcRes.body)
            if (!obj.optBoolean("success", false)) return null
            val cfg = B2RuntimeConfig(
                keyId = obj.optString("keyId").trim(),
                applicationKey = obj.optString("applicationKey").trim(),
                bucketName = obj.optString("bucketName").trim(),
                bucketId = obj.optString("bucketId").trim(),
                bucketType = obj.optString("bucketType", "allPrivate").trim(),
                apiUrl = obj.optString("apiUrl").trim(),
                downloadUrl = obj.optString("downloadUrl").trim()
            )
            if (!cfg.isUsable) return null
            cachedB2Runtime = cfg
            cfg
        }

        val basicCreds = Base64.encodeToString(
            "${runtime.keyId}:${runtime.applicationKey}".toByteArray(Charsets.UTF_8),
            Base64.NO_WRAP
        )
        val authRes = api.requestExternalJson(
            url = "https://api.backblazeb2.com/b2api/v2/b2_authorize_account",
            method = "GET",
            bodyJson = null,
            headers = mapOf("Authorization" to "Basic $basicCreds")
        )
        if (!authRes.isSuccess) return null
        val authObj = api.parseJsonObjectSafe(authRes.body)
        val authToken = authObj.optString("authorizationToken")
        val apiUrl = authObj.optString("apiUrl").ifBlank { runtime.apiUrl }.trimEnd('/')
        val downloadUrl = authObj.optString("downloadUrl").ifBlank { runtime.downloadUrl }.trimEnd('/')
        var bucketId = runtime.bucketId
        if (bucketId.isBlank()) {
            bucketId = authObj.optJSONObject("allowed")?.optString("bucketId").orEmpty()
        }
        if (authToken.isBlank() || apiUrl.isBlank() || bucketId.isBlank()) return null

        val session = B2AuthSession(
            authorizationToken = authToken,
            apiUrl = apiUrl,
            downloadUrl = downloadUrl,
            bucketId = bucketId,
            bucketName = runtime.bucketName,
            bucketType = runtime.bucketType,
            authorizedAtMillis = now
        )
        cachedB2Auth = session
        return session
    }

    private suspend fun uploadViaDirectB2(
        config: SupabaseConfig,
        token: String,
        objectPath: String,
        file: File,
        fileName: String,
        mimeType: String,
        category: String,
        reportId: String?
    ): Result<UploadedEvidenceResult> {
        val b2 = getOrAuthorizeDirectB2(config, token)
            ?: return Result.failure(Exception("Direct B2 runtime config not available"))

        val getUrlBody = JSONObject().apply { put("bucketId", b2.bucketId) }.toString()
        val urlRes = api.requestExternalJson(
            url = "${b2.apiUrl}/b2api/v2/b2_get_upload_url",
            method = "POST",
            bodyJson = getUrlBody,
            headers = mapOf("Authorization" to b2.authorizationToken)
        )
        if (!urlRes.isSuccess) {
            return Result.failure(Exception(urlRes.errorMessage ?: "Failed obtaining B2 upload URL"))
        }
        val urlObj = api.parseJsonObjectSafe(urlRes.body)
        val uploadUrl = urlObj.optString("uploadUrl")
        val uploadAuthToken = urlObj.optString("authorizationToken")
        if (uploadUrl.isBlank() || uploadAuthToken.isBlank()) {
            return Result.failure(Exception("Empty B2 upload URL"))
        }

        val encodedPath = api.encodeStoragePath(objectPath)
        val sha1 = api.computeSha1Hex(file)
        val upRes = api.uploadRawToUrl(
            uploadUrl = uploadUrl,
            file = file,
            mimeType = mimeType,
            headers = mapOf(
                "Authorization" to uploadAuthToken,
                "X-Bz-File-Name" to encodedPath,
                "Content-Type" to mimeType,
                "X-Bz-Content-Sha1" to sha1
            )
        )
        if (!upRes.isSuccess) {
            return Result.failure(Exception(upRes.errorMessage ?: "Direct B2 upload failed"))
        }
        val upObj = api.parseJsonObjectSafe(upRes.body)
        val proxyPath = "/api/storage/b2/file?path=${enc(objectPath)}"

        // Sync metadata into public.storage_objects
        val syncBody = JSONObject().apply {
            put("p_bucket_name", b2.bucketName)
            put("p_object_key", objectPath)
            put("p_b2_file_id", upObj.optString("fileId"))
            put("p_file_name", fileName)
            put("p_content_type", mimeType)
            put("p_size_bytes", file.length())
            put("p_sha1_hash", sha1)
            put("p_category", if (category == "avatar") "avatar" else "evidence")
            put("p_report_id", reportId ?: JSONObject.NULL)
            put("p_public_url", proxyPath)
            put("p_bucket_id", b2.bucketId)
        }.toString()
        api.requestJson(config, "POST", "/rest/v1/rpc/sync_storage_object", syncBody, token)

        return Result.success(
            UploadedEvidenceResult(
                storedUrl = proxyPath,
                storagePath = objectPath,
                fileName = fileName,
                mimeType = mimeType,
                category = if (category == "avatar") "image" else category,
                provider = "backblaze"
            )
        )
    }

    suspend fun getSignedEvidenceUrl(
        config: SupabaseConfig,
        token: String,
        storedPathOrUrl: String
    ): Result<String> = withContext(Dispatchers.IO) {
        val raw = storedPathOrUrl.trim()
        if (raw.isBlank()) {
            return@withContext Result.failure(Exception("Evidence path is empty."))
        }

        // 1. Local URIs / local files
        if (raw.startsWith("content://", true) || raw.startsWith("file://", true)) {
            return@withContext Result.success(raw)
        }
        if (raw.startsWith("/") && !raw.startsWith("/api/") && !raw.startsWith("/storage/v1/")) {
            val local = File(raw)
            if (local.exists()) return@withContext Result.success(Uri.fromFile(local).toString())
        }

        // Check in-memory signed URL cache
        val now = System.currentTimeMillis()
        signedUrlCache[raw]?.let { (cachedUrl, expiresAt) ->
            if (now < expiresAt) return@withContext Result.success(cachedUrl)
        }

        // 2. Explicit Supabase Storage URL (/storage/v1/object/(public|sign|authenticated)/compliance-evidence/...)
        val supabaseExtracted = extractSupabaseEvidencePath(raw)
        if (supabaseExtracted != null) {
            signSupabaseEvidencePath(config, token, supabaseExtracted).onSuccess { signed ->
                signedUrlCache[raw] = signed to (now + SIGNED_URL_TTL_MS)
                return@withContext Result.success(signed)
            }
        }

        // 3. External non-B2, non-Supabase HTTPS URL (already directly playable/viewable)
        val isB2Reference = raw.startsWith("/api/storage/b2/", true) ||
            raw.startsWith("b2://", true) ||
            raw.contains("backblazeb2.com/file/", true)
        if ((raw.startsWith("https://", true) || raw.startsWith("http://", true)) &&
            supabaseExtracted == null &&
            !isB2Reference
        ) {
            return@withContext Result.success(raw)
        }

        // 4. Extract canonical object key for B2 or bare storage paths (e.g., "evidence/..." or "avatars/...")
        val cleanObjectPath = extractCanonicalObjectPath(raw)
        if (cleanObjectPath.isBlank()) {
            return@withContext Result.failure(Exception("Invalid evidence storage path."))
        }

        // 4a. If Web App URL is configured, ask /api/storage/b2/signed-url
        val webBase = effectiveWebAppUrl(config)
        if (webBase.isNotBlank()) {
            val signBody = JSONObject().apply {
                put("path", cleanObjectPath)
                put("expiresIn", 3600)
                put("supabaseUrl", config.url)
                put("supabaseAnonKey", config.anonKey)
            }.toString()
            val signHeaders = mapOf(
                "Authorization" to "Bearer $token",
                "x-supabase-url" to config.url,
                "x-supabase-anon-key" to config.anonKey
            )
            val b2SignRes = api.requestExternalJson("$webBase/api/storage/b2/signed-url", "POST", signBody, signHeaders)
            if (b2SignRes.isSuccess) {
                val obj = api.parseJsonObjectSafe(b2SignRes.body)
                val url = obj.optString("url")
                if (url.startsWith("http", true)) {
                    signedUrlCache[raw] = url to (now + SIGNED_URL_TTL_MS)
                    return@withContext Result.success(url)
                }
            }
            if (isB2Reference) {
                val proxyRedirectUrl = "$webBase/api/storage/b2/file?path=${enc(cleanObjectPath)}&redirect=1"
                return@withContext Result.success(proxyRedirectUrl)
            }
        }

        // 4b. Direct native B2 download authorization via admin_get_b2_runtime_config
        val b2WorkerBase = "https://cool-butterfly-32a3.ifeanyiof360.workers.dev"
        getOrAuthorizeDirectB2(config, token)?.let { b2 ->
            val encodedPath = api.encodeStoragePath(cleanObjectPath)
            val dlOrigin = b2.downloadUrl.trimEnd('/').ifBlank { b2WorkerBase }
            val useWorkerProxy = !dlOrigin.contains(".backblazeb2.com", ignoreCase = true)
            val fileUrlBase = if (useWorkerProxy) {
                "$dlOrigin/$encodedPath"
            } else {
                "$dlOrigin/file/${b2.bucketName}/$encodedPath"
            }
            if (b2.bucketType.equals("allPublic", ignoreCase = true)) {
                signedUrlCache[raw] = fileUrlBase to (now + SIGNED_URL_TTL_MS)
                return@withContext Result.success(fileUrlBase)
            }
            val dlBody = JSONObject().apply {
                put("bucketId", b2.bucketId)
                put("fileNamePrefix", cleanObjectPath)
                put("validDurationInSeconds", 3600)
            }.toString()
            val dlRes = api.requestExternalJson(
                url = "${b2.apiUrl}/b2api/v2/b2_get_download_authorization",
                method = "POST",
                bodyJson = dlBody,
                headers = mapOf("Authorization" to b2.authorizationToken)
            )
            if (dlRes.isSuccess) {
                val dlToken = api.parseJsonObjectSafe(dlRes.body).optString("authorizationToken")
                if (dlToken.isNotBlank()) {
                    val signedB2Url = "$fileUrlBase?Authorization=${enc(dlToken)}"
                    signedUrlCache[raw] = signedB2Url to (now + SIGNED_URL_TTL_MS)
                    return@withContext Result.success(signedB2Url)
                }
            }
        }

        // 4c. Check public B2 bucket metadata from storage_providers_config if public
        val cfgRes = api.requestJson(
            config,
            "GET",
            "/rest/v1/storage_providers_config?id=eq.active&select=b2_bucket_name,b2_bucket_type,b2_download_url&limit=1",
            accessToken = token
        )
        if (cfgRes.isSuccess) {
            val row = api.parseJsonArraySafe(cfgRes.body).optJSONObject(0)
            if (row != null && row.optString("b2_bucket_type").equals("allPublic", ignoreCase = true)) {
                val dlBase = row.optString("b2_download_url").trimEnd('/').ifBlank { b2WorkerBase }
                val bName = row.optString("b2_bucket_name").trim()
                val pubUrl = if (!dlBase.contains(".backblazeb2.com", ignoreCase = true)) {
                    "$dlBase/${api.encodeStoragePath(cleanObjectPath)}"
                } else if (bName.isNotBlank()) {
                    "$dlBase/file/$bName/${api.encodeStoragePath(cleanObjectPath)}"
                } else {
                    ""
                }
                if (pubUrl.isNotBlank()) {
                    signedUrlCache[raw] = pubUrl to (now + SIGNED_URL_TTL_MS)
                    return@withContext Result.success(pubUrl)
                }
            }
        }

        // 4d. Supabase Storage 'compliance-evidence' bucket signed URL
        val sbSigned = signSupabaseEvidencePath(config, token, cleanObjectPath)
        if (sbSigned.isSuccess) {
            val url = sbSigned.getOrThrow()
            signedUrlCache[raw] = url to (now + SIGNED_URL_TTL_MS)
            return@withContext Result.success(url)
        }

        if (isB2Reference && webBase.isBlank()) {
            return@withContext Result.failure(
                Exception("This file is stored in private Backblaze B2. Add your Web App Host URL in Settings > Compliance Cloud Backend to stream private B2 files.")
            )
        }

        Result.failure(sbSigned.exceptionOrNull() ?: Exception("Unable to authorize evidence view."))
    }

    private fun extractSupabaseEvidencePath(raw: String): String? {
        val prefixes = listOf(
            "/storage/v1/object/public/compliance-evidence/",
            "/storage/v1/object/sign/compliance-evidence/",
            "/storage/v1/object/authenticated/compliance-evidence/",
            "/storage/v1/object/compliance-evidence/"
        )
        for (prefix in prefixes) {
            val idx = raw.indexOf(prefix, ignoreCase = true)
            if (idx >= 0) {
                val after = raw.substring(idx + prefix.length).substringBefore('?')
                return runCatching { URLDecoder.decode(after, "UTF-8") }.getOrDefault(after).trimStart('/')
            }
        }
        return null
    }

    private fun extractCanonicalObjectPath(raw: String): String {
        if (raw.startsWith("/api/storage/b2/file", ignoreCase = true) || raw.contains("/api/storage/b2/file?", ignoreCase = true)) {
            val query = raw.substringAfter('?', "")
            for (param in query.split('&')) {
                val parts = param.split('=', limit = 2)
                if (parts.size == 2 && parts[0].equals("path", ignoreCase = true)) {
                    return runCatching { URLDecoder.decode(parts[1], "UTF-8") }.getOrDefault(parts[1]).trimStart('/')
                }
            }
        }
        if (raw.startsWith("b2://", ignoreCase = true)) {
            val withoutScheme = raw.substring(5)
            val slash = withoutScheme.indexOf('/')
            return if (slash >= 0) withoutScheme.substring(slash + 1).trimStart('/') else ""
        }
        if (raw.contains("backblazeb2.com/file/", ignoreCase = true)) {
            val afterFile = raw.substringAfter("/file/", "").substringBefore('?')
            val slash = afterFile.indexOf('/')
            if (slash >= 0) {
                val key = afterFile.substring(slash + 1)
                return runCatching { URLDecoder.decode(key, "UTF-8") }.getOrDefault(key).trimStart('/')
            }
        }
        if (raw.contains("workers.dev/", ignoreCase = true)) {
            val afterHost = raw.substringAfter("workers.dev/", "").substringBefore('?')
            return runCatching { URLDecoder.decode(afterHost, "UTF-8") }.getOrDefault(afterHost).trimStart('/')
        }
        return raw.substringBefore('?').trimStart('/')
    }

    private suspend fun signSupabaseEvidencePath(
        config: SupabaseConfig,
        token: String,
        objectPath: String
    ): Result<String> {
        val encodedPath = api.encodeStoragePath(objectPath)
        val payload = JSONObject().apply { put("expiresIn", 3600) }.toString()
        val res = api.requestJson(
            config,
            "POST",
            "/storage/v1/object/sign/compliance-evidence/$encodedPath",
            payload,
            token
        )
        if (!res.isSuccess) {
            return Result.failure(Exception(res.errorMessage ?: "Unable to authorize evidence view."))
        }
        val obj = api.parseJsonObjectSafe(res.body)
        val signedPath = obj.optString("signedURL").ifBlank { obj.optString("signedUrl") }
        if (signedPath.isBlank()) {
            return Result.failure(Exception("No signed URL returned from storage."))
        }
        val fullUrl = if (signedPath.startsWith("http", ignoreCase = true)) {
            signedPath
        } else {
            val base = config.url.trimEnd('/')
            if (signedPath.startsWith("/storage/v1/")) "$base$signedPath"
            else if (signedPath.startsWith("/")) "$base/storage/v1$signedPath"
            else "$base/storage/v1/$signedPath"
        }
        return Result.success(fullUrl)
    }

    private fun resolveUriDisplayName(uri: Uri): String? {
        return try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { c ->
                    if (c.moveToFirst()) {
                        val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (idx >= 0) c.getString(idx) else null
                    } else null
                } ?: uri.lastPathSegment
        } catch (_: Exception) {
            uri.lastPathSegment
        }
    }

    fun generateReportNumber(): String {
        val year = AcademicWeekEngine.todayIso().take(4)
        val seq = (1000..9999).random()
        val hex = UUID.randomUUID().toString().replace("-", "").take(6).uppercase(Locale.US)
        return "JCB-$year-$seq-$hex"
    }
}
