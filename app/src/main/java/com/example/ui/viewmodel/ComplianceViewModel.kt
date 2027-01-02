package com.example.ui.viewmodel

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.local.AcademicWeekEngine
import com.example.data.local.AppPreferencesState
import com.example.data.local.ComplianceTaxonomy
import com.example.data.local.DraftRepository
import com.example.data.local.SecurePreferences
import com.example.data.model.AccentPalette
import com.example.data.model.AcademicDisciplineGroup
import com.example.data.model.Classroom
import com.example.data.model.ComplianceCheck
import com.example.data.model.ComplianceDivision
import com.example.data.model.ComplianceNotification
import com.example.data.model.ComplianceReport
import com.example.data.model.DirectorateUser
import com.example.data.model.GroupReportMember
import com.example.data.model.LockPolicy
import com.example.data.model.OfflineDraft
import com.example.data.model.ReportResolutionStatus
import com.example.data.model.ReportScope
import com.example.data.model.StaffMember
import com.example.data.model.SubjectItem
import com.example.data.model.SupabaseConfig
import com.example.data.model.SystemSettings
import com.example.data.model.ThemePreference
import com.example.data.model.UserRole
import com.example.data.model.UserSession
import com.example.data.remote.ComplianceRepository
import com.example.data.remote.SecretQuestionInfo
import com.example.domain.DocxReportExporter
import com.example.domain.PdfReportExporter
import com.example.domain.ReportClassifier
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

enum class AuthScreenMode {
    LOGIN,
    PASSWORD_RESET
}

data class ComplianceUiState(
    val isBootstrapping: Boolean = true,
    val isLoading: Boolean = false,
    val isRefreshing: Boolean = false,
    val isOnline: Boolean = true,
    val uploadStage: String = "",
    val uploadProgressPercent: Int = 0,
    val uploadProgressLabel: String = "",
    val authMode: AuthScreenMode = AuthScreenMode.LOGIN,
    val authError: String? = null,
    val feedbackMessage: String? = null,
    val isErrorFeedback: Boolean = false,
    val reports: List<ComplianceReport> = emptyList(),
    val notifications: List<ComplianceNotification> = emptyList(),
    val staffList: List<StaffMember> = emptyList(),
    val academicDisciplineGroups: List<AcademicDisciplineGroup> = listOf(
        AcademicDisciplineGroup("life_sciences", "Life Sciences", orderIndex = 1),
        AcademicDisciplineGroup("physical_sciences", "Physical Sciences", orderIndex = 2),
        AcademicDisciplineGroup("social_sciences", "Social Sciences", orderIndex = 3),
        AcademicDisciplineGroup("languages", "Languages", orderIndex = 4)
    ),
    val resolvedAvatarUrl: String = "",
    val mySecretQuestion: String = "",
    val hasSecretQuestion: Boolean = false,
    val userSecretStatusMap: Map<String, Boolean> = emptyMap(),
    val classes: List<Classroom> = ComplianceTaxonomy.defaultClasses,
    val subjects: List<SubjectItem> = ComplianceTaxonomy.defaultSubjects,
    val serverCustomChecks: List<ComplianceCheck> = emptyList(),
    val directorateUsers: List<DirectorateUser> = emptyList(),
    val systemSettings: SystemSettings = SystemSettings(),
    val selectedTerm: String = "First Term",
    val activeTab: String = "dashboard",
    val selectedReportForDetail: ComplianceReport? = null,
    val showReportForm: Boolean = false,
    val editingReport: ComplianceReport? = null,
    val convertingDraft: OfflineDraft? = null,
    val accountSubScreen: String? = null, // null | "settings" | "change_password" | "password_reset" | "admin"
    val adminSubScreen: String = "hub"    // "hub" | "officer_stats" | "staff_register" | "system_users" | "system_config"
)

class ComplianceViewModel(application: Application) : AndroidViewModel(application) {

    private val prefs = SecurePreferences(application)
    private val draftRepo = DraftRepository(application)
    private val remoteRepo = ComplianceRepository(application)

    val preferencesState: StateFlow<AppPreferencesState> = prefs.state.stateIn(
        viewModelScope,
        SharingStarted.Eagerly,
        AppPreferencesState(
            supabaseConfig = SupabaseConfig(
                SecurePreferences.DEFAULT_PROJECT_SUPABASE_URL,
                SecurePreferences.DEFAULT_PROJECT_PUBLISHABLE_KEY
            ),
            session = null
        )
    )

    val drafts: StateFlow<List<OfflineDraft>> = draftRepo.drafts.stateIn(
        viewModelScope,
        SharingStarted.Eagerly,
        emptyList()
    )

    private val _uiState = MutableStateFlow(ComplianceUiState())
    val uiState: StateFlow<ComplianceUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            val initial = prefs.state.first()
            _uiState.update { it.copy(isBootstrapping = false) }
            if (initial.session != null && initial.supabaseConfig.isConfigured) {
                refreshAllData(silent = true, explicitSession = initial.session, explicitConfig = initial.supabaseConfig)
            }
        }
    }

    fun setOnlineStatus(online: Boolean) {
        val wasOffline = !_uiState.value.isOnline
        _uiState.update { it.copy(isOnline = online) }
        if (online && wasOffline) {
            val state = preferencesState.value
            if (state.session != null && state.supabaseConfig.isConfigured) {
                refreshAllData(silent = true)
            }
        }
    }

    fun clearAuthError() {
        _uiState.update { it.copy(authError = null) }
    }

    fun clearFeedback() {
        _uiState.update { it.copy(feedbackMessage = null, isErrorFeedback = false) }
    }

    fun notifyMessage(message: String, isError: Boolean = false) {
        _uiState.update { it.copy(feedbackMessage = message, isErrorFeedback = isError) }
    }

    fun setAuthMode(mode: AuthScreenMode) {
        _uiState.update { it.copy(authMode = mode, authError = null) }
    }

    fun setActiveTab(tab: String) {
        val safeTab = if (tab == "analytics") "dashboard" else tab
        _uiState.update {
            it.copy(
                activeTab = safeTab,
                accountSubScreen = null,
                adminSubScreen = "hub"
            )
        }
    }

    fun setAccountSubScreen(screen: String?) {
        _uiState.update { it.copy(accountSubScreen = screen, adminSubScreen = "hub") }
    }

    fun setAdminSubScreen(screen: String) {
        _uiState.update { it.copy(adminSubScreen = screen) }
    }

    fun setSelectedTerm(term: String) {
        val safeTerm = if (term in listOf("First Term", "Second Term", "Third Term")) term else _uiState.value.systemSettings.activeTerm
        _uiState.update { it.copy(selectedTerm = safeTerm) }
    }

    fun openReportDetail(report: ComplianceReport?) {
        _uiState.update { it.copy(selectedReportForDetail = report) }
    }

    fun openNewReportForm(draft: OfflineDraft? = null) {
        _uiState.update {
            it.copy(
                showReportForm = true,
                editingReport = null,
                convertingDraft = draft
            )
        }
    }

    fun openEditReportForm(report: ComplianceReport) {
        _uiState.update {
            it.copy(
                selectedReportForDetail = null,
                showReportForm = true,
                editingReport = report,
                convertingDraft = null
            )
        }
    }

    fun closeReportForm() {
        _uiState.update {
            it.copy(showReportForm = false, editingReport = null, convertingDraft = null)
        }
    }

    fun saveSupabaseConfig(url: String, anonKey: String, webAppUrl: String = "") {
        viewModelScope.launch {
            prefs.saveSupabaseConfig(url, anonKey, webAppUrl)
            notifyMessage("Compliance cloud connection saved.")
            if (preferencesState.value.session != null) {
                refreshAllData(silent = true)
            }
        }
    }

    // ---------------------------------------------------------------------
    // AUTH & PASSWORD
    // ---------------------------------------------------------------------
    fun signIn(email: String, password: String) {
        val cleanEmail = email.trim()
        if (cleanEmail.isBlank() || password.isBlank()) {
            _uiState.update { it.copy(authError = "Please enter both institutional email and password.") }
            return
        }
        val config = preferencesState.value.supabaseConfig
        if (!config.isConfigured) {
            _uiState.update { it.copy(authError = "Institutional backend connection is not configured.") }
            return
        }

        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, authError = null) }
            val result = remoteRepo.signIn(config, cleanEmail, password)
            result.onSuccess { session ->
                prefs.saveSession(session)
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        authError = null,
                        authMode = AuthScreenMode.LOGIN,
                        activeTab = "dashboard",
                        accountSubScreen = null
                    )
                }
                refreshAllData(silent = false, explicitSession = session, explicitConfig = config)
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        authError = err.message ?: "Sign in failed. Please verify your credentials."
                    )
                }
            }
        }
    }

    fun sendPasswordResetEmail(email: String, onSuccess: () -> Unit = {}) {
        val cleanEmail = email.trim()
        if (cleanEmail.isBlank() || !cleanEmail.contains("@")) {
            notifyMessage("Please enter a valid institutional email address.", isError = true)
            return
        }
        val config = preferencesState.value.supabaseConfig
        if (!config.isConfigured) {
            notifyMessage("Supabase connection is not configured.", isError = true)
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
            remoteRepo.sendPasswordResetEmail(config, cleanEmail)
                .onSuccess {
                    _uiState.update { it.copy(isLoading = false) }
                    notifyMessage("Password reset link dispatched to $cleanEmail.")
                    onSuccess()
                }
                .onFailure { err ->
                    _uiState.update { it.copy(isLoading = false) }
                    notifyMessage(err.message ?: "Failed to send reset link.", isError = true)
                }
        }
    }

    fun fetchSecretQuestionForReset(
        email: String,
        onResult: (SecretQuestionInfo?, String?) -> Unit
    ) {
        val cleanEmail = email.trim()
        if (cleanEmail.isBlank() || !cleanEmail.contains("@")) {
            onResult(null, "Enter a valid institutional email address.")
            return
        }
        val config = preferencesState.value.supabaseConfig
        if (!config.isConfigured) {
            onResult(null, "Backend connection is not configured.")
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
            remoteRepo.getSecretQuestionByEmail(config, cleanEmail)
                .onSuccess { info ->
                    _uiState.update { it.copy(isLoading = false) }
                    when {
                        !info.found -> onResult(null, "No account found with this email.")
                        info.status.equals("suspended", true) -> onResult(null, "Account is suspended. Contact an Administrator.")
                        !info.hasQuestion || info.secretQuestion.isBlank() ->
                            onResult(null, "No Appraisal Secret Key is configured for this account yet. Ask an Admin to reset your password.")
                        else -> onResult(info, null)
                    }
                }
                .onFailure { err ->
                    _uiState.update { it.copy(isLoading = false) }
                    onResult(null, err.message ?: "Unable to verify Secret Key.")
                }
        }
    }

    fun resetPasswordWithSecret(
        email: String,
        secretAnswer: String,
        newPassword: String,
        confirmPassword: String,
        onSuccess: () -> Unit
    ) {
        if (secretAnswer.isBlank()) {
            notifyMessage("Enter your secret answer.", isError = true)
            return
        }
        if (newPassword.length < 6) {
            notifyMessage("New password must be at least 6 characters.", isError = true)
            return
        }
        if (newPassword != confirmPassword) {
            notifyMessage("New passwords do not match.", isError = true)
            return
        }
        val config = preferencesState.value.supabaseConfig
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
            remoteRepo.resetPasswordWithSecret(config, email.trim(), secretAnswer.trim(), newPassword)
                .onSuccess {
                    _uiState.update { it.copy(isLoading = false) }
                    notifyMessage("Password reset with your Appraisal Secret Key.")
                    onSuccess()
                }
                .onFailure { err ->
                    _uiState.update { it.copy(isLoading = false) }
                    notifyMessage(err.message ?: "Failed to reset password.", isError = true)
                }
        }
    }

    private suspend fun enforceOtpRateLimit(config: SupabaseConfig, email: String, purpose: String): Result<Unit> {
        val deviceId = prefs.getOrCreateDeviceId()
        val remoteCheck = remoteRepo.checkAndLogOtpSendRemote(config, email, deviceId, purpose)
        if (remoteCheck.isFailure) return remoteCheck
        return prefs.checkAndLogLocalOtpSend(email, deviceId)
    }

    fun sendPasswordResetOtp(
        email: String,
        onResult: (Boolean, String?) -> Unit
    ) {
        val cleanEmail = email.trim()
        if (cleanEmail.isBlank() || !cleanEmail.contains("@")) {
            onResult(false, "Enter a valid institutional email address.")
            return
        }
        val config = preferencesState.value.supabaseConfig
        if (!config.isConfigured) {
            onResult(false, "Backend connection is not configured.")
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
            val limit = enforceOtpRateLimit(config, cleanEmail, "password_reset")
            if (limit.isFailure) {
                _uiState.update { it.copy(isLoading = false) }
                onResult(false, limit.exceptionOrNull()?.message)
                return@launch
            }
            remoteRepo.sendPasswordResetEmail(config, cleanEmail)
                .onSuccess {
                    _uiState.update { it.copy(isLoading = false) }
                    onResult(true, null)
                }
                .onFailure { err ->
                    _uiState.update { it.copy(isLoading = false) }
                    onResult(false, err.message ?: "Failed to send reset code.")
                }
        }
    }

    fun verifyRecoveryOtpAndResetPassword(
        email: String,
        code: String,
        newPassword: String,
        confirmPassword: String,
        onResult: (Boolean, String?) -> Unit
    ) {
        val cleanCode = code.filter { it.isDigit() }
        if (cleanCode.length < 6) {
            onResult(false, "Enter the 8-digit verification code from your email.")
            return
        }
        if (newPassword.length < 6) {
            onResult(false, "Password must be at least 6 characters.")
            return
        }
        if (newPassword != confirmPassword) {
            onResult(false, "Passwords do not match.")
            return
        }
        val config = preferencesState.value.supabaseConfig
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
            val verifyRes = remoteRepo.verifyEmailOtpToken(config, email.trim(), cleanCode, preferredType = "recovery")
            if (verifyRes.isFailure) {
                _uiState.update { it.copy(isLoading = false) }
                onResult(false, verifyRes.exceptionOrNull()?.message ?: "Invalid or expired verification code.")
                return@launch
            }
            val token = verifyRes.getOrThrow()
            remoteRepo.updatePassword(config, token, newPassword)
                .onSuccess {
                    _uiState.update { it.copy(isLoading = false) }
                    notifyMessage("Password updated successfully.")
                    onResult(true, null)
                }
                .onFailure { err ->
                    _uiState.update { it.copy(isLoading = false) }
                    onResult(false, err.message ?: "Could not update password.")
                }
        }
    }

    fun sendSecretResetEmailOtp(
        onResult: (Boolean, String?) -> Unit
    ) {
        val session = preferencesState.value.session ?: run {
            onResult(false, "Sign in required.")
            return
        }
        val config = preferencesState.value.supabaseConfig
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
            val limit = enforceOtpRateLimit(config, session.email, "secret_code_reset")
            if (limit.isFailure) {
                _uiState.update { it.copy(isLoading = false) }
                onResult(false, limit.exceptionOrNull()?.message)
                return@launch
            }
            remoteRepo.sendEmailOtpForSecretReset(config, session.email)
                .onSuccess {
                    _uiState.update { it.copy(isLoading = false) }
                    onResult(true, null)
                }
                .onFailure { err ->
                    _uiState.update { it.copy(isLoading = false) }
                    onResult(false, err.message ?: "Could not send verification code.")
                }
        }
    }

    fun verifyOtpAndResetSecretQuestion(
        code: String,
        question: String,
        answer: String,
        onSuccess: () -> Unit
    ) {
        val session = preferencesState.value.session ?: return
        val config = preferencesState.value.supabaseConfig
        val cleanCode = code.filter { it.isDigit() }
        if (cleanCode.length < 6) {
            notifyMessage("Enter the 8-digit verification code from your email.", isError = true)
            return
        }
        if (question.trim().length < 5) {
            notifyMessage("Enter a secret question (at least 5 characters).", isError = true)
            return
        }
        if (answer.trim().length < 2) {
            notifyMessage("Enter a secret answer.", isError = true)
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
            val verifyRes = remoteRepo.verifyEmailOtpToken(config, session.email, cleanCode, preferredType = "email")
            if (verifyRes.isFailure) {
                _uiState.update { it.copy(isLoading = false) }
                notifyMessage(verifyRes.exceptionOrNull()?.message ?: "Invalid or expired verification code.", isError = true)
                return@launch
            }
            val token = verifyRes.getOrThrow()
            remoteRepo.setMySecretQuestion(config, token, question, answer, currentPassword = "")
                .onSuccess { savedQ ->
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            hasSecretQuestion = true,
                            mySecretQuestion = savedQ
                        )
                    }
                    notifyMessage("Secret Question & Code updated via Email OTP.")
                    onSuccess()
                }
                .onFailure { err ->
                    _uiState.update { it.copy(isLoading = false) }
                    notifyMessage(err.message ?: "Failed to update Secret Key.", isError = true)
                }
        }
    }

    fun saveMySecretQuestion(
        question: String,
        answer: String,
        currentPassword: String,
        onSuccess: () -> Unit
    ) {
        val session = preferencesState.value.session ?: return
        val config = preferencesState.value.supabaseConfig
        if (question.trim().length < 5) {
            notifyMessage("Enter a secret question (at least 5 characters).", isError = true)
            return
        }
        if (answer.trim().length < 2) {
            notifyMessage("Enter a secret answer.", isError = true)
            return
        }
        if (_uiState.value.hasSecretQuestion && currentPassword.isBlank()) {
            notifyMessage("Enter your current password to update your Secret Key.", isError = true)
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
            val activeSession = ensureFreshSession(config, session)
            remoteRepo.setMySecretQuestion(config, activeSession.accessToken, question, answer, currentPassword)
                .onSuccess { savedQ ->
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            hasSecretQuestion = true,
                            mySecretQuestion = savedQ
                        )
                    }
                    notifyMessage("Secret Key synced across Appraisal & Compliance.")
                    onSuccess()
                }
                .onFailure { err ->
                    _uiState.update { it.copy(isLoading = false) }
                    notifyMessage(err.message ?: "Failed to save Secret Key.", isError = true)
                }
        }
    }

    fun changePasswordWithSecret(
        secretAnswer: String,
        newPassword: String,
        confirmPassword: String,
        onSuccess: () -> Unit
    ) {
        val session = preferencesState.value.session ?: return
        val config = preferencesState.value.supabaseConfig
        if (!_uiState.value.hasSecretQuestion) {
            notifyMessage("Set your Secret Key first before changing password.", isError = true)
            return
        }
        if (secretAnswer.isBlank()) {
            notifyMessage("Enter your secret answer.", isError = true)
            return
        }
        if (newPassword.length < 6) {
            notifyMessage("New password must be at least 6 characters.", isError = true)
            return
        }
        if (newPassword != confirmPassword) {
            notifyMessage("New passwords do not match.", isError = true)
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
            val activeSession = ensureFreshSession(config, session)
            remoteRepo.changePasswordWithSecret(config, activeSession.accessToken, secretAnswer, newPassword)
                .onSuccess {
                    _uiState.update { it.copy(isLoading = false) }
                    notifyMessage("Password updated with your Appraisal Secret Key.")
                    onSuccess()
                }
                .onFailure { err ->
                    _uiState.update { it.copy(isLoading = false) }
                    notifyMessage(err.message ?: "Incorrect secret answer.", isError = true)
                }
        }
    }

    fun adminResetUserSecretKey(user: DirectorateUser) {
        val session = preferencesState.value.session ?: return
        val config = preferencesState.value.supabaseConfig
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
            val activeSession = ensureFreshSession(config, session)
            remoteRepo.adminResetSecretQuestion(config, activeSession.accessToken, user.userId)
                .onSuccess {
                    _uiState.update { current ->
                        current.copy(
                            isLoading = false,
                            userSecretStatusMap = current.userSecretStatusMap + (user.userId to false),
                            hasSecretQuestion = if (user.userId == session.userId) false else current.hasSecretQuestion,
                            mySecretQuestion = if (user.userId == session.userId) "" else current.mySecretQuestion
                        )
                    }
                    notifyMessage("Secret Key reset for ${user.displayName}.")
                }
                .onFailure { err ->
                    _uiState.update { it.copy(isLoading = false) }
                    notifyMessage(err.message ?: "Failed to reset Secret Key.", isError = true)
                }
        }
    }

    fun changePassword(
        currentPassword: String,
        newPassword: String,
        confirmPassword: String,
        onSuccess: () -> Unit
    ) {
        val session = preferencesState.value.session ?: return
        val config = preferencesState.value.supabaseConfig
        if (currentPassword.isBlank()) {
            notifyMessage("Please enter your current password.", isError = true)
            return
        }
        if (newPassword.length < 6) {
            notifyMessage("New password must be at least 6 characters.", isError = true)
            return
        }
        if (newPassword != confirmPassword) {
            notifyMessage("New passwords do not match.", isError = true)
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
            val activeSession = ensureFreshSession(config, session)
            val validCurrent = remoteRepo.verifyPassword(config, activeSession.email, currentPassword)
            if (!validCurrent) {
                _uiState.update { it.copy(isLoading = false) }
                notifyMessage("Current password is incorrect.", isError = true)
                return@launch
            }
            remoteRepo.updatePassword(config, activeSession.accessToken, newPassword)
                .onSuccess {
                    _uiState.update { it.copy(isLoading = false) }
                    notifyMessage("Password updated successfully.")
                    onSuccess()
                }
                .onFailure { err ->
                    _uiState.update { it.copy(isLoading = false) }
                    notifyMessage(err.message ?: "Failed to update password.", isError = true)
                }
        }
    }

    suspend fun verifyPasswordForSecurityAction(password: String): Boolean {
        val session = preferencesState.value.session ?: return false
        val config = preferencesState.value.supabaseConfig
        return remoteRepo.verifyPassword(config, session.email, password)
    }

    fun signOut() {
        viewModelScope.launch {
            val state = preferencesState.value
            val session = state.session
            if (session != null && state.supabaseConfig.isConfigured) {
                remoteRepo.signOut(state.supabaseConfig, session.accessToken)
            }
            prefs.clearSession()
            _uiState.value = ComplianceUiState(isBootstrapping = false)
        }
    }

    // ---------------------------------------------------------------------
    // DEVICE SETUP, LOCK POLICY & BIOMETRICS
    // ---------------------------------------------------------------------
    fun shouldShowAppLock(state: AppPreferencesState): Boolean {
        if (state.session == null || !state.deviceSetupCompleted) return false
        if (state.isManuallyLocked) return true
        return when (state.lockPolicy) {
            LockPolicy.ALWAYS -> state.lastActiveMillis == 0L
            LockPolicy.HOURS_24 -> {
                if (state.lastActiveMillis == 0L) true
                else (System.currentTimeMillis() - state.lastActiveMillis) > 24L * 60L * 60L * 1000L
            }
            LockPolicy.NEVER -> false
        }
    }

    fun completeDeviceSetup(lockPolicy: LockPolicy, enableBiometrics: Boolean) {
        val session = preferencesState.value.session ?: return
        viewModelScope.launch {
            prefs.completeDeviceSetup(
                userId = session.userId,
                lockPolicy = lockPolicy,
                biometricsEnabled = enableBiometrics,
                biometricsEmail = if (enableBiometrics) session.email else ""
            )
            notifyMessage("Device security configuration saved.")
        }
    }

    fun updateLockPolicy(policy: LockPolicy) {
        val userId = preferencesState.value.session?.userId ?: return
        viewModelScope.launch {
            prefs.updateLockPolicy(userId, policy)
            notifyMessage("Lock policy updated to ${policy.title}.")
        }
    }

    fun setBiometricsEnabled(enabled: Boolean) {
        val email = preferencesState.value.session?.email.orEmpty()
        viewModelScope.launch {
            prefs.updateBiometrics(enabled, email)
            notifyMessage(if (enabled) "Biometric unlock enabled." else "Biometric unlock disabled.")
        }
    }

    fun unlockApp() {
        viewModelScope.launch {
            prefs.touchLastActive()
        }
    }

    fun lockAppNow() {
        viewModelScope.launch {
            prefs.setManuallyLocked(true)
        }
    }

    // ---------------------------------------------------------------------
    // APPEARANCE & PROFILE (WITH CLOUD AVATAR SYNC)
    // ---------------------------------------------------------------------
    fun setThemePreference(pref: ThemePreference) {
        viewModelScope.launch { prefs.saveThemePreference(pref) }
    }

    fun setAccentPalette(palette: AccentPalette) {
        viewModelScope.launch { prefs.saveAccentPalette(palette) }
    }

    fun setAutoFillEnabled(enabled: Boolean) {
        viewModelScope.launch { prefs.saveAutoFillEnabled(enabled) }
    }

    fun saveProfileIdentity(displayName: String, avatarUri: String?) {
        val state = preferencesState.value
        val session = state.session
        viewModelScope.launch {
            var displayAvatarForLocal = avatarUri
            var cloudAvatarUrl: String? = null

            if (session != null && state.supabaseConfig.isConfigured && _uiState.value.isOnline) {
                val activeSession = ensureFreshSession(state.supabaseConfig, session)
                if (!avatarUri.isNullOrBlank() &&
                    (avatarUri.startsWith("content://", true) || avatarUri.startsWith("file://", true))
                ) {
                    remoteRepo.uploadAvatarUri(state.supabaseConfig, activeSession, Uri.parse(avatarUri))
                        .onSuccess { uploadedUrl ->
                            cloudAvatarUrl = uploadedUrl
                            remoteRepo.getSignedEvidenceUrl(state.supabaseConfig, activeSession.accessToken, uploadedUrl)
                                .onSuccess { signed -> displayAvatarForLocal = signed }
                        }
                }
                remoteRepo.updateProfileOnServer(
                    config = state.supabaseConfig,
                    session = activeSession,
                    newDisplayName = displayName,
                    newAvatarUrl = cloudAvatarUrl
                )
                prefs.saveSession(
                    activeSession.copy(
                        displayName = displayName.trim().ifBlank { activeSession.displayName },
                        avatarUrl = cloudAvatarUrl ?: activeSession.avatarUrl
                    )
                )
            }

            if (cloudAvatarUrl != null) {
                _uiState.update { it.copy(resolvedAvatarUrl = displayAvatarForLocal ?: it.resolvedAvatarUrl) }
            } else if (!displayAvatarForLocal.isNullOrBlank() &&
                (displayAvatarForLocal!!.startsWith("http", true) ||
                    displayAvatarForLocal!!.startsWith("content://", true) ||
                    displayAvatarForLocal!!.startsWith("file://", true))
            ) {
                _uiState.update { it.copy(resolvedAvatarUrl = displayAvatarForLocal!!) }
            }
            prefs.saveProfileCustomization(displayName, displayAvatarForLocal)
            notifyMessage("Profile identity synced.")
        }
    }

    // ---------------------------------------------------------------------
    // DATA SYNCHRONIZATION & NOTIFICATIONS
    // ---------------------------------------------------------------------
    fun refreshAllData(
        silent: Boolean = false,
        explicitSession: UserSession? = null,
        explicitConfig: SupabaseConfig? = null
    ) {
        viewModelScope.launch {
            val latestPrefs = if (explicitSession == null || explicitConfig == null) prefs.state.first() else preferencesState.value
            val rawSession = explicitSession ?: latestPrefs.session ?: return@launch
            val config = explicitConfig ?: latestPrefs.supabaseConfig
            if (!config.isConfigured) return@launch

            _uiState.update { it.copy(isRefreshing = true, isLoading = !silent) }
            // Only refresh if explicitSession wasn't just created by signIn
            val activeSession = if (explicitSession != null) rawSession else ensureFreshSession(config, rawSession)

            val settingsDeferred = async { remoteRepo.fetchSettings(config, activeSession.accessToken) }
            val reportsDeferred = async { remoteRepo.fetchReports(config, activeSession) }
            val staffDeferred = async { remoteRepo.fetchStaffResult(config, activeSession.accessToken) }
            val groupsDeferred = async { remoteRepo.fetchAcademicDisciplineGroups(config, activeSession.accessToken) }
            val classesDeferred = async { remoteRepo.fetchClasses(config, activeSession.accessToken) }
            val subjectsDeferred = async { remoteRepo.fetchSubjects(config, activeSession.accessToken) }
            val checksDeferred = async { remoteRepo.fetchComplianceChecks(config, activeSession.accessToken) }
            val notifsDeferred = async { remoteRepo.fetchNotifications(config, activeSession) }
            val profileDeferred = async { remoteRepo.fetchCurrentUserProfile(config, activeSession) }
            val usersDeferred = async {
                if (activeSession.role.isAdminOrAbove) remoteRepo.fetchDirectorateUsers(config, activeSession.accessToken)
                else emptyList()
            }
            val secretInfoDeferred = async { remoteRepo.getMySecretQuestion(config, activeSession.accessToken) }
            val syncMapDeferred = async {
                if (activeSession.role.isAdminOrAbove) remoteRepo.fetchUserSyncProfiles(config, activeSession.accessToken, true)
                else Result.success(emptyMap())
            }

            val settings = settingsDeferred.await()
            val reportsRes = reportsDeferred.await()
            val staffRes = staffDeferred.await()
            val groups = groupsDeferred.await()
            val classes = classesDeferred.await()
            val subjects = subjectsDeferred.await()
            val checks = checksDeferred.await()
            val notifs = notifsDeferred.await()
            val profile = profileDeferred.await()
            val users = usersDeferred.await()
            val secretInfoRes = secretInfoDeferred.await()
            val syncMapRes = syncMapDeferred.await()

            // Always resolve cloud avatar (handles private Backblaze B2 keys like avatars/<uid>/avatar_xxx.jpg)
            val rawAvatarCandidate = profile.avatarUrl.ifBlank { activeSession.avatarUrl }.ifBlank { latestPrefs.avatarUri }
            var signedAvatar = _uiState.value.resolvedAvatarUrl
            if (rawAvatarCandidate.isNotBlank()) {
                if (rawAvatarCandidate.startsWith("http", true) ||
                    rawAvatarCandidate.startsWith("content://", true) ||
                    rawAvatarCandidate.startsWith("file://", true)
                ) {
                    signedAvatar = rawAvatarCandidate
                } else {
                    remoteRepo.getSignedEvidenceUrl(config, activeSession.accessToken, rawAvatarCandidate)
                        .onSuccess { url ->
                            signedAvatar = url
                            prefs.saveProfileCustomization(null, url)
                        }
                }
            }

            if (reportsRes.isFailure && !silent) {
                notifyMessage(reportsRes.exceptionOrNull()?.message ?: "Unable to load compliance reports.", isError = true)
            } else if (staffRes.isFailure && !silent) {
                notifyMessage(staffRes.exceptionOrNull()?.message ?: "Unable to load staff roster.", isError = true)
            }

            _uiState.update { current ->
                val fetchedReports = reportsRes.getOrElse { current.reports }
                val fetchedStaff = staffRes.getOrElse { current.staffList }
                val scopedReports = if (activeSession.role.isAdminOrAbove) {
                    fetchedReports
                } else {
                    fetchedReports.filter { it.reportedBy.equals(activeSession.userId, ignoreCase = true) }
                }
                val validTerms = listOf("First Term", "Second Term", "Third Term")
                val effectiveTerm = when {
                    current.reports.isEmpty() && settings.activeTerm in validTerms -> settings.activeTerm
                    current.selectedTerm in validTerms -> current.selectedTerm
                    settings.activeTerm in validTerms -> settings.activeTerm
                    else -> "First Term"
                }
                current.copy(
                    isRefreshing = false,
                    isLoading = false,
                    systemSettings = settings,
                    selectedTerm = effectiveTerm,
                    reports = scopedReports,
                    notifications = notifs,
                    staffList = fetchedStaff,
                    academicDisciplineGroups = groups,
                    resolvedAvatarUrl = signedAvatar,
                    mySecretQuestion = secretInfoRes.getOrNull()?.secretQuestion ?: current.mySecretQuestion,
                    hasSecretQuestion = secretInfoRes.getOrNull()?.hasQuestion ?: current.hasSecretQuestion,
                    userSecretStatusMap = syncMapRes.getOrNull()?.mapValues { it.value.hasSecretQuestion }
                        ?: current.userSecretStatusMap,
                    classes = classes,
                    subjects = subjects,
                    serverCustomChecks = checks,
                    directorateUsers = users
                )
            }
        }
    }

    fun markNotificationRead(notificationId: String) {
        val state = preferencesState.value
        val session = state.session ?: return
        _uiState.update { cur ->
            cur.copy(
                notifications = cur.notifications.map {
                    if (it.id == notificationId) it.copy(isRead = true) else it
                }
            )
        }
        viewModelScope.launch {
            val activeSession = ensureFreshSession(state.supabaseConfig, session)
            remoteRepo.markNotificationRead(state.supabaseConfig, activeSession.accessToken, notificationId)
        }
    }

    fun markAllNotificationsRead() {
        val state = preferencesState.value
        val session = state.session ?: return
        _uiState.update { cur ->
            cur.copy(notifications = cur.notifications.map { it.copy(isRead = true) })
        }
        viewModelScope.launch {
            val activeSession = ensureFreshSession(state.supabaseConfig, session)
            remoteRepo.markAllNotificationsRead(state.supabaseConfig, activeSession)
        }
    }

    private suspend fun ensureFreshSession(config: SupabaseConfig, current: UserSession): UserSession {
        val refreshed = remoteRepo.refreshSession(config, current)
        return refreshed.getOrNull()?.also { prefs.saveSession(it) } ?: current
    }

    // ---------------------------------------------------------------------
    // OFFLINE DRAFTS
    // ---------------------------------------------------------------------
    fun saveOfflineDraftFile(title: String, notes: String, file: File?, mediaType: String, mediaName: String?) {
        viewModelScope.launch {
            draftRepo.saveDraft(title, notes, file, mediaType, mediaName)
            notifyMessage("Saved to Offline Drafts.")
        }
    }

    fun saveOfflineDraftUri(title: String, notes: String, uri: Uri, mediaType: String) {
        viewModelScope.launch {
            draftRepo.saveDraftFromUri(title, notes, uri, mediaType)
            notifyMessage("Captured attachment saved to Offline Drafts.")
        }
    }

    fun saveFormAsOfflineDraft(
        title: String,
        notes: String,
        file: File?,
        uri: Uri?,
        mediaType: String,
        mediaName: String?
    ) {
        viewModelScope.launch {
            if (file != null && file.exists()) {
                draftRepo.saveDraft(title, notes, file, mediaType, mediaName ?: file.name)
            } else if (uri != null) {
                draftRepo.saveDraftFromUri(title, notes, uri, mediaType)
            } else {
                draftRepo.saveDraft(title, notes, null, "none", null)
            }
            closeReportForm()
            notifyMessage("Exception saved to Offline Drafts.")
        }
    }

    fun deleteDraft(draftId: String) {
        viewModelScope.launch {
            draftRepo.deleteDraft(draftId, deleteMediaFile = true)
            notifyMessage("Draft removed.")
        }
    }

    // ---------------------------------------------------------------------
    // REPORTS CRUD & MODERATION
    // ---------------------------------------------------------------------
    private val activeSubmitKeys = mutableSetOf<String>()

    fun submitReport(
        existingReport: ComplianceReport?,
        division: ComplianceDivision,
        targetType: String,
        staff: StaffMember?,
        classroom: Classroom?,
        subject: SubjectItem?,
        isGroupReport: Boolean = false,
        groupMembers: List<GroupReportMember> = emptyList(),
        operationScope: String,
        specificSubjectText: String,
        assignedLocation: String,
        check: ComplianceCheck?,
        incidentDate: String,
        exceptionText: String,
        effectText: String,
        localFile: File?,
        pickedUri: Uri?,
        evidenceType: String,
        evidenceName: String?,
        sourceDraft: OfflineDraft?,
        cleanDraftMediaOnComplete: Boolean,
        onComplete: () -> Unit
    ) {
        val state = preferencesState.value
        val rawSession = state.session ?: return
        val config = state.supabaseConfig

        // Offline OR failed upload/submit ALWAYS preserves report + media safely in Queue (never lost, plain-English error)
        fun toHumanSyncError(raw: String?): String {
            val m = raw.orEmpty().lowercase()
            return when {
                m.contains("unable to resolve") || m.contains("failed to connect") || m.contains("network") || m.contains("offline") || m.contains("unknownhost") || m.contains("socket") ->
                    "Poor or no internet connection. Saved in Queue — tap Resend when back online."
                m.contains("timeout") || m.contains("timed out") ->
                    "Upload took too long due to a slow connection. Saved in Queue — tap Resend to retry."
                m.contains("401") || m.contains("jwt") || m.contains("token") || m.contains("unauthorized") ->
                    "Your sign-in session expired. Please sign in again and tap Resend."
                m.contains("evidence") || m.contains("upload") || m.contains("b2") ->
                    "Your attached video or file could not finish uploading. Saved in Queue — tap Resend."
                m.contains("500") || m.contains("502") || m.contains("503") || m.contains("504") ->
                    "The server is temporarily busy. Saved in Queue — please tap Resend shortly."
                else -> "Could not send right now. Saved in Queue — check your connection and tap Resend."
            }
        }

        if (!_uiState.value.isOnline && existingReport == null) {
            saveFormAsOfflineDraft(
                title = "[QUEUED] ${check?.name ?: "${division.label} Exception"}",
                notes = "$exceptionText\n\n[Waiting for internet connection — will send automatically when online.]",
                file = localFile,
                uri = pickedUri,
                mediaType = evidenceType,
                mediaName = evidenceName
            )
            notifyMessage("No internet connection — saved in Queue and will send when online.")
            onComplete()
            return
        }

        val submitKey = existingReport?.id?.ifBlank { null }
            ?: sourceDraft?.id?.ifBlank { null }
            ?: "${division.name}_${staff?.id.orEmpty()}_${check?.id.orEmpty()}_${incidentDate}_${exceptionText.trim().take(48)}"
        if (!activeSubmitKeys.add(submitKey)) {
            return
        }

        viewModelScope.launch {
            try {
            _uiState.update { it.copy(isLoading = true) }

            // Always ensure access token is fresh before uploading evidence or inserting report
            val session = ensureFreshSession(config, rawSession)

            val reportNumber = existingReport?.reportNumber ?: remoteRepo.generateReportNumber()
            val settings = _uiState.value.systemSettings
            val activeWeek = AcademicWeekEngine.calculateAcademicWeek(settings).weekNumber

            var finalEvidenceUrl = existingReport?.evidenceUrl
            var finalEvidenceType = existingReport?.evidenceType ?: "none"
            var finalEvidenceName = existingReport?.evidenceName

            if (localFile != null && localFile.exists()) {
                val hintMime = when (evidenceType) {
                    "image" -> "image/jpeg"
                    "video" -> "video/mp4"
                    "audio" -> "audio/mp4"
                    "document" -> "application/pdf"
                    else -> ""
                }
                val upRes = remoteRepo.uploadEvidenceFile(
                    config = config,
                    token = session.accessToken,
                    reportNumber = reportNumber,
                    file = localFile,
                    mimeType = hintMime,
                    hintCategory = evidenceType,
                    onStageProgress = { stage, pct ->
                        _uiState.update {
                            it.copy(
                                uploadStage = stage,
                                uploadProgressPercent = pct,
                                uploadProgressLabel = if (stage == "compressing") {
                                    "Compressing $evidenceType... $pct%"
                                } else {
                                    "Sending $evidenceType... $pct%"
                                }
                            )
                        }
                    }
                )
                _uiState.update { it.copy(uploadStage = "", uploadProgressPercent = 0, uploadProgressLabel = "") }
                if (upRes.isFailure) {
                    val friendly = toHumanSyncError(upRes.exceptionOrNull()?.message)
                    if (existingReport == null) {
                        saveFormAsOfflineDraft(
                            title = "[FAILED] ${check?.name ?: "${division.label} Exception"}",
                            notes = "$exceptionText\n\n[$friendly]",
                            file = localFile,
                            uri = pickedUri,
                            mediaType = evidenceType,
                            mediaName = evidenceName
                        )
                    }
                    _uiState.update { it.copy(isLoading = false) }
                    notifyMessage(friendly, isError = true)
                    onComplete()
                    return@launch
                }
                val uploaded = upRes.getOrThrow()
                finalEvidenceUrl = uploaded.storedUrl
                finalEvidenceType = uploaded.category
                finalEvidenceName = evidenceName ?: uploaded.fileName
            } else if (pickedUri != null) {
                val upRes = remoteRepo.uploadEvidenceUri(
                    config = config,
                    token = session.accessToken,
                    reportNumber = reportNumber,
                    uri = pickedUri,
                    fallbackMime = "",
                    hintCategory = evidenceType,
                    onStageProgress = { stage, pct ->
                        _uiState.update {
                            it.copy(
                                uploadStage = stage,
                                uploadProgressPercent = pct,
                                uploadProgressLabel = if (stage == "compressing") {
                                    "Compressing $evidenceType... $pct%"
                                } else {
                                    "Sending $evidenceType... $pct%"
                                }
                            )
                        }
                    }
                )
                _uiState.update { it.copy(uploadStage = "", uploadProgressPercent = 0, uploadProgressLabel = "") }
                if (upRes.isFailure) {
                    val friendly = toHumanSyncError(upRes.exceptionOrNull()?.message)
                    if (existingReport == null) {
                        saveFormAsOfflineDraft(
                            title = "[FAILED] ${check?.name ?: "${division.label} Exception"}",
                            notes = "$exceptionText\n\n[$friendly]",
                            file = localFile,
                            uri = pickedUri,
                            mediaType = evidenceType,
                            mediaName = evidenceName
                        )
                    }
                    _uiState.update { it.copy(isLoading = false) }
                    notifyMessage(friendly, isError = true)
                    onComplete()
                    return@launch
                }
                val uploaded = upRes.getOrThrow()
                finalEvidenceUrl = uploaded.storedUrl
                finalEvidenceName = evidenceName ?: uploaded.fileName
                finalEvidenceType = uploaded.category
            }

            val isAcademicGroup = division == ComplianceDivision.ACADEMIC && isGroupReport && groupMembers.isNotEmpty()
            val isDivisionTarget = division == ComplianceDivision.CDS ||
                division == ComplianceDivision.OPERATIONS ||
                (division == ComplianceDivision.DISCIPLINE && (targetType == "division" || staff == null)) ||
                isAcademicGroup

            val effectiveTargetType = if (isDivisionTarget) "division" else "staff"

            val staffNameVal = when {
                isAcademicGroup -> groupMembers.joinToString(", ") { it.staffName }
                staff != null -> staff.name
                division == ComplianceDivision.OPERATIONS && specificSubjectText.isNotBlank() -> specificSubjectText.trim()
                division == ComplianceDivision.DISCIPLINE && effectiveTargetType == "division" ->
                    specificSubjectText.trim().ifBlank { "Student Decorum" }
                division == ComplianceDivision.CDS -> "CDS Infrastructure"
                else -> "Staff / Unit"
            }

            val reporterDisplayName = state.customDisplayName.ifBlank { session.displayName }.ifBlank { session.email }
            val reporterRoleLabel = when (session.role) {
                UserRole.SUPER_ADMIN -> "Super Admin"
                UserRole.ADMIN -> "Vice Principal"
                UserRole.STANDARD -> "Compliance Inspector"
            }

            val safeCheckId = remoteRepo.sanitizeCheckIdForDb(check?.id)
            val checkLabel = check?.name ?: "General Compliance"

            val groupMembersJson = JSONArray().apply {
                if (isAcademicGroup) {
                    groupMembers.forEach { gm ->
                        put(JSONObject().apply {
                            put("staff_id", gm.staffId)
                            put("staff_code", gm.staffCode)
                            put("staff_name", gm.staffName)
                            put("staff_group", gm.staffGroup)
                            put("role", gm.role)
                            put("class_id", gm.classId ?: JSONObject.NULL)
                            put("class_name", gm.className)
                            put("subject_id", gm.subjectId ?: JSONObject.NULL)
                            put("subject_name", gm.subjectName)
                        })
                    }
                }
            }

            val isUuidStr = { s: String? ->
                !s.isNullOrBlank() && Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$").matches(s)
            }

            val payload = JSONObject().apply {
                put("report_number", reportNumber)
                put("reported_by", session.userId)
                put("reporter_id", session.userId)
                put("reporter_name", reporterDisplayName)
                put("reporting_officer", reporterDisplayName)
                put("reporter_role", reporterRoleLabel)
                put("incident_date", incidentDate)
                put("date", incidentDate)
                put("week_number", existingReport?.weekNumber ?: activeWeek)
                put("term", existingReport?.term ?: settings.activeTerm)
                put("session", settings.academicSession)
                put("division", division.dbValue)
                put("department", if (isAcademicGroup) "Academic" else (staff?.department ?: division.dbValue))
                put("category", checkLabel)
                put("target_type", effectiveTargetType)
                put("check_id", safeCheckId ?: JSONObject.NULL)
                put("compliance_check", checkLabel)
                put("exception", exceptionText.trim())
                put("exception_text", exceptionText.trim())
                put("effect", effectText.trim())
                put("effect_text", effectText.trim())
                put("severity", "MEDIUM")
                put("staff_id", if (isDivisionTarget) JSONObject.NULL else (staff?.id?.takeIf(isUuidStr) ?: JSONObject.NULL))
                put("staff_name", staffNameVal)
                put(
                    "staff_code",
                    when {
                        isAcademicGroup -> "GROUP (${groupMembers.size})"
                        isDivisionTarget -> JSONObject.NULL
                        else -> (staff?.staffCode ?: JSONObject.NULL)
                    }
                )
                put("staff_category", if (isDivisionTarget) division.dbValue else (staff?.category ?: division.label))
                put(
                    "staff_group",
                    when {
                        isAcademicGroup -> groupMembers.map { it.staffGroup }.distinct().joinToString(", ").ifBlank { "Academic" }
                        division == ComplianceDivision.OPERATIONS -> operationScope
                        else -> (staff?.staffGroup ?: division.label)
                    }
                )
                put(
                    "role",
                    when {
                        isAcademicGroup -> "Group Compliance Report"
                        division == ComplianceDivision.CDS -> "Corporate Digital Services"
                        division == ComplianceDivision.OPERATIONS -> "Operations Duty"
                        division == ComplianceDivision.DISCIPLINE && isDivisionTarget -> "Disciplinary Governance"
                        else -> (staff?.role ?: JSONObject.NULL)
                    }
                )
                put(
                    "assigned_location",
                    when {
                        isAcademicGroup -> groupMembers.map { it.className }.distinct().joinToString(", ").ifBlank { "Academic Classes" }
                        assignedLocation.isNotBlank() -> assignedLocation
                        classroom != null -> classroom.name
                        else -> division.label
                    }
                )
                put("class_id", if (isAcademicGroup) JSONObject.NULL else (classroom?.id?.takeIf(isUuidStr) ?: JSONObject.NULL))
                put(
                    "class_name",
                    when {
                        isAcademicGroup -> groupMembers.map { it.className }.distinct().joinToString(", ")
                        division == ComplianceDivision.DISCIPLINE && isDivisionTarget && specificSubjectText.isNotBlank() -> specificSubjectText.trim()
                        else -> (classroom?.name ?: JSONObject.NULL)
                    }
                )
                put("subject_id", if (isAcademicGroup) JSONObject.NULL else (subject?.id?.takeIf(isUuidStr) ?: JSONObject.NULL))
                put(
                    "subject",
                    if (isAcademicGroup) groupMembers.map { it.subjectName }.distinct().joinToString(", ")
                    else (subject?.name ?: JSONObject.NULL)
                )
                put("is_group_report", isAcademicGroup)
                put("group_members", groupMembersJson)
                if (isAcademicGroup) {
                    put("exception_tags", JSONArray().apply { put("GRP_JSON:$groupMembersJson") })
                }
                put("evidence_url", finalEvidenceUrl ?: JSONObject.NULL)
                put("evidence_type", finalEvidenceType)
                put("evidence_name", finalEvidenceName ?: JSONObject.NULL)
                put("evidence_urls", JSONArray().apply { if (!finalEvidenceUrl.isNullOrBlank()) put(finalEvidenceUrl) })
                put("evidence_types", JSONArray().apply { if (!finalEvidenceUrl.isNullOrBlank()) put(finalEvidenceType) })
                if (existingReport == null) {
                    put("status", "OPEN")
                    put("review_status", "UNSEEN")
                    put("is_seen", false)
                }
            }

            val result = if (existingReport != null) {
                remoteRepo.updateReport(config, session.accessToken, existingReport.id, payload)
            } else {
                remoteRepo.createReport(config, session, payload)
            }

            result.onSuccess { saved ->
                if (sourceDraft != null) {
                    draftRepo.deleteDraft(sourceDraft.id, deleteMediaFile = cleanDraftMediaOnComplete)
                }
                _uiState.update { current ->
                    val updatedList = if (existingReport != null) {
                        current.reports.map { if (it.id == saved.id) saved else it }
                    } else {
                        listOf(saved) + current.reports
                    }
                    current.copy(
                        isLoading = false,
                        reports = updatedList,
                        showReportForm = false,
                        editingReport = null,
                        convertingDraft = null
                    )
                }
                notifyMessage(if (existingReport != null) "Report updated." else "Compliance exception & evidence submitted.")
                onComplete()
            }.onFailure { err ->
                val friendly = toHumanSyncError(err.message)
                if (existingReport == null) {
                    saveFormAsOfflineDraft(
                        title = "[FAILED] ${check?.name ?: "${division.label} Exception"}",
                        notes = "$exceptionText\n\n[$friendly]",
                        file = localFile,
                        uri = pickedUri,
                        mediaType = evidenceType,
                        mediaName = evidenceName
                    )
                }
                _uiState.update { it.copy(isLoading = false) }
                notifyMessage(friendly, isError = true)
                onComplete()
            }
            } finally {
                activeSubmitKeys.remove(submitKey)
                _uiState.update { it.copy(uploadStage = "", uploadProgressPercent = 0, uploadProgressLabel = "") }
            }
        }
    }

    fun quickUpdateSubmittedException(
        report: ComplianceReport,
        updatedCheck: String,
        updatedDetails: String,
        updatedDate: String
    ) {
        val state = preferencesState.value
        val session = state.session ?: return
        viewModelScope.launch {
            val activeSession = ensureFreshSession(state.supabaseConfig, session)
            val updates = JSONObject().apply {
                if (updatedCheck.isNotBlank()) {
                    put("compliance_check", updatedCheck.trim())
                    put("category", updatedCheck.trim())
                }
                put("exception", updatedDetails.trim())
                put("exception_text", updatedDetails.trim())
                if (updatedDate.isNotBlank()) {
                    put("incident_date", updatedDate.trim())
                    put("date", updatedDate.trim())
                }
            }
            remoteRepo.updateReport(state.supabaseConfig, activeSession.accessToken, report.id, updates)
                .onSuccess { saved ->
                    _uiState.update { current ->
                        current.copy(reports = current.reports.map { if (it.id == saved.id) saved else it })
                    }
                    notifyMessage("Submitted exception updated.")
                }
                .onFailure { notifyMessage(it.message ?: "Unable to update exception.", isError = true) }
        }
    }

    fun toggleSeenStatus(report: ComplianceReport) {
        val state = preferencesState.value
        val session = state.session ?: return
        viewModelScope.launch {
            val activeSession = ensureFreshSession(state.supabaseConfig, session)
            remoteRepo.setReportSeenState(state.supabaseConfig, activeSession, report.id, !report.isSeen)
                .onSuccess { updated ->
                    _uiState.update { current ->
                        current.copy(
                            reports = current.reports.map { if (it.id == updated.id) updated else it },
                            selectedReportForDetail = if (current.selectedReportForDetail?.id == updated.id) updated else current.selectedReportForDetail
                        )
                    }
                    notifyMessage(if (updated.isSeen) "Marked as Reviewed (Seen)." else "Reverted to Unseen.")
                }
                .onFailure { notifyMessage(it.message ?: "Unable to update review state.", isError = true) }
        }
    }

    fun updateResolution(report: ComplianceReport, status: ReportResolutionStatus, notes: String) {
        val state = preferencesState.value
        val session = state.session ?: return
        viewModelScope.launch {
            val activeSession = ensureFreshSession(state.supabaseConfig, session)
            remoteRepo.updateReportResolution(state.supabaseConfig, activeSession, report.id, status, notes)
                .onSuccess { updated ->
                    _uiState.update { current ->
                        current.copy(
                            reports = current.reports.map { if (it.id == updated.id) updated else it },
                            selectedReportForDetail = updated
                        )
                    }
                    notifyMessage("Status updated to ${status.label}.")
                }
                .onFailure { notifyMessage(it.message ?: "Failed to update resolution.", isError = true) }
        }
    }

    fun remapReportCheck(report: ComplianceReport, newCheck: ComplianceCheck) {
        val state = preferencesState.value
        val session = state.session ?: return
        viewModelScope.launch {
            val activeSession = ensureFreshSession(state.supabaseConfig, session)
            val safeId = remoteRepo.sanitizeCheckIdForDb(newCheck.id)
            val updates = JSONObject().apply {
                put("check_id", safeId ?: JSONObject.NULL)
                put("compliance_check", newCheck.name)
                put("category", newCheck.name)
                put("division", newCheck.division.dbValue)
            }
            remoteRepo.updateReport(state.supabaseConfig, activeSession.accessToken, report.id, updates)
                .onSuccess { updated ->
                    _uiState.update { current ->
                        current.copy(
                            reports = current.reports.map { if (it.id == updated.id) updated else it },
                            selectedReportForDetail = updated
                        )
                    }
                    notifyMessage("Remapped standard to ${newCheck.name}.")
                }
                .onFailure { notifyMessage(it.message ?: "Failed to remap check.", isError = true) }
        }
    }

    fun deleteReport(report: ComplianceReport) {
        val state = preferencesState.value
        val session = state.session ?: return
        viewModelScope.launch {
            val activeSession = ensureFreshSession(state.supabaseConfig, session)
            remoteRepo.deleteReport(state.supabaseConfig, activeSession.accessToken, report.id)
                .onSuccess {
                    _uiState.update { current ->
                        current.copy(
                            reports = current.reports.filterNot { it.id == report.id },
                            selectedReportForDetail = null
                        )
                    }
                    notifyMessage("Report permanently deleted.")
                }
                .onFailure { notifyMessage(it.message ?: "Unable to delete report.", isError = true) }
        }
    }

    suspend fun resolveSignedEvidenceUrl(storedPath: String): Result<String> {
        val state = preferencesState.value
        val session = state.session
        val activeToken = if (session != null && state.supabaseConfig.isConfigured) {
            ensureFreshSession(state.supabaseConfig, session).accessToken
        } else {
            ""
        }
        return remoteRepo.getSignedEvidenceUrl(state.supabaseConfig, activeToken, storedPath)
    }

    fun addCustomCheck(division: ComplianceDivision, name: String, category: String) {
        val state = preferencesState.value
        val session = state.session
        viewModelScope.launch {
            var createdServerCheck: ComplianceCheck? = null
            if (session != null && state.supabaseConfig.isConfigured && _uiState.value.isOnline) {
                val activeSession = ensureFreshSession(state.supabaseConfig, session)
                remoteRepo.createServerComplianceCheck(
                    state.supabaseConfig,
                    activeSession.accessToken,
                    division,
                    name,
                    category
                ).onSuccess { serverChk ->
                    createdServerCheck = serverChk
                    _uiState.update { cur ->
                        cur.copy(serverCustomChecks = cur.serverCustomChecks + serverChk)
                    }
                }
            }
            if (createdServerCheck == null) {
                val check = ComplianceCheck(
                    id = "USR-${UUID.randomUUID().toString().take(6).uppercase()}",
                    name = name.trim(),
                    category = category.ifBlank { division.label },
                    division = division,
                    isCustom = true
                )
                prefs.addCustomCheck(check)
            }
            notifyMessage("Added custom compliance category.")
        }
    }

    // ---------------------------------------------------------------------
    // STAFF & ADMIN OPERATIONS
    // ---------------------------------------------------------------------
    fun saveStaffMember(staff: StaffMember, isNew: Boolean, onSuccess: () -> Unit) {
        val state = preferencesState.value
        val session = state.session ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
            val activeSession = ensureFreshSession(state.supabaseConfig, session)
            remoteRepo.upsertStaff(state.supabaseConfig, activeSession.accessToken, staff, isNew)
                .onSuccess { saved ->
                    _uiState.update { current ->
                        val list = if (isNew) {
                            (current.staffList + saved).sortedBy { it.name }
                        } else {
                            current.staffList.map { if (it.id == saved.id) saved else it }
                        }
                        current.copy(isLoading = false, staffList = list)
                    }
                    notifyMessage(if (isNew) "Staff member added." else "Staff details updated.")
                    onSuccess()
                }
                .onFailure { err ->
                    _uiState.update { it.copy(isLoading = false) }
                    notifyMessage(err.message ?: "Failed to save staff member.", isError = true)
                }
        }
    }

    fun toggleStaffArchive(staff: StaffMember) {
        val state = preferencesState.value
        val session = state.session ?: return
        viewModelScope.launch {
            val activeSession = ensureFreshSession(state.supabaseConfig, session)
            val newActive = !staff.isActive
            remoteRepo.setStaffActiveStatus(state.supabaseConfig, activeSession.accessToken, staff.id, newActive)
                .onSuccess {
                    _uiState.update { current ->
                        current.copy(
                            staffList = current.staffList.map {
                                if (it.id == staff.id) it.copy(isActive = newActive) else it
                            }
                        )
                    }
                    notifyMessage(if (newActive) "${staff.name} restored." else "${staff.name} archived.")
                }
                .onFailure { notifyMessage(it.message ?: "Unable to update staff status.", isError = true) }
        }
    }

    fun reassignConflictingStaffCodeAndSave(
        conflictHolder: StaffMember,
        newCodeForHolder: String,
        newStaff: StaffMember,
        isNew: Boolean,
        onSuccess: () -> Unit
    ) {
        val state = preferencesState.value
        val session = state.session ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
            val activeSession = ensureFreshSession(state.supabaseConfig, session)
            val updatedHolder = conflictHolder.copy(
                staffCode = newCodeForHolder.trim(),
                staffNumber = newCodeForHolder.trim()
            )
            remoteRepo.upsertStaff(state.supabaseConfig, activeSession.accessToken, updatedHolder, isNew = false)
                .onFailure { err ->
                    _uiState.update { it.copy(isLoading = false) }
                    notifyMessage(err.message ?: "Failed to reassign conflicting code.", isError = true)
                    return@launch
                }
            remoteRepo.upsertStaff(state.supabaseConfig, activeSession.accessToken, newStaff, isNew = isNew)
                .onSuccess {
                    refreshAllData(silent = true)
                    notifyMessage("Conflict resolved and staff record saved.")
                    onSuccess()
                }
                .onFailure { err ->
                    _uiState.update { it.copy(isLoading = false) }
                    notifyMessage(err.message ?: "Failed saving staff record.", isError = true)
                }
        }
    }

    fun archiveConflictingStaffAndSave(
        conflictHolder: StaffMember,
        newStaff: StaffMember,
        isNew: Boolean,
        onSuccess: () -> Unit
    ) {
        val state = preferencesState.value
        val session = state.session ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
            val activeSession = ensureFreshSession(state.supabaseConfig, session)
            val clearedCode = "${conflictHolder.staffCode}-ARCHIVED-${System.currentTimeMillis() % 10000}"
            remoteRepo.upsertStaff(
                state.supabaseConfig,
                activeSession.accessToken,
                conflictHolder.copy(staffCode = clearedCode, staffNumber = clearedCode, isActive = false),
                isNew = false
            )
            remoteRepo.upsertStaff(state.supabaseConfig, activeSession.accessToken, newStaff, isNew = isNew)
                .onSuccess {
                    refreshAllData(silent = true)
                    notifyMessage("Former record archived and new staff record saved.")
                    onSuccess()
                }
                .onFailure { err ->
                    _uiState.update { it.copy(isLoading = false) }
                    notifyMessage(err.message ?: "Failed saving staff record.", isError = true)
                }
        }
    }

    fun updateUserRole(user: DirectorateUser, newRole: UserRole) {
        val state = preferencesState.value
        val session = state.session ?: return
        viewModelScope.launch {
            val activeSession = ensureFreshSession(state.supabaseConfig, session)
            remoteRepo.updateDirectorateUserRole(state.supabaseConfig, activeSession.accessToken, user.userId, newRole)
                .onSuccess {
                    _uiState.update { cur ->
                        cur.copy(
                            directorateUsers = cur.directorateUsers.map {
                                if (it.userId == user.userId) it.copy(role = newRole) else it
                            }
                        )
                    }
                    notifyMessage("Role updated to ${newRole.label}.")
                }
                .onFailure { notifyMessage(it.message ?: "Failed to update role.", isError = true) }
        }
    }

    fun toggleUserStatus(user: DirectorateUser) {
        val state = preferencesState.value
        val session = state.session ?: return
        val nextStatus = if (user.status.equals("active", ignoreCase = true)) "Suspended" else "Active"
        viewModelScope.launch {
            val activeSession = ensureFreshSession(state.supabaseConfig, session)
            remoteRepo.updateDirectorateUserStatus(state.supabaseConfig, activeSession.accessToken, user.userId, nextStatus)
                .onSuccess {
                    _uiState.update { cur ->
                        cur.copy(
                            directorateUsers = cur.directorateUsers.map {
                                if (it.userId == user.userId) it.copy(status = nextStatus) else it
                            }
                        )
                    }
                    notifyMessage("User ${if (nextStatus == "Active") "activated" else "suspended"}.")
                }
                .onFailure { notifyMessage(it.message ?: "Failed updating user status.", isError = true) }
        }
    }

    fun deleteUser(user: DirectorateUser) {
        val state = preferencesState.value
        val session = state.session ?: return
        viewModelScope.launch {
            val activeSession = ensureFreshSession(state.supabaseConfig, session)
            remoteRepo.deleteDirectorateUser(state.supabaseConfig, activeSession.accessToken, user.userId)
                .onSuccess {
                    _uiState.update { cur ->
                        cur.copy(directorateUsers = cur.directorateUsers.filterNot { it.userId == user.userId })
                    }
                    notifyMessage("${user.displayName} removed.")
                }
                .onFailure { notifyMessage(it.message ?: "Unable to delete user account.", isError = true) }
        }
    }

    fun updateUserEmail(user: DirectorateUser, newEmail: String) {
        val state = preferencesState.value
        val session = state.session ?: return
        viewModelScope.launch {
            val activeSession = ensureFreshSession(state.supabaseConfig, session)
            remoteRepo.updateDirectorateUserEmail(state.supabaseConfig, activeSession.accessToken, user.userId, newEmail)
                .onSuccess {
                    _uiState.update { cur ->
                        cur.copy(
                            directorateUsers = cur.directorateUsers.map {
                                if (it.userId == user.userId) it.copy(email = newEmail.trim()) else it
                            }
                        )
                    }
                    notifyMessage("User email updated.")
                }
                .onFailure { notifyMessage(it.message ?: "Failed updating user email.", isError = true) }
        }
    }

    fun forceResetUserPassword(user: DirectorateUser) {
        val state = preferencesState.value
        val session = state.session ?: return
        viewModelScope.launch {
            val activeSession = ensureFreshSession(state.supabaseConfig, session)
            remoteRepo.forceResetDirectoratePassword(state.supabaseConfig, activeSession.accessToken, user.userId, user.email)
                .onSuccess { msg -> notifyMessage(msg) }
                .onFailure { notifyMessage(it.message ?: "Password reset failed.", isError = true) }
        }
    }

    fun provisionUser(
        email: String,
        password: String,
        displayName: String,
        staffNumber: String,
        role: UserRole,
        onSuccess: () -> Unit
    ) {
        val state = preferencesState.value
        val session = state.session ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
            val activeSession = ensureFreshSession(state.supabaseConfig, session)
            remoteRepo.provisionDirectorateUser(
                state.supabaseConfig,
                activeSession.accessToken,
                email,
                password,
                displayName,
                staffNumber,
                role
            ).onSuccess {
                refreshAllData(silent = true)
                notifyMessage("New officer account provisioned.")
                onSuccess()
            }.onFailure { err ->
                _uiState.update { it.copy(isLoading = false) }
                notifyMessage(err.message ?: "Provisioning failed.", isError = true)
            }
        }
    }

    fun saveSystemSettings(newSettings: SystemSettings) {
        val state = preferencesState.value
        val session = state.session ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
            val activeSession = ensureFreshSession(state.supabaseConfig, session)
            remoteRepo.updateSettings(state.supabaseConfig, activeSession.accessToken, newSettings)
                .onSuccess { saved ->
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            systemSettings = saved,
                            selectedTerm = saved.activeTerm
                        )
                    }
                    notifyMessage("System academic settings saved.")
                }
                .onFailure { err ->
                    _uiState.update { it.copy(isLoading = false) }
                    notifyMessage(err.message ?: "Failed updating system settings.", isError = true)
                }
        }
    }

    fun purgeEvidenceBucket() {
        val state = preferencesState.value
        val session = state.session ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
            val activeSession = ensureFreshSession(state.supabaseConfig, session)
            remoteRepo.purgeEvidenceBucket(state.supabaseConfig, activeSession.accessToken)
                .onSuccess { count ->
                    _uiState.update { it.copy(isLoading = false) }
                    notifyMessage("Purged $count evidence media files from cloud storage.")
                }
                .onFailure { err ->
                    _uiState.update { it.copy(isLoading = false) }
                    notifyMessage(err.message ?: "Storage purge failed.", isError = true)
                }
        }
    }

    private fun resolveScopedFilteredReports(
        scope: ReportScope,
        term: String,
        startDate: String,
        endDate: String
    ): List<ComplianceReport> {
        val state = _uiState.value
        val session = preferencesState.value.session
        val accountReports = if (session == null || session.role.isAdminOrAbove) {
            state.reports
        } else {
            state.reports.filter { it.reportedBy.equals(session.userId, ignoreCase = true) }
        }
        val staffMap = ReportClassifier.buildStaffLookup(state.staffList)
        return ReportClassifier.filterReports(accountReports, term, startDate, endDate)
            .filter { ReportClassifier.recordMatchesScope(it, scope, staffMap) }
    }

    fun exportOfficialPdf(
        scope: ReportScope,
        term: String,
        startDate: String = "",
        endDate: String = ""
    ) {
        viewModelScope.launch {
            val filtered = resolveScopedFilteredReports(scope, term, startDate, endDate)
            val dateLabel = if (startDate.isBlank() && endDate.isBlank()) "All Dates" else "${startDate.ifBlank { "..." }} to ${endDate.ifBlank { "..." }}"
            PdfReportExporter.exportAndShare(getApplication(), filtered, scope, term, dateLabel)
                .onFailure { err -> notifyMessage(err.message ?: "PDF generation failed.", isError = true) }
        }
    }

    fun exportOfficialDocx(
        scope: ReportScope,
        term: String,
        startDate: String = "",
        endDate: String = ""
    ) {
        viewModelScope.launch {
            val filtered = resolveScopedFilteredReports(scope, term, startDate, endDate)
            val dateLabel = if (startDate.isBlank() && endDate.isBlank()) "All Dates" else "${startDate.ifBlank { "..." }} to ${endDate.ifBlank { "..." }}"
            DocxReportExporter.exportAndShare(getApplication(), filtered, scope, term, dateLabel)
                .onFailure { err -> notifyMessage(err.message ?: "Word (.docx) generation failed.", isError = true) }
        }
    }
}
