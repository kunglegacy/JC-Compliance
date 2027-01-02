package com.example.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.data.model.AccentPalette
import com.example.data.model.ComplianceCheck
import com.example.data.model.ComplianceDivision
import com.example.data.model.LockPolicy
import com.example.data.model.SupabaseConfig
import com.example.data.model.ThemePreference
import com.example.data.model.UserRole
import com.example.data.model.UserSession
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "jcbest_prefs")

data class AppPreferencesState(
    val supabaseConfig: SupabaseConfig,
    val session: UserSession?,
    val themePreference: ThemePreference = ThemePreference.DARK,
    val accentPalette: AccentPalette = AccentPalette.SOLAR,
    val autoFillEnabled: Boolean = true,
    val avatarUri: String = "",
    val customDisplayName: String = "",
    val deviceSetupCompleted: Boolean = false,
    val lockPolicy: LockPolicy = LockPolicy.HOURS_24,
    val biometricsEnabled: Boolean = false,
    val biometricsUserEmail: String = "",
    val lastActiveMillis: Long = 0L,
    val isManuallyLocked: Boolean = false,
    val customChecks: List<ComplianceCheck> = emptyList()
)

class SecurePreferences(private val context: Context) {

    companion object {
        const val DEFAULT_PROJECT_SUPABASE_URL = "https://fprxrgddvzjvfwvhmfee.supabase.co"
        const val DEFAULT_PROJECT_PUBLISHABLE_KEY = "sb_publishable_C_9-6ttg6OwOiKdSz5mi0w_4XgRLBqw"
    }

    private object Keys {
        val SUPABASE_URL = stringPreferencesKey("supabase_url")
        val SUPABASE_ANON_KEY = stringPreferencesKey("supabase_anon_key")
        val WEB_APP_URL = stringPreferencesKey("web_app_url")
        val DEVICE_ID = stringPreferencesKey("device_id")

        val ACCESS_TOKEN = stringPreferencesKey("access_token")
        val REFRESH_TOKEN = stringPreferencesKey("refresh_token")
        val USER_ID = stringPreferencesKey("user_id")
        val USER_EMAIL = stringPreferencesKey("user_email")
        val DISPLAY_NAME = stringPreferencesKey("display_name")
        val STAFF_NUMBER = stringPreferencesKey("staff_number")
        val USER_ROLE = stringPreferencesKey("user_role")
        val USER_STATUS = stringPreferencesKey("user_status")
        val USER_VERIFIED = booleanPreferencesKey("user_verified")
        val USER_OWNER = booleanPreferencesKey("user_owner")
        val USER_AVATAR_URL = stringPreferencesKey("user_avatar_url")

        val THEME_PREF = stringPreferencesKey("theme_pref")
        val ACCENT_PALETTE = stringPreferencesKey("accent_palette")
        val AUTOFILL_ENABLED = booleanPreferencesKey("autofill_enabled")
        val AVATAR_URI = stringPreferencesKey("avatar_uri")
        val CUSTOM_DISPLAY_NAME = stringPreferencesKey("custom_display_name")

        val SETUP_COMPLETED_PREFIX = "setup_completed_"
        val LOCK_POLICY_PREFIX = "lock_policy_"
        val BIOMETRICS_ENABLED = booleanPreferencesKey("biometrics_enabled")
        val BIOMETRICS_EMAIL = stringPreferencesKey("biometrics_email")
        val LAST_ACTIVE_MILLIS = longPreferencesKey("last_active_millis")
        val MANUALLY_LOCKED = booleanPreferencesKey("manually_locked")
        val CUSTOM_CHECKS_JSON = stringPreferencesKey("custom_checks_json")
        val OTP_HISTORY_JSON = stringPreferencesKey("otp_history_json")
    }

    val state: Flow<AppPreferencesState> = context.dataStore.data.map { prefs ->
        val buildUrl = readBuildConfig("VITE_SUPABASE_URL")
            .takeIf { SupabaseConfig.isRealUrl(it) }
            ?: readBuildConfig("SUPABASE_URL").takeIf { SupabaseConfig.isRealUrl(it) }
            ?: DEFAULT_PROJECT_SUPABASE_URL

        val buildKey = readBuildConfig("VITE_SUPABASE_PUBLISHABLE_KEY")
            .takeIf { SupabaseConfig.isRealKey(it) }
            ?: readBuildConfig("SUPABASE_PUBLISHABLE_KEY").takeIf { SupabaseConfig.isRealKey(it) }
            ?: DEFAULT_PROJECT_PUBLISHABLE_KEY

        val buildWebUrl = readBuildConfig("WEB_APP_URL").trim()

        val storedUrl = prefs[Keys.SUPABASE_URL].orEmpty().takeIf { SupabaseConfig.isRealUrl(it) }
        val storedKey = prefs[Keys.SUPABASE_ANON_KEY].orEmpty().takeIf { SupabaseConfig.isRealKey(it) }
        val storedWebUrl = prefs[Keys.WEB_APP_URL].orEmpty().trim()

        val effectiveUrl = (storedUrl ?: buildUrl).trim().trimEnd('/')
        val effectiveKey = (storedKey ?: buildKey).trim()
        val effectiveWebUrl = storedWebUrl.ifBlank { buildWebUrl }.trim().trimEnd('/')

        val userId = prefs[Keys.USER_ID].orEmpty()
        val email = prefs[Keys.USER_EMAIL].orEmpty()
        val access = prefs[Keys.ACCESS_TOKEN].orEmpty()
        val refresh = prefs[Keys.REFRESH_TOKEN].orEmpty()
        val cloudAvatar = prefs[Keys.USER_AVATAR_URL].orEmpty()

        val session = if (userId.isNotBlank() && access.isNotBlank()) {
            UserSession(
                userId = userId,
                email = email,
                accessToken = access,
                refreshToken = refresh,
                displayName = prefs[Keys.DISPLAY_NAME].orEmpty(),
                staffNumber = prefs[Keys.STAFF_NUMBER].orEmpty(),
                role = UserRole.fromKey(prefs[Keys.USER_ROLE]),
                status = prefs[Keys.USER_STATUS] ?: "active",
                isVerified = prefs[Keys.USER_VERIFIED] ?: true,
                isOwner = prefs[Keys.USER_OWNER] ?: false,
                avatarUrl = cloudAvatar
            )
        } else null

        val setupKey = booleanPreferencesKey("${Keys.SETUP_COMPLETED_PREFIX}$userId")
        val policyKey = stringPreferencesKey("${Keys.LOCK_POLICY_PREFIX}$userId")
        val localAvatar = prefs[Keys.AVATAR_URI].orEmpty()
        val resolvedAvatar = when {
            localAvatar.startsWith("http", ignoreCase = true) ||
                localAvatar.startsWith("content://", ignoreCase = true) ||
                localAvatar.startsWith("file://", ignoreCase = true) -> localAvatar
            cloudAvatar.startsWith("http", ignoreCase = true) -> cloudAvatar
            else -> ""
        }

        AppPreferencesState(
            supabaseConfig = SupabaseConfig(effectiveUrl, effectiveKey, effectiveWebUrl),
            session = session,
            themePreference = if (prefs[Keys.THEME_PREF].isNullOrBlank()) ThemePreference.DARK else ThemePreference.fromKey(prefs[Keys.THEME_PREF]),
            accentPalette = if (prefs[Keys.ACCENT_PALETTE].isNullOrBlank()) AccentPalette.SOLAR else AccentPalette.fromKey(prefs[Keys.ACCENT_PALETTE]),
            autoFillEnabled = prefs[Keys.AUTOFILL_ENABLED] ?: true,
            avatarUri = resolvedAvatar,
            customDisplayName = prefs[Keys.CUSTOM_DISPLAY_NAME].orEmpty(),
            deviceSetupCompleted = if (userId.isNotBlank()) (prefs[setupKey] ?: false) else false,
            lockPolicy = LockPolicy.fromKey(if (userId.isNotBlank()) prefs[policyKey] else null),
            biometricsEnabled = prefs[Keys.BIOMETRICS_ENABLED] ?: false,
            biometricsUserEmail = prefs[Keys.BIOMETRICS_EMAIL].orEmpty(),
            lastActiveMillis = prefs[Keys.LAST_ACTIVE_MILLIS] ?: 0L,
            isManuallyLocked = prefs[Keys.MANUALLY_LOCKED] ?: false,
            customChecks = parseCustomChecks(prefs[Keys.CUSTOM_CHECKS_JSON].orEmpty())
        )
    }

    suspend fun getOrCreateDeviceId(): String {
        val current = context.dataStore.data.first()[Keys.DEVICE_ID]
        if (!current.isNullOrBlank()) return current
        val created = "and-${UUID.randomUUID().toString().take(12)}"
        context.dataStore.edit { it[Keys.DEVICE_ID] = created }
        return created
    }

    suspend fun saveSupabaseConfig(url: String, anonKey: String, webAppUrl: String? = null) {
        context.dataStore.edit {
            it[Keys.SUPABASE_URL] = url.trim().trimEnd('/')
            it[Keys.SUPABASE_ANON_KEY] = anonKey.trim()
            if (webAppUrl != null) {
                it[Keys.WEB_APP_URL] = webAppUrl.trim().trimEnd('/')
            }
        }
    }

    suspend fun saveWebAppUrl(webAppUrl: String) {
        context.dataStore.edit {
            it[Keys.WEB_APP_URL] = webAppUrl.trim().trimEnd('/')
        }
    }

    suspend fun saveSession(session: UserSession) {
        context.dataStore.edit {
            it[Keys.USER_ID] = session.userId
            it[Keys.USER_EMAIL] = session.email
            it[Keys.ACCESS_TOKEN] = session.accessToken
            it[Keys.REFRESH_TOKEN] = session.refreshToken
            it[Keys.DISPLAY_NAME] = session.displayName
            it[Keys.STAFF_NUMBER] = session.staffNumber
            it[Keys.USER_ROLE] = session.role.key
            it[Keys.USER_STATUS] = session.status
            it[Keys.USER_VERIFIED] = session.isVerified
            it[Keys.USER_OWNER] = session.isOwner
            if (session.avatarUrl.isNotBlank()) {
                it[Keys.USER_AVATAR_URL] = session.avatarUrl
            }
            it[Keys.LAST_ACTIVE_MILLIS] = System.currentTimeMillis()
            it[Keys.MANUALLY_LOCKED] = false
        }
    }

    suspend fun clearSession() {
        context.dataStore.edit {
            it.remove(Keys.ACCESS_TOKEN)
            it.remove(Keys.REFRESH_TOKEN)
            it.remove(Keys.USER_ID)
            it.remove(Keys.USER_EMAIL)
            it.remove(Keys.DISPLAY_NAME)
            it.remove(Keys.STAFF_NUMBER)
            it.remove(Keys.USER_ROLE)
            it.remove(Keys.USER_STATUS)
            it.remove(Keys.USER_VERIFIED)
            it.remove(Keys.USER_OWNER)
            it.remove(Keys.USER_AVATAR_URL)
            it[Keys.MANUALLY_LOCKED] = false
        }
    }

    suspend fun saveThemePreference(pref: ThemePreference) {
        context.dataStore.edit { it[Keys.THEME_PREF] = pref.key }
    }

    suspend fun saveAccentPalette(palette: AccentPalette) {
        context.dataStore.edit { it[Keys.ACCENT_PALETTE] = palette.key }
    }

    suspend fun saveAutoFillEnabled(enabled: Boolean) {
        context.dataStore.edit { it[Keys.AUTOFILL_ENABLED] = enabled }
    }

    suspend fun saveProfileCustomization(displayName: String?, avatarUri: String?) {
        context.dataStore.edit {
            if (displayName != null) it[Keys.CUSTOM_DISPLAY_NAME] = displayName.trim()
            if (avatarUri != null) {
                it[Keys.AVATAR_URI] = avatarUri
                if (avatarUri.startsWith("http") || avatarUri.startsWith("/api/") || avatarUri.startsWith("avatars/")) {
                    it[Keys.USER_AVATAR_URL] = avatarUri
                }
            }
        }
    }

    suspend fun completeDeviceSetup(
        userId: String,
        lockPolicy: LockPolicy,
        biometricsEnabled: Boolean,
        biometricsEmail: String
    ) {
        context.dataStore.edit {
            it[booleanPreferencesKey("${Keys.SETUP_COMPLETED_PREFIX}$userId")] = true
            it[stringPreferencesKey("${Keys.LOCK_POLICY_PREFIX}$userId")] = lockPolicy.key
            it[Keys.BIOMETRICS_ENABLED] = biometricsEnabled
            if (biometricsEnabled && biometricsEmail.isNotBlank()) {
                it[Keys.BIOMETRICS_EMAIL] = biometricsEmail
            }
            it[Keys.LAST_ACTIVE_MILLIS] = System.currentTimeMillis()
            it[Keys.MANUALLY_LOCKED] = false
        }
    }

    suspend fun updateLockPolicy(userId: String, lockPolicy: LockPolicy) {
        context.dataStore.edit {
            it[stringPreferencesKey("${Keys.LOCK_POLICY_PREFIX}$userId")] = lockPolicy.key
        }
    }

    suspend fun updateBiometrics(enabled: Boolean, userEmail: String) {
        context.dataStore.edit {
            it[Keys.BIOMETRICS_ENABLED] = enabled
            if (enabled && userEmail.isNotBlank()) {
                it[Keys.BIOMETRICS_EMAIL] = userEmail
            } else if (!enabled) {
                it.remove(Keys.BIOMETRICS_EMAIL)
            }
        }
    }

    suspend fun touchLastActive() {
        context.dataStore.edit {
            it[Keys.LAST_ACTIVE_MILLIS] = System.currentTimeMillis()
            it[Keys.MANUALLY_LOCKED] = false
        }
    }

    suspend fun setManuallyLocked(locked: Boolean) {
        context.dataStore.edit { it[Keys.MANUALLY_LOCKED] = locked }
    }

    suspend fun addCustomCheck(check: ComplianceCheck) {
        val current = state.first().customChecks.toMutableList()
        if (current.none { it.id == check.id || it.name.equals(check.name, ignoreCase = true) }) {
            current.add(check)
        }
        val arr = JSONArray()
        current.forEach { c ->
            arr.put(JSONObject().apply {
                put("id", c.id)
                put("name", c.name)
                put("category", c.category)
                put("division", c.division.dbValue)
                put("subSection", c.subSection)
            })
        }
        context.dataStore.edit { it[Keys.CUSTOM_CHECKS_JSON] = arr.toString() }
    }

    suspend fun checkAndLogLocalOtpSend(email: String, deviceId: String): Result<Unit> {
        val cleanEmail = email.trim().lowercase()
        val nowMs = System.currentTimeMillis()
        val windowMs = 24L * 60L * 60L * 1000L
        val maxSends = 3

        val raw = context.dataStore.data.first()[Keys.OTP_HISTORY_JSON].orEmpty()
        val root = try {
            if (raw.isBlank()) JSONObject() else JSONObject(raw)
        } catch (_: Exception) {
            JSONObject()
        }

        fun prune(key: String): MutableList<Long> {
            val arr = root.optJSONArray(key) ?: return mutableListOf()
            val out = mutableListOf<Long>()
            for (i in 0 until arr.length()) {
                val ts = arr.optLong(i, 0L)
                if (ts > 0L && nowMs - ts < windowMs) out.add(ts)
            }
            out.sort()
            return out
        }

        val emailKey = "email:$cleanEmail"
        val deviceKey = "device:$deviceId"
        val emailTimes = prune(emailKey)
        val deviceTimes = prune(deviceKey)

        if (emailTimes.size >= maxSends) {
            val remainHrs = kotlin.math.ceil((windowMs - (nowMs - emailTimes.first())) / 3600000.0)
                .toInt().coerceIn(1, 24)
            val hrLabel = if (remainHrs == 1) "1 hour" else "$remainHrs hours"
            return Result.failure(
                Exception("You have reached the daily code limit (3 per 24 hours) for $cleanEmail. Please try again in $hrLabel.")
            )
        }
        if (deviceTimes.size >= maxSends) {
            val remainHrs = kotlin.math.ceil((windowMs - (nowMs - deviceTimes.first())) / 3600000.0)
                .toInt().coerceIn(1, 24)
            val hrLabel = if (remainHrs == 1) "1 hour" else "$remainHrs hours"
            return Result.failure(
                Exception("You have reached the daily code limit (3 per 24 hours) on this browser/device. Please try again in $hrLabel.")
            )
        }

        emailTimes.add(nowMs)
        deviceTimes.add(nowMs)
        root.put(emailKey, JSONArray(emailTimes))
        root.put(deviceKey, JSONArray(deviceTimes))
        context.dataStore.edit { it[Keys.OTP_HISTORY_JSON] = root.toString() }
        return Result.success(Unit)
    }

    private fun parseCustomChecks(raw: String): List<ComplianceCheck> {
        if (raw.isBlank()) return emptyList()
        return try {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val div = ComplianceDivision.fromAny(obj.optString("division")) ?: ComplianceDivision.ACADEMIC
                    add(
                        ComplianceCheck(
                            id = obj.optString("id"),
                            name = obj.optString("name"),
                            category = obj.optString("category"),
                            division = div,
                            subSection = obj.optString("subSection"),
                            isCustom = true
                        )
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun readBuildConfig(fieldName: String): String {
        return try {
            val clazz = Class.forName("com.example.BuildConfig")
            val field = clazz.getField(fieldName)
            (field.get(null) as? String).orEmpty()
        } catch (_: Exception) {
            ""
        }
    }
}
