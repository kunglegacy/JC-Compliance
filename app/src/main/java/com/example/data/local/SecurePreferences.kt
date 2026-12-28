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
    val customChecks: List<ComplianceCheck> = emptyList(),
    val rememberedEmail: String = "",
    val rememberedDisplayName: String = "",
    val rememberedAvatarUri: String = ""
)

class SecurePreferences(private val context: Context) {

    private object Keys {
        val SUPABASE_URL = stringPreferencesKey("supabase_url")
        val SUPABASE_ANON_KEY = stringPreferencesKey("supabase_anon_key")
        val API_BASE_URL = stringPreferencesKey("api_base_url")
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

        val REMEMBERED_EMAIL = stringPreferencesKey("remembered_email")
        val REMEMBERED_DISPLAY_NAME = stringPreferencesKey("remembered_display_name")
        val REMEMBERED_AVATAR_URI = stringPreferencesKey("remembered_avatar_uri")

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
        val LAST_REPORT_DATE_PREFIX = "last_report_date_"
        val FIRST_ACTIVITY_DATE_PREFIX = "first_activity_date_"
    }

    private val vault = EncryptedAuthStore(context)

    fun isAppLockedSync(): Boolean = vault.isAppLockedSync()

    fun setAppLockedSync(locked: Boolean) = vault.setAppLockedSync(locked)

    fun saveBiometricCredential(email: String, password: String) = vault.saveBiometricCredential(email, password)

    fun hasBiometricCredentialFor(email: String): Boolean = vault.hasBiometricCredentialFor(email)

    fun decryptBiometricCredential(email: String): String? = vault.decryptBiometricCredential(email)

    fun clearBiometricCredential() = vault.clearBiometricCredential()

    private fun isValidNonPlaceholder(value: String): Boolean {
        val v = value.trim()
        return v.isNotBlank() &&
            !v.contains("your-project-id", ignoreCase = true) &&
            !v.contains("your_key_here", ignoreCase = true) &&
            !v.contains("your-anon", ignoreCase = true) &&
            !v.contains("your-web-backend", ignoreCase = true) &&
            !v.contains("example.com", ignoreCase = true) &&
            !v.contains("placeholder", ignoreCase = true)
    }

    private fun firstValid(vararg candidates: String): String =
        candidates.firstOrNull { isValidNonPlaceholder(it) }?.trim()?.trim('"', '\'').orEmpty()

    val state: Flow<AppPreferencesState> = context.dataStore.data.map { prefs ->
        val envUrl = (System.getenv("SUPABASE_URL") ?: System.getenv("VITE_SUPABASE_URL")).orEmpty()
        val envKey = (System.getenv("SUPABASE_PUBLISHABLE_KEY")
            ?: System.getenv("VITE_SUPABASE_PUBLISHABLE_KEY")
            ?: System.getenv("SUPABASE_ANON_KEY")
            ?: System.getenv("SUPABASE_KEY")).orEmpty()
        val envApiBase = (System.getenv("API_BASE_URL")
            ?: System.getenv("EXPO_PUBLIC_API_BASE_URL")
            ?: System.getenv("VITE_API_BASE_URL")
            ?: System.getenv("NEXT_PUBLIC_API_BASE_URL")
            ?: System.getenv("WEB_APP_URL")).orEmpty()

        val buildUrl = firstValid(
            readBuildConfig("CI_SUPABASE_URL"),
            readBuildConfig("VITE_SUPABASE_URL"),
            readBuildConfig("SUPABASE_URL"),
            envUrl
        )
        val buildKey = firstValid(
            readBuildConfig("CI_SUPABASE_KEY"),
            readBuildConfig("VITE_SUPABASE_PUBLISHABLE_KEY"),
            readBuildConfig("SUPABASE_PUBLISHABLE_KEY"),
            readBuildConfig("SUPABASE_ANON_KEY"),
            envKey
        )
        val buildApiBase = firstValid(
            readBuildConfig("CI_API_BASE_URL"),
            readBuildConfig("API_BASE_URL"),
            readBuildConfig("EXPO_PUBLIC_API_BASE_URL"),
            readBuildConfig("VITE_API_BASE_URL"),
            readBuildConfig("NEXT_PUBLIC_API_BASE_URL"),
            readBuildConfig("WEB_APP_URL"),
            envApiBase
        )

        val storedUrl = prefs[Keys.SUPABASE_URL].orEmpty()
        val storedKey = prefs[Keys.SUPABASE_ANON_KEY].orEmpty()
        val storedApiBase = prefs[Keys.API_BASE_URL].orEmpty()
        val effectiveUrl = SupabaseConfig.normalizeOriginUrl(firstValid(storedUrl, buildUrl))
        val effectiveKey = firstValid(storedKey, buildKey)
        val effectiveApiBase = SupabaseConfig.normalizeOriginUrl(firstValid(storedApiBase, buildApiBase))

        val userId = prefs[Keys.USER_ID].orEmpty()
        val email = prefs[Keys.USER_EMAIL].orEmpty()
        val access = prefs[Keys.ACCESS_TOKEN].orEmpty()
        val refresh = prefs[Keys.REFRESH_TOKEN].orEmpty()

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
                avatarUrl = prefs[Keys.AVATAR_URI].orEmpty()
            )
        } else null

        val setupKey = booleanPreferencesKey("${Keys.SETUP_COMPLETED_PREFIX}$userId")
        val policyKey = stringPreferencesKey("${Keys.LOCK_POLICY_PREFIX}$userId")
        val persistedManualLock = (prefs[Keys.MANUALLY_LOCKED] ?: false) || vault.isAppLockedSync()

        AppPreferencesState(
            supabaseConfig = SupabaseConfig(effectiveUrl, effectiveKey, effectiveApiBase),
            session = session,
            themePreference = if (prefs[Keys.THEME_PREF].isNullOrBlank()) ThemePreference.DARK else ThemePreference.fromKey(prefs[Keys.THEME_PREF]),
            accentPalette = if (prefs[Keys.ACCENT_PALETTE].isNullOrBlank()) AccentPalette.SOLAR else AccentPalette.fromKey(prefs[Keys.ACCENT_PALETTE]),
            autoFillEnabled = prefs[Keys.AUTOFILL_ENABLED] ?: true,
            avatarUri = prefs[Keys.AVATAR_URI].orEmpty(),
            customDisplayName = prefs[Keys.CUSTOM_DISPLAY_NAME].orEmpty(),
            deviceSetupCompleted = if (userId.isNotBlank()) (prefs[setupKey] ?: false) else false,
            lockPolicy = LockPolicy.fromKey(if (userId.isNotBlank()) prefs[policyKey] else null),
            biometricsEnabled = prefs[Keys.BIOMETRICS_ENABLED] ?: false,
            biometricsUserEmail = prefs[Keys.BIOMETRICS_EMAIL].orEmpty(),
            lastActiveMillis = prefs[Keys.LAST_ACTIVE_MILLIS] ?: 0L,
            isManuallyLocked = persistedManualLock,
            customChecks = parseCustomChecks(prefs[Keys.CUSTOM_CHECKS_JSON].orEmpty()),
            rememberedEmail = prefs[Keys.REMEMBERED_EMAIL] ?: prefs[Keys.USER_EMAIL].orEmpty(),
            rememberedDisplayName = prefs[Keys.REMEMBERED_DISPLAY_NAME] ?: prefs[Keys.DISPLAY_NAME].orEmpty(),
            rememberedAvatarUri = prefs[Keys.REMEMBERED_AVATAR_URI] ?: prefs[Keys.AVATAR_URI].orEmpty()
        )
    }

    suspend fun getOrCreateDeviceId(): String {
        val current = context.dataStore.data.first()[Keys.DEVICE_ID]
        if (!current.isNullOrBlank()) return current
        val created = "and-${UUID.randomUUID().toString().take(12)}"
        context.dataStore.edit { it[Keys.DEVICE_ID] = created }
        return created
    }

    suspend fun saveSupabaseConfig(url: String, anonKey: String, apiBaseUrl: String = "") {
        context.dataStore.edit {
            val cleanUrl = SupabaseConfig.normalizeOriginUrl(url).ifBlank { url.trim().trimEnd('/') }
            it[Keys.SUPABASE_URL] = cleanUrl
            it[Keys.SUPABASE_ANON_KEY] = anonKey.trim().trim('"', '\'')
            val cleanApiBase = SupabaseConfig.normalizeOriginUrl(apiBaseUrl)
            if (isValidNonPlaceholder(cleanApiBase)) {
                it[Keys.API_BASE_URL] = cleanApiBase
            } else if (apiBaseUrl.isBlank()) {
                it.remove(Keys.API_BASE_URL)
            }
        }
    }

    suspend fun saveSession(session: UserSession) {
        vault.setAppLockedSync(false)
        val current = context.dataStore.data.first()
        val prevRemembered = current[Keys.REMEMBERED_EMAIL].orEmpty()
        val switchedAccount = prevRemembered.isNotBlank() && !prevRemembered.equals(session.email, ignoreCase = true)
        if (switchedAccount) {
            vault.clearBiometricCredential()
        }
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
            it[Keys.LAST_ACTIVE_MILLIS] = System.currentTimeMillis()
            it[Keys.MANUALLY_LOCKED] = false

            if (switchedAccount) {
                // Another account signed in: wipe previous user's remembered profile & biometrics and require setup for the new user
                it[Keys.BIOMETRICS_ENABLED] = false
                it.remove(Keys.BIOMETRICS_EMAIL)
                it.remove(Keys.CUSTOM_DISPLAY_NAME)
                it.remove(Keys.AVATAR_URI)
                it.remove(Keys.REMEMBERED_AVATAR_URI)
                it[booleanPreferencesKey("${Keys.SETUP_COMPLETED_PREFIX}${session.userId}")] = false
            }

            // Persist remembered profile & avatar across sign-out for the current device account
            if (session.email.isNotBlank()) it[Keys.REMEMBERED_EMAIL] = session.email
            if (session.displayName.isNotBlank()) it[Keys.REMEMBERED_DISPLAY_NAME] = session.displayName
            val cleanAvatar = session.avatarUrl.trim()
            if (cleanAvatar.isNotBlank()) {
                it[Keys.AVATAR_URI] = cleanAvatar
                it[Keys.REMEMBERED_AVATAR_URI] = cleanAvatar
            } else {
                it.remove(Keys.AVATAR_URI)
                it.remove(Keys.REMEMBERED_AVATAR_URI)
            }
        }
    }

    suspend fun clearSession() {
        vault.setAppLockedSync(false)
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
            it[Keys.MANUALLY_LOCKED] = false
            // Remembered email, display name, avatar, and biometric credentials remain until another account signs in or user taps Switch
        }
    }

    suspend fun clearRememberedAccount() {
        vault.clearBiometricCredential()
        context.dataStore.edit {
            it.remove(Keys.REMEMBERED_EMAIL)
            it.remove(Keys.REMEMBERED_DISPLAY_NAME)
            it.remove(Keys.REMEMBERED_AVATAR_URI)
            it.remove(Keys.AVATAR_URI)
            it.remove(Keys.CUSTOM_DISPLAY_NAME)
            it[Keys.BIOMETRICS_ENABLED] = false
            it.remove(Keys.BIOMETRICS_EMAIL)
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
            if (displayName != null) {
                it[Keys.CUSTOM_DISPLAY_NAME] = displayName.trim()
                it[Keys.REMEMBERED_DISPLAY_NAME] = displayName.trim()
            }
            if (avatarUri != null) {
                val cleanAvatar = avatarUri.trim()
                if (cleanAvatar.isNotBlank()) {
                    it[Keys.AVATAR_URI] = cleanAvatar
                    it[Keys.REMEMBERED_AVATAR_URI] = cleanAvatar
                } else {
                    it.remove(Keys.AVATAR_URI)
                    it.remove(Keys.REMEMBERED_AVATAR_URI)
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
        vault.setAppLockedSync(false)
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
        if (!enabled) {
            vault.clearBiometricCredential()
        }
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
        vault.setAppLockedSync(false)
        context.dataStore.edit {
            it[Keys.LAST_ACTIVE_MILLIS] = System.currentTimeMillis()
            it[Keys.MANUALLY_LOCKED] = false
        }
    }

    suspend fun recordLastActiveTimestamp() {
        context.dataStore.edit {
            it[Keys.LAST_ACTIVE_MILLIS] = System.currentTimeMillis()
        }
    }

    suspend fun setManuallyLocked(locked: Boolean) {
        vault.setAppLockedSync(locked)
        context.dataStore.edit { it[Keys.MANUALLY_LOCKED] = locked }
    }

    suspend fun saveLastSubmittedReportDate(userId: String, dateIso: String) {
        if (userId.isBlank() || !dateIso.matches(Regex("^\\d{4}-\\d{2}-\\d{2}$"))) return
        val key = stringPreferencesKey("${Keys.LAST_REPORT_DATE_PREFIX}$userId")
        context.dataStore.edit { prefs ->
            val current = prefs[key].orEmpty()
            if (current.isBlank() || dateIso >= current) {
                prefs[key] = dateIso
            }
        }
    }

    suspend fun syncReportActivityDates(userId: String, candidateDatesIso: Collection<String>, todayIso: String) {
        if (userId.isBlank()) return
        val lastKey = stringPreferencesKey("${Keys.LAST_REPORT_DATE_PREFIX}$userId")
        val firstKey = stringPreferencesKey("${Keys.FIRST_ACTIVITY_DATE_PREFIX}$userId")
        val maxCandidate = candidateDatesIso
            .map { it.trim().take(10) }
            .filter { it.matches(Regex("^\\d{4}-\\d{2}-\\d{2}$")) }
            .maxOrNull()
        context.dataStore.edit { prefs ->
            if (prefs[firstKey].isNullOrBlank()) {
                prefs[firstKey] = todayIso
            }
            if (!maxCandidate.isNullOrBlank()) {
                val existing = prefs[lastKey].orEmpty()
                if (existing.isBlank() || maxCandidate >= existing) {
                    prefs[lastKey] = maxCandidate
                }
            }
        }
    }

    suspend fun getReportTrackingSnapshot(userId: String, todayIso: String): Pair<String?, String> {
        if (userId.isBlank()) return null to todayIso
        val lastKey = stringPreferencesKey("${Keys.LAST_REPORT_DATE_PREFIX}$userId")
        val firstKey = stringPreferencesKey("${Keys.FIRST_ACTIVITY_DATE_PREFIX}$userId")
        val prefs = context.dataStore.data.first()
        val firstExisting = prefs[firstKey]
        val resolvedFirst = if (!firstExisting.isNullOrBlank()) {
            firstExisting
        } else {
            context.dataStore.edit { it[firstKey] = todayIso }
            todayIso
        }
        val lastDate = prefs[lastKey]?.takeIf { it.matches(Regex("^\\d{4}-\\d{2}-\\d{2}$")) }
        return lastDate to resolvedFirst
    }

    suspend fun addCustomCheck(check: ComplianceCheck) {
        val current = state.first().customChecks.toMutableList()
        if (current.none { it.id == check.id }) {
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
