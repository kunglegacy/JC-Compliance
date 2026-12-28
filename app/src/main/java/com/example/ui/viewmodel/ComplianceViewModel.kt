package com.example.ui.viewmodel

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.local.AcademicWeekEngine
import com.example.data.local.AppPreferencesState
import com.example.data.local.ComplianceNotificationJobService
import com.example.data.local.ComplianceTaxonomy
import com.example.data.local.DraftRepository
import com.example.data.local.OfflineCacheRepository
import com.example.data.local.SecurePreferences
import com.example.data.model.AccentPalette
import com.example.data.model.AppNotificationRecord
import com.example.data.model.Classroom
import com.example.data.model.ComplianceCheck
import com.example.data.model.ComplianceDivision
import com.example.data.model.ComplianceReport
import com.example.data.model.DirectorateUser
import com.example.data.model.DraftMediaItem
import com.example.data.model.GroupReportMember
import com.example.data.model.LockPolicy
import com.example.data.model.MediaUploadLimits
import com.example.data.model.MobileAppConfig
import com.example.data.model.OfflineDraft
import com.example.data.model.PptxSlideConfig
import com.example.data.model.ReportEvidenceAttachment
import com.example.data.model.ReportFormDraft
import com.example.data.model.ReportFormMode
import com.example.data.model.ReportResolutionStatus
import com.example.data.model.ReportScope
import com.example.data.model.StaffMember
import com.example.data.model.StorageProviderConfig
import com.example.data.model.SubjectItem
import com.example.data.model.SupabaseConfig
import com.example.data.model.SystemSettings
import com.example.data.model.TermAnalysisSnapshot
import com.example.data.model.ThemePreference
import com.example.data.model.UserRole
import com.example.data.model.UserSession
import com.example.data.remote.ComplianceRepository
import com.example.domain.AnalysisEngine
import com.example.domain.ComplianceNotificationHelper
import com.example.domain.DocxReportExporter
import com.example.domain.GroupReportHelpers
import com.example.domain.MediaCacheManager
import com.example.domain.MediaCompressor
import com.example.domain.OfflineAutoSubmitEngine
import com.example.domain.PdfReportExporter
import com.example.domain.ReportExportData
import com.example.ui.screens.reports.EvidenceVerdict
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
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
    val authMode: AuthScreenMode = AuthScreenMode.LOGIN,
    val authError: String? = null,
    val feedbackMessage: String? = null,
    val isErrorFeedback: Boolean = false,
    val compressionProgress: Float? = null,
    val compressionLabel: String? = null,
    val reports: List<ComplianceReport> = emptyList(),
    val staffList: List<StaffMember> = emptyList(),
    val classes: List<Classroom> = ComplianceTaxonomy.defaultClasses,
    val subjects: List<SubjectItem> = ComplianceTaxonomy.defaultSubjects,
    val serverCustomChecks: List<ComplianceCheck> = emptyList(),
    val directorateUsers: List<DirectorateUser> = emptyList(),
    val systemSettings: SystemSettings = SystemSettings(),
    val selectedTerm: String = "First Term",
    val activeTab: String = "dashboard",
    val selectedReportForDetail: ComplianceReport? = null,
    val showReportForm: Boolean = false,
    val reportFormMode: ReportFormMode = ReportFormMode.STANDARD,
    val editingReport: ComplianceReport? = null,
    val convertingDraft: OfflineDraft? = null,
    val convertingDraftMedia: List<DraftMediaItem> = emptyList(),
    val savedFormDraft: ReportFormDraft? = null,
    val showResumeReportPrompt: Boolean = false,
    val accountSubScreen: String? = null, // null | "settings" | "change_password" | "password_reset" | "admin"
    val adminSubScreen: String = "hub",    // "hub" | "officer_stats" | "staff_register" | "classes_subjects" | "system_users" | "system_config"
    val classesSyncedFromSupabase: Boolean = false,
    val subjectsSyncedFromSupabase: Boolean = false,
    val lockCheckNonce: Long = 0L,
    val pendingNavigationReportId: String? = null,
    val storageProviderConfig: StorageProviderConfig? = null,
    val mobileAppConfig: MobileAppConfig? = null,
    val termSnapshots: List<TermAnalysisSnapshot> = emptyList(),
    val isExportingPptx: Boolean = false,
    val pptxExportSuccessMessage: String? = null,
    val pptxExportError: String? = null,
    val lastSyncedAtMillis: Long = 0L,
    val hasLoadedCache: Boolean = false
)

class ComplianceViewModel(application: Application) : AndroidViewModel(application) {

    private val prefs = SecurePreferences(application)
    private val draftRepo = DraftRepository(application)
    private val offlineCacheRepo = OfflineCacheRepository(application)
    private val remoteRepo = ComplianceRepository(application)

    private var unlockedInCurrentProcess = false
    private var isAwaitingExternalActivity = false
    private var wasBackgrounded = false
    private var lastVerifiedPassword: Pair<String, String>? = null
    private var knownReportSnapshots: Map<String, ReportResolutionStatus>? = null
    private var initialSyncDone = false
    private var hasPerformedSessionLiveSync = false
    private var lastReportFingerprint = ""
    private var lastCatalogSyncAtMs = 0L
    private var pollingJob: Job? = null

    private val catalogTtlMs = 6L * 60L * 60L * 1000L // 6 hours for slow-changing catalogs

    private val uuidRegex = Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")

    private fun isUuid(value: String?): Boolean =
        !value.isNullOrBlank() && uuidRegex.matches(value.trim())

    fun setAwaitingExternalActivity(awaiting: Boolean) {
        isAwaitingExternalActivity = awaiting
    }

    val preferencesState: StateFlow<AppPreferencesState> = prefs.state.stateIn(
        viewModelScope,
        SharingStarted.Eagerly,
        AppPreferencesState(
            supabaseConfig = SupabaseConfig("", ""),
            session = null
        )
    )

    @OptIn(ExperimentalCoroutinesApi::class)
    val drafts: StateFlow<List<OfflineDraft>> = preferencesState
        .map { it.session?.userId.orEmpty() }
        .distinctUntilChanged()
        .flatMapLatest { userId ->
            if (userId.isBlank()) flowOf(emptyList())
            else draftRepo.observeDraftsForUser(userId)
        }
        .stateIn(
            viewModelScope,
            SharingStarted.Eagerly,
            emptyList()
        )

    private val _uiState = MutableStateFlow(ComplianceUiState())
    val uiState: StateFlow<ComplianceUiState> = _uiState.asStateFlow()

    init {
        ComplianceNotificationHelper.ensureChannels(application)
        MediaCacheManager.ensureInitialized(application)
        viewModelScope.launch {
            val initial = prefs.state.first()
            val locked = shouldShowAppLock(initial)
            val session = initial.session
            if (locked) {
                draftRepo.wipeActiveSessionMediaCache()
            } else if (session != null) {
                hydrateFromLocalCache(session)
                draftRepo.warmActiveSessionMediaCache(session.userId)
                refreshSavedFormDraftState(session.userId, triggerPrompt = true)
            }
            _uiState.update { it.copy(isBootstrapping = false) }
            if (session != null) {
                // Local draft & weekday 6 PM notifications always run offline or online
                ComplianceNotificationJobService.schedulePeriodicSync(application)
                ComplianceNotificationJobService.scheduleEveningReminder(application)
                if (!locked) {
                    evaluateLocalOfflineNotifications(session)
                }
                startForegroundNotificationLoop()
                if (!locked && initial.supabaseConfig.isConfigured && _uiState.value.isOnline) {
                    flushQueuedSubmissionsIfOnline()
                    syncLiveSessionOnceIfNeeded()
                }
            }
        }
    }

    private fun startForegroundNotificationLoop() {
        if (pollingJob?.isActive == true) return
        pollingJob = viewModelScope.launch {
            while (isActive) {
                delay(180_000L) // Lightweight 3-minute foreground check (zero bulk downloads)
                val state = preferencesState.value
                val session = state.session
                if (session != null && !shouldShowAppLock(state)) {
                    // Always evaluate local offline draft & weekday 6 PM reminders regardless of connectivity
                    evaluateLocalOfflineNotifications(session)
                    if (_uiState.value.isOnline && state.supabaseConfig.isConfigured) {
                        checkForUpdatesAndSyncDelta(silent = true)
                    }
                }
            }
        }
    }

    fun handleNotificationNavigation(tab: String?, reportId: String?) {
        val targetTab = tab?.takeIf { it.isNotBlank() } ?: return
        val session = preferencesState.value.session
        val resolvedTab = if (targetTab == "reports" && session?.role?.isAdminOrAbove != true) {
            "my-exceptions"
        } else {
            targetTab
        }
        val matched = reportId?.let { id -> _uiState.value.reports.firstOrNull { it.id == id } }
        _uiState.update {
            it.copy(
                activeTab = resolvedTab,
                accountSubScreen = null,
                selectedReportForDetail = matched ?: it.selectedReportForDetail,
                pendingNavigationReportId = if (matched == null) reportId else null
            )
        }
    }

    private suspend fun refreshSavedFormDraftState(userId: String, triggerPrompt: Boolean) {
        if (userId.isBlank()) return
        val loaded = draftRepo.loadComposerFormDraft(userId)?.takeIf { it.hasContent }
        _uiState.update { current ->
            val shouldPrompt = triggerPrompt && loaded != null && !current.showReportForm
            current.copy(
                savedFormDraft = loaded,
                showResumeReportPrompt = if (shouldPrompt) true else current.showResumeReportPrompt
            )
        }
    }

    fun setOnlineStatus(online: Boolean) {
        val wasOffline = !_uiState.value.isOnline
        _uiState.update { it.copy(isOnline = online) }
        if (online) {
            val state = preferencesState.value
            if (state.session != null && !shouldShowAppLock(state)) {
                flushQueuedSubmissionsIfOnline()
                if (wasOffline && state.supabaseConfig.isConfigured) {
                    if (!hasPerformedSessionLiveSync) {
                        syncLiveSessionOnceIfNeeded()
                    } else {
                        viewModelScope.launch {
                            checkForUpdatesAndSyncDelta(silent = true)
                        }
                    }
                }
            }
        }
    }

    fun flushQueuedSubmissionsIfOnline() {
        val state = preferencesState.value
        val session = state.session ?: return
        if (!_uiState.value.isOnline || !state.supabaseConfig.isConfigured) return
        viewModelScope.launch {
            val queuedBefore = draftRepo.listQueuedForAutoSubmit(session.userId)
            if (queuedBefore.isEmpty()) return@launch
            val res = OfflineAutoSubmitEngine.processQueue(getApplication())
            if (res.hasAnySubmitted) {
                val updatedList = run {
                    val currentReports = _uiState.value.reports
                    val newIds = res.submittedReports.map { it.id }.toSet()
                    res.submittedReports + currentReports.filterNot { it.id in newIds }
                }
                knownReportSnapshots = (knownReportSnapshots.orEmpty()) + res.submittedReports.associate { it.id to it.status }
                _uiState.update { current ->
                    current.copy(reports = updatedList)
                }
                persistReportsWriteThrough(session, updatedList, state.supabaseConfig)
                val count = res.submittedReports.size
                notifyMessage(
                    if (count == 1) "Queued offline report submitted automatically."
                    else "$count queued offline reports submitted automatically."
                )
            } else if (res.hasRemainingFailures) {
                ComplianceNotificationJobService.scheduleAutoSubmitJob(getApplication())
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
        _uiState.update {
            it.copy(
                activeTab = tab,
                accountSubScreen = null,
                adminSubScreen = "hub"
            )
        }
    }

    fun setAccountSubScreen(screen: String?) {
        _uiState.update { it.copy(accountSubScreen = screen, adminSubScreen = "hub") }
    }

    fun setAdminSubScreen(screen: String) {
        if (screen == "system_config" && preferencesState.value.session?.role?.isSuperAdmin != true) {
            notifyMessage("Only Super Admins can access Academic Configuration.", isError = true)
            return
        }
        _uiState.update { it.copy(adminSubScreen = screen) }
    }

    fun setSelectedTerm(term: String) {
        _uiState.update { it.copy(selectedTerm = term) }
    }

    fun openReportDetail(report: ComplianceReport?) {
        _uiState.update { it.copy(selectedReportForDetail = report) }
    }

    fun openNewReportForm(draft: OfflineDraft? = null, selectedMedia: List<DraftMediaItem> = emptyList()) {
        val resolvedMedia = if (selectedMedia.isNotEmpty()) selectedMedia else draft?.mediaItems.orEmpty()
        _uiState.update {
            it.copy(
                showReportForm = true,
                reportFormMode = ReportFormMode.STANDARD,
                showResumeReportPrompt = false,
                editingReport = null,
                convertingDraft = draft,
                convertingDraftMedia = resolvedMedia,
                feedbackMessage = null,
                isErrorFeedback = false
            )
        }
    }

    fun openNewOfflineDraftForm() {
        _uiState.update {
            it.copy(
                showReportForm = true,
                reportFormMode = ReportFormMode.OFFLINE_DRAFT,
                showResumeReportPrompt = false,
                editingReport = null,
                convertingDraft = null,
                convertingDraftMedia = emptyList(),
                feedbackMessage = null,
                isErrorFeedback = false
            )
        }
    }

    fun openEditOfflineFormDraft(draft: OfflineDraft) {
        _uiState.update {
            it.copy(
                showReportForm = true,
                reportFormMode = ReportFormMode.OFFLINE_DRAFT,
                showResumeReportPrompt = false,
                editingReport = null,
                convertingDraft = draft,
                convertingDraftMedia = draft.mediaItems,
                feedbackMessage = null,
                isErrorFeedback = false
            )
        }
    }

    fun openEditReportForm(report: ComplianceReport) {
        val session = preferencesState.value.session
        val isSuperAdmin = session?.role?.isSuperAdmin == true
        val isMine = session != null && report.reportedBy.equals(session.userId, ignoreCase = true)
        if (!isSuperAdmin && (!isMine || _uiState.value.activeTab == "reports" || _uiState.value.accountSubScreen == "admin")) {
            notifyMessage("Only Super Admins can edit exceptions from the institutional archive.", isError = true)
            return
        }
        if (report.isReviewedFinal && !isSuperAdmin) {
            notifyMessage("Accepted or rejected exceptions are locked and cannot be edited.", isError = true)
            return
        }
        _uiState.update {
            it.copy(
                selectedReportForDetail = null,
                showReportForm = true,
                reportFormMode = ReportFormMode.STANDARD,
                editingReport = report,
                convertingDraft = null,
                convertingDraftMedia = emptyList(),
                feedbackMessage = null,
                isErrorFeedback = false
            )
        }
    }

    fun closeReportForm() {
        _uiState.update {
            it.copy(
                showReportForm = false,
                reportFormMode = ReportFormMode.STANDARD,
                editingReport = null,
                convertingDraft = null,
                convertingDraftMedia = emptyList(),
                feedbackMessage = null,
                isErrorFeedback = false
            )
        }
    }

    fun saveSupabaseConfig(url: String, anonKey: String, apiBaseUrl: String = "") {
        viewModelScope.launch {
            prefs.saveSupabaseConfig(url, anonKey, apiBaseUrl)
            notifyMessage("Backend connection settings saved.")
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
                unlockedInCurrentProcess = true
                lastVerifiedPassword = session.email.lowercase() to password
                val currentPrefs = prefs.state.first()
                if (currentPrefs.biometricsEnabled &&
                    (currentPrefs.biometricsUserEmail.equals(session.email, true) || currentPrefs.biometricsUserEmail.isBlank())
                ) {
                    prefs.saveBiometricCredential(session.email, password)
                }
                prefs.saveSession(session)
                hasPerformedSessionLiveSync = false
                hydrateFromLocalCache(session)
                draftRepo.warmActiveSessionMediaCache(session.userId)
                refreshSavedFormDraftState(session.userId, triggerPrompt = true)
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        authError = null,
                        authMode = AuthScreenMode.LOGIN,
                        activeTab = "dashboard",
                        accountSubScreen = null
                    )
                }
                ComplianceNotificationJobService.schedulePeriodicSync(getApplication())
                ComplianceNotificationJobService.scheduleEveningReminder(getApplication())
                evaluateLocalOfflineNotifications(session)
                startForegroundNotificationLoop()
                flushQueuedSubmissionsIfOnline()
                syncLiveSessionOnceIfNeeded()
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

    fun hasBiometricQuickLogin(email: String): Boolean {
        val clean = email.trim()
        if (clean.isBlank()) return false
        return preferencesState.value.biometricsEnabled && prefs.hasBiometricCredentialFor(clean)
    }

    fun signInWithBiometrics(email: String) {
        val clean = email.trim()
        val savedPassword = prefs.decryptBiometricCredential(clean)
        if (savedPassword.isNullOrBlank()) {
            _uiState.update {
                it.copy(authError = "Saved biometric session expired. Please sign in once with your password.")
            }
            return
        }
        signIn(clean, savedPassword)
    }

    fun switchRememberedAccount() {
        lastVerifiedPassword = null
        viewModelScope.launch {
            prefs.clearRememberedAccount()
            _uiState.update { it.copy(authError = null) }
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
            val validCurrent = remoteRepo.verifyPassword(config, session.email, currentPassword)
            if (!validCurrent) {
                _uiState.update { it.copy(isLoading = false) }
                notifyMessage("Current password is incorrect.", isError = true)
                return@launch
            }
            remoteRepo.updatePassword(config, session.accessToken, newPassword)
                .onSuccess {
                    val curPrefs = preferencesState.value
                    if (curPrefs.biometricsEnabled && curPrefs.biometricsUserEmail.equals(session.email, true)) {
                        prefs.saveBiometricCredential(session.email, newPassword)
                    }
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
        val ok = remoteRepo.verifyPassword(config, session.email, password)
        if (ok) {
            lastVerifiedPassword = session.email.lowercase() to password
        }
        return ok
    }

    fun signOut() {
        unlockedInCurrentProcess = false
        lastVerifiedPassword = null
        knownReportSnapshots = null
        initialSyncDone = false
        hasPerformedSessionLiveSync = false
        lastReportFingerprint = ""
        lastCatalogSyncAtMs = 0L
        pollingJob?.cancel()
        pollingJob = null
        ComplianceNotificationJobService.cancelAll(getApplication())
        prefs.setAppLockedSync(false)
        draftRepo.wipeActiveSessionMediaCache()
        viewModelScope.launch {
            val state = preferencesState.value
            val session = state.session
            if (session != null) {
                offlineCacheRepo.clearForUser(session.userId)
            }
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
        if (state.isManuallyLocked || prefs.isAppLockedSync()) return true
        return when (state.lockPolicy) {
            LockPolicy.ALWAYS -> !unlockedInCurrentProcess || state.lastActiveMillis == 0L
            LockPolicy.HOURS_24 -> {
                if (state.lastActiveMillis == 0L) true
                else (System.currentTimeMillis() - state.lastActiveMillis) >= 24L * 60L * 60L * 1000L
            }
            LockPolicy.NEVER -> false
        }
    }

    fun onAppBackgrounded(isChangingConfigs: Boolean) {
        if (isChangingConfigs || isAwaitingExternalActivity) return
        val state = preferencesState.value
        if (state.session == null || !state.deviceSetupCompleted) return
        wasBackgrounded = true
        val hasPendingDrafts = drafts.value.any { !it.isQueuedForSubmit } ||
            _uiState.value.savedFormDraft?.hasContent == true
        if (hasPendingDrafts) {
            ComplianceNotificationJobService.scheduleDraftReminder(getApplication())
        } else {
            ComplianceNotificationJobService.cancelDraftReminder(getApplication())
        }
        when (state.lockPolicy) {
            LockPolicy.ALWAYS -> {
                unlockedInCurrentProcess = false
                prefs.setAppLockedSync(true)
                draftRepo.wipeActiveSessionMediaCache()
                _uiState.update { it.copy(savedFormDraft = null, showResumeReportPrompt = false) }
                viewModelScope.launch { prefs.setManuallyLocked(true) }
            }
            LockPolicy.HOURS_24 -> {
                if (unlockedInCurrentProcess) {
                    viewModelScope.launch { prefs.recordLastActiveTimestamp() }
                }
            }
            LockPolicy.NEVER -> Unit
        }
    }

    fun onAppForegrounded() {
        if (isAwaitingExternalActivity) {
            viewModelScope.launch {
                kotlinx.coroutines.delay(900)
                isAwaitingExternalActivity = false
            }
            return
        }
        val state = preferencesState.value
        val returningFromBackground = wasBackgrounded
        wasBackgrounded = false
        if (state.session != null && state.deviceSetupCompleted) {
            var lockedNow = false
            when (state.lockPolicy) {
                LockPolicy.ALWAYS -> {
                    if (!unlockedInCurrentProcess || prefs.isAppLockedSync()) {
                        unlockedInCurrentProcess = false
                        lockedNow = true
                        prefs.setAppLockedSync(true)
                        draftRepo.wipeActiveSessionMediaCache()
                        _uiState.update { it.copy(savedFormDraft = null, showResumeReportPrompt = false) }
                        viewModelScope.launch { prefs.setManuallyLocked(true) }
                    }
                }
                LockPolicy.HOURS_24 -> {
                    val elapsed = System.currentTimeMillis() - state.lastActiveMillis
                    if (state.lastActiveMillis == 0L || elapsed >= 24L * 60L * 60L * 1000L) {
                        unlockedInCurrentProcess = false
                        lockedNow = true
                        prefs.setAppLockedSync(true)
                        draftRepo.wipeActiveSessionMediaCache()
                        _uiState.update { it.copy(savedFormDraft = null, showResumeReportPrompt = false) }
                        viewModelScope.launch { prefs.setManuallyLocked(true) }
                    }
                }
                LockPolicy.NEVER -> Unit
            }
            if (!lockedNow && returningFromBackground) {
                viewModelScope.launch {
                    refreshSavedFormDraftState(state.session.userId, triggerPrompt = true)
                    evaluateLocalOfflineNotifications(state.session)
                }
            }
        }
        _uiState.update { it.copy(lockCheckNonce = System.currentTimeMillis()) }
    }

    fun completeDeviceSetup(lockPolicy: LockPolicy, enableBiometrics: Boolean) {
        val session = preferencesState.value.session ?: return
        unlockedInCurrentProcess = true
        viewModelScope.launch {
            if (enableBiometrics) {
                val cached = lastVerifiedPassword
                if (cached != null && cached.first == session.email.lowercase()) {
                    prefs.saveBiometricCredential(session.email, cached.second)
                }
            } else {
                prefs.clearBiometricCredential()
            }
            lastVerifiedPassword = null
            prefs.completeDeviceSetup(
                userId = session.userId,
                lockPolicy = lockPolicy,
                biometricsEnabled = enableBiometrics,
                biometricsEmail = if (enableBiometrics) session.email else ""
            )
            draftRepo.warmActiveSessionMediaCache(session.userId)
            refreshSavedFormDraftState(session.userId, triggerPrompt = true)
            notifyMessage("Device security configuration saved.")
        }
    }

    fun updateLockPolicy(policy: LockPolicy) {
        val userId = preferencesState.value.session?.userId ?: return
        unlockedInCurrentProcess = true
        prefs.setAppLockedSync(false)
        viewModelScope.launch {
            prefs.updateLockPolicy(userId, policy)
            prefs.touchLastActive()
            notifyMessage("Lock policy updated to ${policy.title}.")
        }
    }

    fun setBiometricsEnabled(enabled: Boolean) {
        val email = preferencesState.value.session?.email.orEmpty()
        viewModelScope.launch {
            if (enabled) {
                val cached = lastVerifiedPassword
                if (cached != null && cached.first == email.lowercase()) {
                    prefs.saveBiometricCredential(email, cached.second)
                }
            } else {
                prefs.clearBiometricCredential()
            }
            lastVerifiedPassword = null
            prefs.updateBiometrics(enabled, email)
            notifyMessage(if (enabled) "Biometric unlock enabled." else "Biometric unlock disabled.")
        }
    }

    fun unlockApp() {
        unlockedInCurrentProcess = true
        wasBackgrounded = false
        prefs.setAppLockedSync(false)
        val session = preferencesState.value.session
        val userId = session?.userId.orEmpty()
        viewModelScope.launch {
            prefs.touchLastActive()
            if (session != null && userId.isNotBlank()) {
                if (!_uiState.value.hasLoadedCache) {
                    hydrateFromLocalCache(session)
                }
                draftRepo.warmActiveSessionMediaCache(userId)
                refreshSavedFormDraftState(userId, triggerPrompt = true)
                evaluateLocalOfflineNotifications(session)
            }
            ComplianceNotificationJobService.schedulePeriodicSync(getApplication())
            ComplianceNotificationJobService.scheduleEveningReminder(getApplication())
            startForegroundNotificationLoop()
            if (_uiState.value.isOnline && preferencesState.value.supabaseConfig.isConfigured) {
                flushQueuedSubmissionsIfOnline()
                syncLiveSessionOnceIfNeeded()
            }
            _uiState.update { it.copy(lockCheckNonce = System.currentTimeMillis()) }
        }
    }

    fun lockAppNow() {
        unlockedInCurrentProcess = false
        prefs.setAppLockedSync(true)
        draftRepo.wipeActiveSessionMediaCache()
        _uiState.update { it.copy(savedFormDraft = null, showResumeReportPrompt = false) }
        viewModelScope.launch {
            prefs.setManuallyLocked(true)
            _uiState.update { it.copy(lockCheckNonce = System.currentTimeMillis()) }
        }
    }

    // ---------------------------------------------------------------------
    // APPEARANCE & PROFILE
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

    fun uploadProfileAvatar(imageUri: Uri) {
        val state = preferencesState.value
        val session = state.session ?: return
        if (!state.supabaseConfig.isConfigured) {
            notifyMessage("Cloud backend is not configured.", isError = true)
            return
        }
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isLoading = true,
                    compressionLabel = "Resizing profile photo...",
                    compressionProgress = 0.15f
                )
            }
            var activeSession = ensureFreshSession(state.supabaseConfig, session)
            val compRes = MediaCompressor.compressAvatarUri(
                context = getApplication(),
                uri = imageUri,
                onProgress = { p -> _uiState.update { it.copy(compressionProgress = p * 0.7f) } }
            )
            val compressedFile = compRes.getOrNull()?.file
            if (compressedFile == null || !compressedFile.exists()) {
                _uiState.update { it.copy(isLoading = false, compressionLabel = null, compressionProgress = null) }
                notifyMessage(
                    compRes.exceptionOrNull()?.message ?: "Unable to process selected image.",
                    isError = true
                )
                return@launch
            }

            _uiState.update {
                it.copy(compressionLabel = "Uploading profile photo...", compressionProgress = 0.85f)
            }
            val previousAvatar = activeSession.avatarUrl.ifBlank { state.avatarUri }
            val upRes = try {
                var attempt = remoteRepo.uploadProfileAvatar(
                    config = state.supabaseConfig,
                    session = activeSession,
                    avatarFile = compressedFile,
                    previousAvatarPath = previousAvatar
                )
                if (attempt.isFailure && isUploadAuthFailure(attempt.exceptionOrNull())) {
                    val refreshed = ensureFreshSession(state.supabaseConfig, activeSession, force = true)
                    if (refreshed.accessToken.isNotBlank() && refreshed.accessToken != activeSession.accessToken) {
                        activeSession = refreshed
                        attempt = remoteRepo.uploadProfileAvatar(
                            config = state.supabaseConfig,
                            session = activeSession,
                            avatarFile = compressedFile,
                            previousAvatarPath = previousAvatar
                        )
                    }
                }
                attempt
            } finally {
                runCatching { compressedFile.delete() }
            }

            upRes.onSuccess { canonicalObjectKey ->
                val updatedSession = activeSession.copy(avatarUrl = canonicalObjectKey)
                prefs.saveProfileCustomization(null, canonicalObjectKey)
                prefs.saveSession(updatedSession)
                val updatedUsers = _uiState.value.directorateUsers.map { u ->
                    if (u.userId.equals(activeSession.userId, ignoreCase = true)) {
                        u.copy(avatarUrl = canonicalObjectKey)
                    } else u
                }
                _uiState.update { current ->
                    current.copy(
                        isLoading = false,
                        compressionLabel = null,
                        compressionProgress = null,
                        directorateUsers = updatedUsers
                    )
                }
                if (updatedUsers.isNotEmpty()) {
                    offlineCacheRepo.saveUsersOnly(activeSession.userId, updatedUsers)
                }
                notifyMessage("Profile photo updated.")
            }.onFailure { err ->
                _uiState.update { it.copy(isLoading = false, compressionLabel = null, compressionProgress = null) }
                notifyMessage(err.message ?: "Unable to upload profile photo.", isError = true)
            }
        }
    }

    fun removeProfileAvatar() {
        val state = preferencesState.value
        val session = state.session ?: return
        val previousAvatar = session.avatarUrl.ifBlank { state.avatarUri }
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
            if (state.supabaseConfig.isConfigured) {
                val activeSession = ensureFreshSession(state.supabaseConfig, session)
                val res = remoteRepo.removeProfileAvatar(
                    config = state.supabaseConfig,
                    session = activeSession,
                    previousAvatarPath = previousAvatar
                )
                if (res.isFailure) {
                    _uiState.update { it.copy(isLoading = false) }
                    notifyMessage(res.exceptionOrNull()?.message ?: "Unable to remove profile photo.", isError = true)
                    return@launch
                }
                prefs.saveProfileCustomization(null, "")
                prefs.saveSession(activeSession.copy(avatarUrl = ""))
                val updatedUsers = _uiState.value.directorateUsers.map { u ->
                    if (u.userId.equals(activeSession.userId, ignoreCase = true)) {
                        u.copy(avatarUrl = "")
                    } else u
                }
                _uiState.update { current ->
                    current.copy(
                        isLoading = false,
                        directorateUsers = updatedUsers
                    )
                }
                if (updatedUsers.isNotEmpty()) {
                    offlineCacheRepo.saveUsersOnly(activeSession.userId, updatedUsers)
                }
            } else {
                prefs.saveProfileCustomization(null, "")
                prefs.saveSession(session.copy(avatarUrl = ""))
                _uiState.update { it.copy(isLoading = false) }
            }
            notifyMessage("Profile photo removed.")
        }
    }

    fun saveProfileDisplayName(displayName: String) {
        val state = preferencesState.value
        val session = state.session
        val cleanName = displayName.trim()
        if (cleanName.isBlank()) {
            notifyMessage("Display name cannot be empty.", isError = true)
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
            prefs.saveProfileCustomization(cleanName, null)
            if (session != null && state.supabaseConfig.isConfigured) {
                val activeSession = ensureFreshSession(state.supabaseConfig, session)
                val res = remoteRepo.updateDisplayNameOnServer(state.supabaseConfig, activeSession, cleanName)
                if (res.isFailure) {
                    _uiState.update { it.copy(isLoading = false) }
                    notifyMessage(res.exceptionOrNull()?.message ?: "Unable to update display name.", isError = true)
                    return@launch
                }
                prefs.saveSession(activeSession.copy(displayName = cleanName))
                val updatedUsers = _uiState.value.directorateUsers.map { u ->
                    if (u.userId.equals(activeSession.userId, ignoreCase = true)) {
                        u.copy(displayName = cleanName)
                    } else u
                }
                _uiState.update { current ->
                    current.copy(directorateUsers = updatedUsers)
                }
                if (updatedUsers.isNotEmpty()) {
                    offlineCacheRepo.saveUsersOnly(activeSession.userId, updatedUsers)
                }
            }
            _uiState.update { it.copy(isLoading = false) }
            notifyMessage("Profile display name updated.")
        }
    }

    // ---------------------------------------------------------------------
    // OFFLINE-FIRST WORKSPACE CACHE & MINIMAL-EGRESS SYNCHRONIZATION
    // ---------------------------------------------------------------------
    private suspend fun hydrateFromLocalCache(session: UserSession) {
        val cached = offlineCacheRepo.loadWorkspaceCache(session.userId) ?: return
        val scopedCachedReports = if (session.role.isAdminOrAbove) {
            cached.reports
        } else {
            cached.reports.filter { it.reportedBy.equals(session.userId, ignoreCase = true) }
        }
        val myCachedDates = scopedCachedReports
            .filter { it.reportedBy.equals(session.userId, ignoreCase = true) }
            .flatMap { r -> listOf(r.createdAt.take(10), r.incidentDate.take(10)) }
        prefs.syncReportActivityDates(session.userId, myCachedDates, AcademicWeekEngine.todayIso())

        val seedKeys = buildList {
            scopedCachedReports.forEach { r ->
                add("new_sub_${r.id}")
                if (r.status == ReportResolutionStatus.ACTION_REQUIRED) add("action_req_${r.id}_${r.status.key}")
                if (r.status == ReportResolutionStatus.ACCEPTED) add("accepted_${r.id}_${r.status.key}")
            }
        }
        ComplianceNotificationHelper.seedSeenKeys(getApplication(), seedKeys)
        knownReportSnapshots = scopedCachedReports.associate { it.id to it.status }
        initialSyncDone = true
        lastReportFingerprint = cached.lastReportFingerprint
        lastCatalogSyncAtMs = cached.lastCatalogSyncAtMs

        _uiState.update { current ->
            val resolvedSettings = cached.systemSettings ?: current.systemSettings
            val pendingId = current.pendingNavigationReportId
            val targetDetail = if (!pendingId.isNullOrBlank()) {
                scopedCachedReports.firstOrNull { it.id == pendingId } ?: current.selectedReportForDetail
            } else {
                current.selectedReportForDetail
            }
            current.copy(
                systemSettings = resolvedSettings,
                selectedTerm = if (current.reports.isEmpty()) resolvedSettings.activeTerm else current.selectedTerm,
                reports = scopedCachedReports,
                staffList = cached.staffList.ifEmpty { current.staffList },
                classes = cached.classes.ifEmpty { current.classes },
                subjects = cached.subjects.ifEmpty { current.subjects },
                serverCustomChecks = cached.serverCustomChecks.ifEmpty { current.serverCustomChecks },
                directorateUsers = cached.directorateUsers.ifEmpty { current.directorateUsers },
                termSnapshots = cached.termSnapshots.ifEmpty { current.termSnapshots },
                storageProviderConfig = cached.storageProviderConfig ?: current.storageProviderConfig,
                mobileAppConfig = cached.mobileAppConfig ?: current.mobileAppConfig,
                selectedReportForDetail = targetDetail,
                pendingNavigationReportId = if (targetDetail?.id == pendingId) null else pendingId,
                lastSyncedAtMillis = cached.lastReportsSyncAtMs.coerceAtLeast(cached.lastFullSyncAtMs),
                hasLoadedCache = true
            )
        }
    }

    private suspend fun evaluateLocalOfflineNotifications(session: UserSession) {
        val currentDrafts = draftRepo.listAllDraftsOnce(session.userId, materializeMedia = false)
        val composerDraft = draftRepo.loadComposerFormDraft(session.userId)?.takeIf { it.hasContent }
        ComplianceNotificationHelper.notifyDraftReminderIfDue(
            context = getApplication(),
            userId = session.userId,
            drafts = currentDrafts,
            unfinishedFormDraft = composerDraft
        )
        val todayIso = AcademicWeekEngine.todayIso()
        val cachedDates = offlineCacheRepo.getLatestUserReportDatesOffline(session.userId)
        if (cachedDates.isNotEmpty()) {
            prefs.syncReportActivityDates(session.userId, cachedDates, todayIso)
        }
        val (lastDate, firstDate) = prefs.getReportTrackingSnapshot(session.userId, todayIso)
        ComplianceNotificationHelper.notifyEveningStandardReminderIfDue(
            context = getApplication(),
            userId = session.userId,
            role = session.role,
            hasAnyDraft = currentDrafts.isNotEmpty() || composerDraft != null,
            lastSubmittedDateIso = lastDate,
            firstTrackingDateIso = firstDate,
            forceHourCheck = true
        )
    }

    private fun syncLiveSessionOnceIfNeeded() {
        if (hasPerformedSessionLiveSync) return
        val state = preferencesState.value
        val session = state.session ?: return
        val config = state.supabaseConfig
        if (!config.isConfigured || !_uiState.value.isOnline) return

        viewModelScope.launch {
            if (hasPerformedSessionLiveSync) return@launch
            hasPerformedSessionLiveSync = true
            syncWorkspaceInternal(forceFull = false, silent = true)
        }
    }

    private suspend fun checkForUpdatesAndSyncDelta(silent: Boolean = true) {
        val state = preferencesState.value
        val session = state.session ?: return
        val config = state.supabaseConfig
        if (!config.isConfigured || !_uiState.value.isOnline) return

        val activeSession = ensureFreshSession(config, session)
        val unreadNotifications = remoteRepo.fetchUnreadNotifications(config, activeSession)
        val hasReportNotification = unreadNotifications.any {
            val t = it.type.uppercase()
            t == "NEW_SUBMISSION" || t == "ACTION_REQUIRED" || t == "ACCEPTED"
        }
        dispatchServerNotifications(config, activeSession, unreadNotifications)

        val signal = remoteRepo.fetchReportSyncSignal(config, activeSession).getOrNull()
        val shouldFetchReports = _uiState.value.reports.isEmpty() ||
            hasReportNotification ||
            (signal != null && signal.fingerprint != lastReportFingerprint)

        if (!shouldFetchReports) {
            return
        }

        val reportsRes = remoteRepo.fetchReports(config, activeSession)
        val fetchedReports = reportsRes.getOrNull() ?: return
        val myServerDates = fetchedReports
            .filter { it.reportedBy.equals(activeSession.userId, ignoreCase = true) }
            .flatMap { r -> listOf(r.createdAt.take(10), r.incidentDate.take(10)) }
        prefs.syncReportActivityDates(activeSession.userId, myServerDates, AcademicWeekEngine.todayIso())

        val scopedReports = if (activeSession.role.isAdminOrAbove) {
            fetchedReports
        } else {
            fetchedReports.filter { it.reportedBy.equals(activeSession.userId, ignoreCase = true) }
        }
        processReportDiffNotifications(activeSession, scopedReports)

        val nowMs = System.currentTimeMillis()
        val updatedFingerprint = signal?.fingerprint ?: lastReportFingerprint
        lastReportFingerprint = updatedFingerprint
        offlineCacheRepo.saveReportsOnly(
            userId = activeSession.userId,
            reports = scopedReports,
            syncedAtMs = nowMs,
            fingerprint = updatedFingerprint
        )

        _uiState.update { current ->
            val pendingId = current.pendingNavigationReportId
            val targetDetail = if (!pendingId.isNullOrBlank()) {
                scopedReports.firstOrNull { it.id == pendingId } ?: current.selectedReportForDetail
            } else {
                current.selectedReportForDetail
            }
            current.copy(
                reports = scopedReports,
                selectedReportForDetail = targetDetail,
                pendingNavigationReportId = if (targetDetail?.id == pendingId) null else pendingId,
                lastSyncedAtMillis = nowMs,
                hasLoadedCache = true
            )
        }
        if (!silent) {
            notifyMessage("Compliance updates synced.")
        }
    }

    private suspend fun persistReportsWriteThrough(
        session: UserSession,
        updatedReports: List<ComplianceReport>,
        config: SupabaseConfig
    ) {
        val nowMs = System.currentTimeMillis()
        val updatedSignal = if (_uiState.value.isOnline && config.isConfigured) {
            remoteRepo.fetchReportSyncSignal(config, session).getOrNull()?.fingerprint
        } else null
        if (!updatedSignal.isNullOrBlank()) {
            lastReportFingerprint = updatedSignal
        }
        offlineCacheRepo.saveReportsOnly(
            userId = session.userId,
            reports = updatedReports,
            syncedAtMs = nowMs,
            fingerprint = updatedSignal
        )
        _uiState.update { it.copy(lastSyncedAtMillis = nowMs, hasLoadedCache = true) }
    }

    fun refreshAllData(silent: Boolean = false) {
        val state = preferencesState.value
        val session = state.session ?: return
        val config = state.supabaseConfig
        if (!config.isConfigured) return
        if (!_uiState.value.isOnline) {
            if (!silent) {
                notifyMessage("Offline mode — viewing cached records. Connect to sync new updates.")
            }
            return
        }

        viewModelScope.launch {
            syncWorkspaceInternal(forceFull = !silent, silent = silent)
        }
    }

    private suspend fun syncWorkspaceInternal(forceFull: Boolean, silent: Boolean) {
        val state = preferencesState.value
        val session = state.session ?: return
        val config = state.supabaseConfig
        if (!config.isConfigured || !_uiState.value.isOnline) return

        _uiState.update { it.copy(isRefreshing = true, isLoading = !silent) }
        val activeSession = ensureFreshSession(config, session)
        val nowMs = System.currentTimeMillis()
        val currentSnapshot = _uiState.value

        val needCatalogSync = forceFull ||
            currentSnapshot.staffList.isEmpty() ||
            (nowMs - lastCatalogSyncAtMs) >= catalogTtlMs ||
            !currentSnapshot.hasLoadedCache

        val notificationsDeferred = viewModelScope.async {
            remoteRepo.fetchUnreadNotifications(config, activeSession)
        }
        val signalDeferred = viewModelScope.async {
            remoteRepo.fetchReportSyncSignal(config, activeSession).getOrNull()
        }

        val unreadNotifications = notificationsDeferred.await()
        val hasReportNotification = unreadNotifications.any {
            val t = it.type.uppercase()
            t == "NEW_SUBMISSION" || t == "ACTION_REQUIRED" || t == "ACCEPTED"
        }
        dispatchServerNotifications(config, activeSession, unreadNotifications)

        val signal = signalDeferred.await()
        val needReportFetch = forceFull ||
            currentSnapshot.reports.isEmpty() ||
            hasReportNotification ||
            signal == null ||
            signal.fingerprint != lastReportFingerprint

        val reportsDeferred = viewModelScope.async {
            if (needReportFetch) remoteRepo.fetchReports(config, activeSession)
            else Result.success(currentSnapshot.reports)
        }
        val settingsDeferred = viewModelScope.async {
            if (needCatalogSync) remoteRepo.fetchSettings(config, activeSession.accessToken)
            else currentSnapshot.systemSettings
        }
        val staffDeferred = viewModelScope.async {
            if (needCatalogSync) remoteRepo.fetchStaff(config, activeSession.accessToken)
            else currentSnapshot.staffList
        }
        val classesDeferred = viewModelScope.async {
            if (needCatalogSync) remoteRepo.fetchClassesLive(config, activeSession.accessToken)
            else null
        }
        val subjectsDeferred = viewModelScope.async {
            if (needCatalogSync) remoteRepo.fetchSubjectsLive(config, activeSession.accessToken)
            else null
        }
        val checksDeferred = viewModelScope.async {
            if (needCatalogSync) remoteRepo.fetchComplianceChecks(config, activeSession.accessToken)
            else currentSnapshot.serverCustomChecks
        }
        val profileDeferred = viewModelScope.async {
            remoteRepo.fetchCurrentUserProfile(config, activeSession)
        }
        val usersDeferred = viewModelScope.async {
            if (!activeSession.role.isAdminOrAbove) {
                emptyList()
            } else if (needCatalogSync || currentSnapshot.directorateUsers.isEmpty()) {
                remoteRepo.fetchDirectorateUsers(config, activeSession.accessToken, activeSession)
            } else {
                currentSnapshot.directorateUsers
            }
        }
        val storageProviderDeferred = viewModelScope.async {
            if (needCatalogSync || currentSnapshot.storageProviderConfig == null) {
                runCatching { remoteRepo.fetchStorageProviderConfig(config, activeSession.accessToken) }.getOrNull()
            } else {
                currentSnapshot.storageProviderConfig
            }
        }
        val mobileAppConfigDeferred = viewModelScope.async {
            if (needCatalogSync || currentSnapshot.mobileAppConfig == null) {
                runCatching { remoteRepo.fetchMobileAppConfig(config, activeSession.accessToken) }.getOrNull()
            } else {
                currentSnapshot.mobileAppConfig
            }
        }
        val snapshotsDeferred = viewModelScope.async {
            if (needCatalogSync || currentSnapshot.termSnapshots.isEmpty()) {
                runCatching { remoteRepo.fetchTermSnapshots(config, activeSession.accessToken) }.getOrDefault(emptyList())
            } else {
                currentSnapshot.termSnapshots
            }
        }

        val settings = settingsDeferred.await()
        val reportsRes = reportsDeferred.await()
        val staff = staffDeferred.await()
        val classesResult = classesDeferred.await()
        val subjectsResult = subjectsDeferred.await()
        val classesSynced = classesResult?.isSuccess ?: currentSnapshot.classesSyncedFromSupabase
        val subjectsSynced = subjectsResult?.isSuccess ?: currentSnapshot.subjectsSyncedFromSupabase
        val classes = classesResult?.getOrNull()?.takeIf { it.isNotEmpty() }
            ?: currentSnapshot.classes.ifEmpty { ComplianceTaxonomy.defaultClasses }
        val subjects = subjectsResult?.getOrNull()?.takeIf { it.isNotEmpty() }
            ?: currentSnapshot.subjects.ifEmpty { ComplianceTaxonomy.defaultSubjects }
        val checks = checksDeferred.await()
        val fetchedProfile = profileDeferred.await()
        val users = usersDeferred.await()
        val storageProviderCfg = storageProviderDeferred.await()
        val mobileAppCfg = mobileAppConfigDeferred.await()
        val fetchedSnapshots = snapshotsDeferred.await()

        fetchedProfile.onSuccess { (serverName, serverAvatar) ->
            val resolvedName = serverName.ifBlank { activeSession.displayName }
            val avatarChanged = serverAvatar != state.avatarUri || serverAvatar != activeSession.avatarUrl
            val nameChanged = serverName.isNotBlank() && serverName != state.customDisplayName
            if (avatarChanged || nameChanged) {
                prefs.saveProfileCustomization(
                    displayName = if (serverName.isNotBlank()) serverName else null,
                    avatarUri = serverAvatar
                )
                prefs.saveSession(
                    activeSession.copy(
                        displayName = resolvedName,
                        avatarUrl = serverAvatar
                    )
                )
            }
        }

        val fetchedReports = reportsRes.getOrElse { currentSnapshot.reports }
        val myServerDates = fetchedReports
            .filter { it.reportedBy.equals(activeSession.userId, ignoreCase = true) }
            .flatMap { r -> listOf(r.createdAt.take(10), r.incidentDate.take(10)) }
        prefs.syncReportActivityDates(activeSession.userId, myServerDates, AcademicWeekEngine.todayIso())

        val scopedReports = if (activeSession.role.isAdminOrAbove) {
            fetchedReports
        } else {
            fetchedReports.filter { it.reportedBy.equals(activeSession.userId, ignoreCase = true) }
        }

        processReportDiffNotifications(activeSession, scopedReports)
        evaluateLocalOfflineNotifications(activeSession)

        val effectiveFingerprint = signal?.fingerprint ?: lastReportFingerprint
        lastReportFingerprint = effectiveFingerprint
        if (needCatalogSync) {
            lastCatalogSyncAtMs = nowMs
        }
        val finalSnapshots = fetchedSnapshots.ifEmpty { currentSnapshot.termSnapshots }
        val finalStorageCfg = storageProviderCfg ?: currentSnapshot.storageProviderConfig
        val finalMobileCfg = mobileAppCfg ?: currentSnapshot.mobileAppConfig
        val finalStaff = staff.ifEmpty { currentSnapshot.staffList }
        val finalUsers = users.ifEmpty { currentSnapshot.directorateUsers }

        offlineCacheRepo.saveFullWorkspace(
            userId = activeSession.userId,
            reports = scopedReports,
            staffList = finalStaff,
            classes = classes,
            subjects = subjects,
            serverCustomChecks = checks,
            directorateUsers = finalUsers,
            systemSettings = settings,
            termSnapshots = finalSnapshots,
            storageProviderConfig = finalStorageCfg,
            mobileAppConfig = finalMobileCfg,
            lastFullSyncAtMs = nowMs,
            lastReportsSyncAtMs = if (needReportFetch) nowMs else currentSnapshot.lastSyncedAtMillis.coerceAtLeast(nowMs),
            lastCatalogSyncAtMs = lastCatalogSyncAtMs,
            lastReportFingerprint = effectiveFingerprint
        )

        hasPerformedSessionLiveSync = true
        _uiState.update { current ->
            val newTerm = if (current.selectedTerm.isBlank()) settings.activeTerm else current.selectedTerm
            val pendingId = current.pendingNavigationReportId
            val targetDetail = if (!pendingId.isNullOrBlank()) {
                scopedReports.firstOrNull { it.id == pendingId } ?: current.selectedReportForDetail
            } else {
                current.selectedReportForDetail
            }
            current.copy(
                isRefreshing = false,
                isLoading = false,
                systemSettings = settings,
                selectedTerm = if (current.reports.isEmpty()) settings.activeTerm else newTerm,
                reports = scopedReports,
                staffList = finalStaff,
                classes = classes,
                subjects = subjects,
                classesSyncedFromSupabase = classesSynced,
                subjectsSyncedFromSupabase = subjectsSynced,
                serverCustomChecks = checks,
                directorateUsers = finalUsers,
                selectedReportForDetail = targetDetail,
                pendingNavigationReportId = if (targetDetail?.id == pendingId) null else pendingId,
                storageProviderConfig = finalStorageCfg,
                mobileAppConfig = finalMobileCfg,
                termSnapshots = finalSnapshots,
                lastSyncedAtMillis = nowMs,
                hasLoadedCache = true
            )
        }
    }

    private suspend fun dispatchServerNotifications(
        config: SupabaseConfig,
        session: UserSession,
        notifications: List<AppNotificationRecord>
    ) {
        if (notifications.isEmpty()) return
        val ctx = getApplication<Application>()
        notifications.forEach { n ->
            when (n.type.uppercase()) {
                "ACTION_REQUIRED" -> ComplianceNotificationHelper.notifyActionRequired(
                    context = ctx,
                    dedupKey = n.reportId ?: n.id,
                    reportId = n.reportId,
                    reportNumber = n.reportNumber.orEmpty(),
                    complianceCheck = n.body
                )
                "ACCEPTED" -> ComplianceNotificationHelper.notifyAccepted(
                    context = ctx,
                    dedupKey = n.reportId ?: n.id,
                    reportId = n.reportId,
                    reportNumber = n.reportNumber.orEmpty(),
                    complianceCheck = n.body
                )
                "NEW_SUBMISSION" -> if (session.role.isSuperAdmin) {
                    ComplianceNotificationHelper.notifyNewSubmissionForAdmin(
                        context = ctx,
                        dedupKey = n.reportId ?: n.id,
                        reportId = n.reportId,
                        reporterName = n.actorName
                    )
                }
                else -> ComplianceNotificationHelper.notifyCustomServerAlert(
                    context = ctx,
                    dedupKey = n.id,
                    title = n.title,
                    body = n.body,
                    targetTab = if (session.role.isAdminOrAbove) "reports" else "my-exceptions",
                    reportId = n.reportId
                )
            }
            remoteRepo.markNotificationRead(config, session.accessToken, n.id)
        }
    }

    private fun processReportDiffNotifications(session: UserSession, reports: List<ComplianceReport>) {
        val ctx = getApplication<Application>()
        val previous = knownReportSnapshots
        if (!initialSyncDone || previous == null) {
            // Seed existing reports so initial app boot doesn't flood user with historical alerts
            val seedKeys = buildList {
                reports.forEach { r ->
                    add("new_sub_${r.id}")
                    if (r.status == ReportResolutionStatus.ACTION_REQUIRED) add("action_req_${r.id}_${r.status.key}")
                    if (r.status == ReportResolutionStatus.ACCEPTED) add("accepted_${r.id}_${r.status.key}")
                }
            }
            ComplianceNotificationHelper.seedSeenKeys(ctx, seedKeys)
            knownReportSnapshots = reports.associate { it.id to it.status }
            initialSyncDone = true
            return
        }

        reports.forEach { report ->
            val prevStatus = previous[report.id]
            val isMine = report.reportedBy.equals(session.userId, ignoreCase = true)

            if (session.role.isSuperAdmin && prevStatus == null && !isMine) {
                ComplianceNotificationHelper.notifyNewSubmissionForAdmin(
                    context = ctx,
                    dedupKey = report.id,
                    reportId = report.id,
                    reporterName = report.reporterName,
                    complianceCheck = report.complianceCheck
                )
            }

            if (isMine && prevStatus != null && prevStatus != report.status) {
                when (report.status) {
                    ReportResolutionStatus.ACTION_REQUIRED -> {
                        ComplianceNotificationHelper.notifyActionRequired(
                            context = ctx,
                            dedupKey = "${report.id}_${report.status.key}",
                            reportId = report.id,
                            reportNumber = report.reportNumber,
                            complianceCheck = report.complianceCheck
                        )
                    }
                    ReportResolutionStatus.ACCEPTED -> {
                        ComplianceNotificationHelper.notifyAccepted(
                            context = ctx,
                            dedupKey = "${report.id}_${report.status.key}",
                            reportId = report.id,
                            reportNumber = report.reportNumber,
                            complianceCheck = report.complianceCheck
                        )
                    }
                    else -> Unit
                }
            }
        }
        knownReportSnapshots = reports.associate { it.id to it.status }
    }

    private suspend fun ensureFreshSession(
        config: SupabaseConfig,
        current: UserSession,
        force: Boolean = false
    ): UserSession {
        val refreshed = remoteRepo.refreshSession(config, current, force = force)
        return refreshed.getOrNull()?.also { prefs.saveSession(it) } ?: current
    }

    private fun isUploadAuthFailure(err: Throwable?): Boolean {
        val msg = err?.message.orEmpty()
        return msg.contains("401", ignoreCase = true) ||
            msg.contains("Unauthorized", ignoreCase = true) ||
            msg.contains("Authentication rejected", ignoreCase = true) ||
            msg.contains("Session expired", ignoreCase = true)
    }

    // ---------------------------------------------------------------------
    // OFFLINE DRAFTS (USER-ISOLATED MULTI-MEDIA)
    // ---------------------------------------------------------------------
    fun saveOfflineDraftFile(title: String, notes: String, file: File?, mediaType: String, mediaName: String?) {
        val userId = preferencesState.value.session?.userId.orEmpty()
        if (userId.isBlank()) return
        viewModelScope.launch {
            draftRepo.saveDraft(userId, title, notes, file, mediaType, mediaName)
            notifyMessage("Saved to Offline Drafts.")
        }
    }

    fun saveOfflineDraftUri(title: String, notes: String, uri: Uri, mediaType: String) {
        val userId = preferencesState.value.session?.userId.orEmpty()
        if (userId.isBlank()) return
        viewModelScope.launch {
            draftRepo.saveDraftFromUri(userId, title, notes, uri, mediaType)
            notifyMessage("Captured attachment saved to Offline Drafts.")
        }
    }

    private fun canAppendDraftMedia(draftId: String, mediaType: String): Boolean {
        val draft = drafts.value.firstOrNull { it.id == draftId } ?: return true
        val existing = if (draft.mediaItems.isNotEmpty()) {
            draft.mediaItems
        } else if (!draft.mediaPath.isNullOrBlank()) {
            listOf(DraftMediaItem("primary", draft.mediaPath, draft.mediaType, ""))
        } else {
            emptyList()
        }
        val imageCount = existing.count { it.mediaType.equals("image", true) }
        val videoCount = existing.count { it.mediaType.equals("video", true) }
        if (mediaType.equals("image", true) && imageCount >= MediaUploadLimits.MAX_IMAGES_PER_REPORT) {
            notifyMessage("Maximum ${MediaUploadLimits.MAX_IMAGES_PER_REPORT} images allowed per exception draft.", isError = true)
            return false
        }
        if (mediaType.equals("video", true) && videoCount >= MediaUploadLimits.MAX_VIDEOS_PER_REPORT) {
            notifyMessage("Maximum ${MediaUploadLimits.MAX_VIDEOS_PER_REPORT} videos allowed per exception draft.", isError = true)
            return false
        }
        return true
    }

    fun addMediaFileToDraft(draftId: String, file: File, mediaType: String) {
        val userId = preferencesState.value.session?.userId.orEmpty()
        if (userId.isBlank()) return
        if (!canAppendDraftMedia(draftId, mediaType)) return
        viewModelScope.launch {
            draftRepo.addMediaFileToDraft(userId, draftId, file, mediaType)
            notifyMessage("Evidence added to draft.")
        }
    }

    fun addMediaUriToDraft(draftId: String, uri: Uri, mediaType: String) {
        val userId = preferencesState.value.session?.userId.orEmpty()
        if (userId.isBlank()) return
        if (!canAppendDraftMedia(draftId, mediaType)) return
        viewModelScope.launch {
            draftRepo.addMediaUriToDraft(userId, draftId, uri, mediaType)
            notifyMessage("Evidence added to draft.")
        }
    }

    fun removeMediaItemFromDraft(draftId: String, mediaId: String) {
        val userId = preferencesState.value.session?.userId.orEmpty()
        if (userId.isBlank()) return
        viewModelScope.launch {
            draftRepo.removeMediaItemFromDraft(userId, draftId, mediaId)
        }
    }

    fun saveFullFormOfflineDraft(
        existingDraftId: String?,
        formDraft: ReportFormDraft,
        attachments: List<ReportEvidenceAttachment>,
        onComplete: () -> Unit = {}
    ) {
        val userId = preferencesState.value.session?.userId.orEmpty()
        if (userId.isBlank()) return
        val wasStandardMode = _uiState.value.reportFormMode == ReportFormMode.STANDARD
        _uiState.update {
            it.copy(
                isLoading = true,
                showReportForm = false,
                reportFormMode = ReportFormMode.STANDARD,
                editingReport = null,
                convertingDraft = null,
                convertingDraftMedia = emptyList(),
                savedFormDraft = if (wasStandardMode) null else it.savedFormDraft,
                showResumeReportPrompt = if (wasStandardMode) false else it.showResumeReportPrompt,
                feedbackMessage = null,
                isErrorFeedback = false
            )
        }
        viewModelScope.launch {
            try {
                draftRepo.saveFullFormDraft(
                    userId = userId,
                    existingDraftId = existingDraftId,
                    formDraft = formDraft,
                    attachments = attachments,
                    queueForAutoSubmit = false
                )
                if (wasStandardMode) {
                    draftRepo.clearComposerFormDraft(userId)
                }
                _uiState.update { it.copy(isLoading = false) }
                notifyMessage("Saved exception form to Offline Drafts.")
                onComplete()
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                _uiState.update { it.copy(isLoading = false) }
                notifyMessage(t.message ?: "Unable to save offline draft.", isError = true)
            }
        }
    }

    fun queueReportForAutoSubmit(
        division: ComplianceDivision,
        targetType: String,
        staff: StaffMember?,
        classroom: Classroom?,
        subject: SubjectItem?,
        operationScope: String,
        specificSubjectText: String,
        assignedLocation: String,
        check: ComplianceCheck?,
        incidentDate: String,
        exceptionText: String,
        effectText: String,
        attachments: List<ReportEvidenceAttachment>,
        sourceDraft: OfflineDraft?,
        isGroupReport: Boolean = false,
        groupMembers: List<GroupReportMember> = emptyList(),
        onComplete: () -> Unit = {}
    ) {
        val userId = preferencesState.value.session?.userId.orEmpty()
        if (userId.isBlank()) return

        val imageCount = attachments.count { it.mediaType.equals("image", ignoreCase = true) }
        val videoCount = attachments.count { it.mediaType.equals("video", ignoreCase = true) }
        if (imageCount > MediaUploadLimits.MAX_IMAGES_PER_REPORT) {
            notifyMessage("Maximum ${MediaUploadLimits.MAX_IMAGES_PER_REPORT} images allowed per exception.", isError = true)
            return
        }
        if (videoCount > MediaUploadLimits.MAX_VIDEOS_PER_REPORT) {
            notifyMessage("Maximum ${MediaUploadLimits.MAX_VIDEOS_PER_REPORT} videos allowed per exception.", isError = true)
            return
        }

        val uiSnapshot = _uiState.value
        val isGroupSubmission = division == ComplianceDivision.ACADEMIC && isGroupReport && groupMembers.isNotEmpty()
        val normalizedMembers = if (isGroupSubmission) {
            GroupReportHelpers.normalizeMembers(
                members = groupMembers,
                staffRoster = uiSnapshot.staffList,
                classes = uiSnapshot.classes,
                subjects = uiSnapshot.subjects
            )
        } else {
            emptyList()
        }
        val resolvedStaff = when {
            isGroupSubmission -> null
            division == ComplianceDivision.CDS -> null
            staff != null && isUuid(staff.id) -> staff
            staff != null -> uiSnapshot.staffList.firstOrNull {
                isUuid(it.id) && (
                    (staff.staffCode.isNotBlank() && it.staffCode.equals(staff.staffCode, true)) ||
                        it.name.equals(staff.name, true)
                    )
            } ?: staff
            else -> null
        }
        val resolvedClass = if (isGroupSubmission) null else classroom?.let { cls ->
            if (cls.id.equals("NONE", true) || cls.name.equals("None", true)) ComplianceTaxonomy.noneClassroom
            else if (isUuid(cls.id)) cls
            else uiSnapshot.classes.firstOrNull { isUuid(it.id) && it.name.equals(cls.name, true) } ?: cls
        }
        val resolvedSubject = if (isGroupSubmission) null else subject?.let { subj ->
            if (isUuid(subj.id)) subj else uiSnapshot.subjects.firstOrNull { isUuid(it.id) && it.name.equals(subj.name, true) } ?: subj
        }

        val draftPayload = ReportFormDraft(
            divisionKey = division.key,
            targetType = if (isGroupSubmission) "division" else targetType,
            staffId = resolvedStaff?.id,
            staffCode = if (isGroupSubmission) "GROUP (${normalizedMembers.size})" else resolvedStaff?.staffCode,
            staffName = if (isGroupSubmission) normalizedMembers.joinToString(", ") { it.staffName } else resolvedStaff?.name,
            classId = resolvedClass?.id,
            className = if (isGroupSubmission) normalizedMembers.joinToString(", ") { it.className } else resolvedClass?.name,
            subjectId = resolvedSubject?.id,
            subjectName = if (isGroupSubmission) normalizedMembers.joinToString(", ") { it.subjectName.ifBlank { "—" } } else resolvedSubject?.name,
            operationScope = operationScope,
            opPersonOrLocation = assignedLocation.ifBlank { specificSubjectText },
            studentNamesArm = if (division == ComplianceDivision.DISCIPLINE) specificSubjectText else "",
            checkId = check?.id,
            checkName = check?.name,
            incidentDate = incidentDate.ifBlank { AcademicWeekEngine.todayIso() },
            exceptionText = exceptionText.trim(),
            effectText = effectText.trim(),
            sourceDraftId = sourceDraft?.id,
            hasUserEdited = true,
            updatedAtMillis = System.currentTimeMillis(),
            isGroupReport = isGroupSubmission,
            groupMembers = normalizedMembers
        )

        _uiState.update {
            it.copy(
                isLoading = true,
                showReportForm = false,
                reportFormMode = ReportFormMode.STANDARD,
                editingReport = null,
                convertingDraft = null,
                convertingDraftMedia = emptyList(),
                savedFormDraft = null,
                showResumeReportPrompt = false,
                feedbackMessage = null,
                isErrorFeedback = false
            )
        }

        viewModelScope.launch {
            try {
                draftRepo.saveFullFormDraft(
                    userId = userId,
                    existingDraftId = sourceDraft?.id,
                    formDraft = draftPayload,
                    attachments = attachments,
                    queueForAutoSubmit = true
                )
                draftRepo.clearComposerFormDraft(userId)
                ComplianceNotificationJobService.scheduleAutoSubmitJob(getApplication())
                _uiState.update { it.copy(isLoading = false) }
                notifyMessage("Exception queued. It will submit automatically once you are back online.")
                if (_uiState.value.isOnline) {
                    flushQueuedSubmissionsIfOnline()
                }
                onComplete()
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                _uiState.update { it.copy(isLoading = false) }
                notifyMessage(t.message ?: "Unable to queue exception.", isError = true)
            }
        }
    }

    fun cancelQueuedDraft(draftId: String) {
        val userId = preferencesState.value.session?.userId.orEmpty()
        if (userId.isBlank()) return
        viewModelScope.launch {
            draftRepo.setDraftQueuedState(userId, draftId, queued = false)
            notifyMessage("Moved back to Offline Drafts.")
        }
    }

    fun deleteDraft(draftId: String) {
        val userId = preferencesState.value.session?.userId.orEmpty()
        if (userId.isBlank()) return
        viewModelScope.launch {
            draftRepo.deleteDraft(userId, draftId, deleteMediaFile = true)
            notifyMessage("Draft removed.")
        }
    }

    // ---------------------------------------------------------------------
    // IN-PROGRESS REPORT COMPOSER AUTO-DRAFT & RESUME PROMPT
    // ---------------------------------------------------------------------
    fun saveInProgressReportDraft(draft: ReportFormDraft) {
        val userId = preferencesState.value.session?.userId.orEmpty()
        if (userId.isBlank()) return
        val normalized = draft.copy(updatedAtMillis = System.currentTimeMillis())
        _uiState.update { it.copy(savedFormDraft = if (normalized.hasContent) normalized else null) }
        viewModelScope.launch {
            if (normalized.hasContent) {
                draftRepo.saveComposerFormDraft(userId, normalized)
            } else {
                draftRepo.clearComposerFormDraft(userId)
            }
        }
    }

    fun dismissResumeReportPrompt() {
        // Hide ONLY the popup card; preserve savedFormDraft & encrypted disk backup.
        _uiState.update { it.copy(showResumeReportPrompt = false) }
    }

    fun resumeSavedReportDraft() {
        _uiState.update {
            it.copy(
                showResumeReportPrompt = false,
                showReportForm = true,
                reportFormMode = ReportFormMode.STANDARD,
                editingReport = null,
                convertingDraft = null,
                convertingDraftMedia = emptyList()
            )
        }
    }

    fun clearInProgressReportDraft() {
        val userId = preferencesState.value.session?.userId.orEmpty()
        _uiState.update { it.copy(savedFormDraft = null, showResumeReportPrompt = false) }
        if (userId.isBlank()) return
        viewModelScope.launch {
            draftRepo.clearComposerFormDraft(userId)
            notifyMessage("Report entries cleared.")
        }
    }

    suspend fun stageReportMediaFile(file: File): String? {
        val userId = preferencesState.value.session?.userId.orEmpty()
        if (userId.isBlank()) return file.absolutePath
        return draftRepo.stageComposerMediaFile(userId, file) ?: file.absolutePath
    }

    suspend fun stageReportMediaUri(uri: Uri): Pair<String, String>? {
        val userId = preferencesState.value.session?.userId.orEmpty()
        if (userId.isBlank()) return null
        return draftRepo.stageComposerMediaUri(userId, uri)
    }

    // ---------------------------------------------------------------------
    // REPORTS CRUD & MODERATION
    // ---------------------------------------------------------------------
    fun submitReport(
        existingReport: ComplianceReport?,
        division: ComplianceDivision,
        targetType: String,
        staff: StaffMember?,
        classroom: Classroom?,
        subject: SubjectItem?,
        operationScope: String,
        specificSubjectText: String,
        assignedLocation: String,
        check: ComplianceCheck?,
        incidentDate: String,
        exceptionText: String,
        effectText: String,
        attachments: List<ReportEvidenceAttachment> = emptyList(),
        localFile: File? = null,
        pickedUri: Uri? = null,
        evidenceType: String = "none",
        evidenceName: String? = null,
        sourceDraft: OfflineDraft? = null,
        cleanDraftMediaOnComplete: Boolean = true,
        draftMediaItems: List<DraftMediaItem> = emptyList(),
        isGroupReport: Boolean = false,
        groupMembers: List<GroupReportMember> = emptyList(),
        onComplete: () -> Unit = {}
    ) {
        val state = preferencesState.value
        val session = state.session ?: return
        val config = state.supabaseConfig

        val isSuperAdmin = session.role.isSuperAdmin
        val isMine = existingReport?.reportedBy?.equals(session.userId, ignoreCase = true) == true
        if (existingReport != null && !isSuperAdmin && !isMine) {
            notifyMessage("Only Super Admins can edit another officer's exception.", isError = true)
            return
        }
        if (existingReport != null && existingReport.isReviewedFinal && !isSuperAdmin) {
            notifyMessage("Accepted or rejected exceptions are locked and cannot be edited.", isError = true)
            return
        }

        // Normalize into unified attachment list so create & edit share the same exact validation + upload pipeline
        val resolvedAttachments: List<ReportEvidenceAttachment> = when {
            attachments.isNotEmpty() -> attachments
            draftMediaItems.isNotEmpty() -> draftMediaItems.map {
                ReportEvidenceAttachment(
                    id = it.id,
                    pathOrUri = it.pathOrUri,
                    mediaType = it.mediaType.ifBlank { "image" },
                    displayName = File(it.pathOrUri).name.ifBlank { it.mediaType },
                    isExistingCloud = false
                )
            }
            localFile != null && localFile.exists() -> listOf(
                ReportEvidenceAttachment(
                    id = "att_local_${localFile.name}",
                    pathOrUri = localFile.absolutePath,
                    mediaType = evidenceType.ifBlank { "image" },
                    displayName = evidenceName ?: localFile.name,
                    isExistingCloud = false
                )
            )
            pickedUri != null -> listOf(
                ReportEvidenceAttachment(
                    id = "att_uri_${pickedUri.hashCode()}",
                    pathOrUri = pickedUri.toString(),
                    mediaType = evidenceType.ifBlank { "image" },
                    displayName = evidenceName ?: "Picked evidence",
                    isExistingCloud = false
                )
            )
            else -> emptyList()
        }

        val imageCount = resolvedAttachments.count { it.mediaType.equals("image", ignoreCase = true) }
        val videoCount = resolvedAttachments.count { it.mediaType.equals("video", ignoreCase = true) }
        if (imageCount > MediaUploadLimits.MAX_IMAGES_PER_REPORT) {
            notifyMessage("Maximum ${MediaUploadLimits.MAX_IMAGES_PER_REPORT} images allowed per exception.", isError = true)
            return
        }
        if (videoCount > MediaUploadLimits.MAX_VIDEOS_PER_REPORT) {
            notifyMessage("Maximum ${MediaUploadLimits.MAX_VIDEOS_PER_REPORT} videos allowed per exception.", isError = true)
            return
        }

        val uiSnapshot = _uiState.value
        val isGroupSubmission = division == ComplianceDivision.ACADEMIC && isGroupReport && groupMembers.isNotEmpty()
        val normalizedGroupMembers = if (isGroupSubmission) {
            GroupReportHelpers.normalizeMembers(
                members = groupMembers,
                staffRoster = uiSnapshot.staffList,
                classes = uiSnapshot.classes,
                subjects = uiSnapshot.subjects
            )
        } else {
            emptyList()
        }
        val resolvedStaff = when {
            isGroupSubmission -> null
            division == ComplianceDivision.CDS -> null
            staff != null && isUuid(staff.id) -> staff
            staff != null -> uiSnapshot.staffList.firstOrNull {
                isUuid(it.id) && (
                    (staff.staffCode.isNotBlank() && it.staffCode.equals(staff.staffCode, true)) ||
                        it.name.equals(staff.name, true)
                    )
            } ?: staff
            else -> null
        }
        val backupDraft = if (existingReport == null) {
            val resolvedBackupClass = if (isGroupSubmission) null else classroom?.let { cls ->
                if (cls.id.equals("NONE", true) || cls.name.equals("None", true)) ComplianceTaxonomy.noneClassroom
                else cls
            }
            ReportFormDraft(
                divisionKey = division.key,
                targetType = if (isGroupSubmission) "division" else targetType,
                staffId = resolvedStaff?.id,
                staffCode = if (isGroupSubmission) "GROUP (${normalizedGroupMembers.size})" else resolvedStaff?.staffCode,
                staffName = if (isGroupSubmission) normalizedGroupMembers.joinToString(", ") { it.staffName } else resolvedStaff?.name,
                classId = resolvedBackupClass?.id,
                className = if (isGroupSubmission) normalizedGroupMembers.joinToString(", ") { it.className } else resolvedBackupClass?.name,
                subjectId = if (isGroupSubmission) null else subject?.id,
                subjectName = if (isGroupSubmission) normalizedGroupMembers.joinToString(", ") { it.subjectName.ifBlank { "—" } } else subject?.name,
                operationScope = operationScope,
                opPersonOrLocation = assignedLocation.ifBlank { specificSubjectText },
                studentNamesArm = if (division == ComplianceDivision.DISCIPLINE) specificSubjectText else "",
                checkId = check?.id,
                checkName = check?.name,
                incidentDate = incidentDate.ifBlank { AcademicWeekEngine.todayIso() },
                exceptionText = exceptionText.trim(),
                effectText = effectText.trim(),
                sourceDraftId = sourceDraft?.id,
                hasUserEdited = true,
                updatedAtMillis = System.currentTimeMillis(),
                isGroupReport = isGroupSubmission,
                groupMembers = normalizedGroupMembers
            )
        } else {
            null
        }

        // Close the report form immediately upon submit so the user never has to dismiss it manually.
        _uiState.update { current ->
            current.copy(
                isLoading = true,
                compressionProgress = null,
                compressionLabel = if (resolvedAttachments.any { !it.isExistingCloud }) {
                    "Preparing evidence for submission..."
                } else {
                    "Submitting compliance report..."
                },
                showReportForm = false,
                reportFormMode = ReportFormMode.STANDARD,
                editingReport = null,
                convertingDraft = null,
                convertingDraftMedia = emptyList(),
                savedFormDraft = if (existingReport == null) null else current.savedFormDraft,
                showResumeReportPrompt = if (existingReport == null) false else current.showResumeReportPrompt,
                feedbackMessage = null,
                isErrorFeedback = false
            )
        }

        suspend fun preserveFailedSubmissionInDrafts(activeUserId: String): Boolean {
            if (existingReport != null || backupDraft == null || activeUserId.isBlank()) return false
            return runCatching {
                draftRepo.saveFullFormDraft(
                    userId = activeUserId,
                    existingDraftId = sourceDraft?.id,
                    formDraft = backupDraft,
                    attachments = resolvedAttachments,
                    queueForAutoSubmit = false
                )
            }.isSuccess
        }

        viewModelScope.launch {
            if (existingReport == null) {
                runCatching { draftRepo.clearComposerFormDraft(session.userId) }
            }
            try {
                var activeSession = ensureFreshSession(config, session)
                val reportNumber = existingReport?.reportNumber ?: remoteRepo.generateReportNumber()
                val settings = _uiState.value.systemSettings
                val activeWeek = AcademicWeekEngine.calculateAcademicWeek(settings).weekNumber

                val finalUrls = mutableListOf<String>()
                val finalTypes = mutableListOf<String>()

                for ((index, att) in resolvedAttachments.withIndex()) {
                    if (att.isExistingCloud) {
                        if (att.pathOrUri.isNotBlank()) {
                            finalUrls.add(att.pathOrUri)
                            finalTypes.add(att.mediaType.ifBlank { "image" })
                        }
                        continue
                    }

                    val isImage = att.mediaType.equals("image", ignoreCase = true)
                    val isVideo = att.mediaType.equals("video", ignoreCase = true)
                    val isPreOptimized = att.alreadyCompressed &&
                        att.pathOrUri.startsWith("/") &&
                        File(att.pathOrUri).exists()
                    val compressedRes = if (isPreOptimized) {
                        null
                    } else {
                        val stepLabel = "Optimizing ${att.mediaType} ${index + 1}/${resolvedAttachments.size}..."
                        _uiState.update { it.copy(compressionLabel = stepLabel, compressionProgress = 0.05f) }
                        when {
                            isImage && att.pathOrUri.startsWith("/") ->
                                MediaCompressor.compressImageFile(getApplication(), File(att.pathOrUri)) { p ->
                                    _uiState.update { it.copy(compressionProgress = p) }
                                }
                            isImage ->
                                MediaCompressor.compressImageUri(getApplication(), Uri.parse(att.pathOrUri)) { p ->
                                    _uiState.update { it.copy(compressionProgress = p) }
                                }
                            isVideo && att.pathOrUri.startsWith("/") ->
                                MediaCompressor.compressVideoFile(getApplication(), File(att.pathOrUri)) { p ->
                                    _uiState.update { it.copy(compressionProgress = p) }
                                }
                            isVideo ->
                                MediaCompressor.compressVideoUri(getApplication(), Uri.parse(att.pathOrUri)) { p ->
                                    _uiState.update { it.copy(compressionProgress = p) }
                                }
                            else -> null
                        }
                    }

                    _uiState.update {
                        it.copy(
                            compressionLabel = "Uploading evidence ${index + 1}/${resolvedAttachments.size}...",
                            compressionProgress = 0.92f
                        )
                    }

                    val compressedFile = compressedRes?.getOrNull()?.file
                    val compressedMime = compressedRes?.getOrNull()?.mimeType
                    val precomputedThumbBytes = runCatching {
                        val thumbFile = compressedRes?.getOrNull()?.thumbnailFile
                            ?: att.thumbnailPath?.takeIf { it.isNotBlank() }?.let(::File)
                        thumbFile?.takeIf { it.exists() && it.length() > 0L }?.readBytes()
                    }.getOrNull()
                    val defaultMime = when (att.mediaType.lowercase()) {
                        "image" -> "image/jpeg"
                        "video" -> "video/mp4"
                        "audio" -> "audio/mp4"
                        else -> "application/octet-stream"
                    }

                    val reportScope = existingReport?.id?.takeIf { it.isNotBlank() } ?: reportNumber
                    suspend fun performUpload(token: String): Result<String> = when {
                        compressedFile != null && compressedFile.exists() ->
                            remoteRepo.uploadEvidenceFile(
                                config = config,
                                token = token,
                                reportNumber = reportNumber,
                                file = compressedFile,
                                mimeType = compressedMime ?: defaultMime,
                                reportId = reportScope,
                                precomputedThumbBytes = precomputedThumbBytes
                            )
                        att.pathOrUri.startsWith("/") -> {
                            val rawFile = File(att.pathOrUri)
                            remoteRepo.uploadEvidenceFile(
                                config = config,
                                token = token,
                                reportNumber = reportNumber,
                                file = rawFile,
                                mimeType = defaultMime,
                                reportId = reportScope,
                                precomputedThumbBytes = precomputedThumbBytes
                            )
                        }
                        else ->
                            remoteRepo.uploadEvidenceUri(
                                config = config,
                                token = token,
                                reportNumber = reportNumber,
                                uri = Uri.parse(att.pathOrUri),
                                fallbackMime = defaultMime,
                                reportId = reportScope
                            ).map { it.first }
                    }

                    var upResult = performUpload(activeSession.accessToken)
                    if (upResult.isFailure && isUploadAuthFailure(upResult.exceptionOrNull())) {
                        val refreshed = ensureFreshSession(config, activeSession, force = true)
                        if (refreshed.accessToken.isNotBlank() && refreshed.accessToken != activeSession.accessToken) {
                            activeSession = refreshed
                            upResult = performUpload(activeSession.accessToken)
                        }
                    }

                    if (upResult.isFailure) {
                        val savedInDrafts = preserveFailedSubmissionInDrafts(activeSession.userId)
                        _uiState.update { it.copy(isLoading = false, compressionLabel = null, compressionProgress = null) }
                        val baseMsg = upResult.exceptionOrNull()?.message ?: "Evidence upload failed."
                        notifyMessage(
                            if (savedInDrafts) "$baseMsg Saved to Offline Drafts." else baseMsg,
                            isError = true
                        )
                        return@launch
                    }
                    finalUrls.add(upResult.getOrThrow())
                    finalTypes.add(att.mediaType.ifBlank { "image" })
                }

                val finalEvidenceUrl = finalUrls.firstOrNull()
                val finalEvidenceType = finalTypes.firstOrNull() ?: "none"
                val finalEvidenceName = when {
                    finalUrls.isEmpty() -> null
                    finalUrls.size == 1 -> resolvedAttachments.firstOrNull()?.displayName ?: "Attached evidence"
                    else -> "${finalUrls.size} attached items"
                }

                _uiState.update { it.copy(compressionLabel = "Saving compliance report...", compressionProgress = 0.98f) }

                val latestSnapshot = _uiState.value
                val resolvedStaffId = resolvedStaff?.id?.takeIf { isUuid(it) }
                val effectiveTargetType = when {
                    isGroupSubmission -> "division"
                    division == ComplianceDivision.CDS -> "division"
                    division == ComplianceDivision.OPERATIONS && resolvedStaffId == null -> "division"
                    division == ComplianceDivision.DISCIPLINE && (targetType == "division" || resolvedStaffId == null) -> "division"
                    else -> "staff"
                }

                val isNoneClass = classroom?.id.equals("NONE", true) || classroom?.name.equals("None", true)
                val resolvedClassId = when {
                    isGroupSubmission || isNoneClass -> null
                    else -> classroom?.id?.takeIf { isUuid(it) }
                        ?: classroom?.name?.let { cName ->
                            latestSnapshot.classes.firstOrNull { isUuid(it.id) && it.name.equals(cName, true) }?.id
                        }
                }
                val resolvedSubjectId = if (isGroupSubmission) null else {
                    subject?.id?.takeIf { isUuid(it) }
                        ?: subject?.name?.let { sName ->
                            latestSnapshot.subjects.firstOrNull { isUuid(it.id) && it.name.equals(sName, true) }?.id
                        }
                }
                val resolvedCheckId = check?.id?.trim()
                    ?.takeIf { it.isNotBlank() && !it.equals("CUSTOM", ignoreCase = true) }

                val staffNameVal = when {
                    isGroupSubmission -> normalizedGroupMembers.joinToString(", ") { it.staffName }
                    resolvedStaff != null -> resolvedStaff.name
                    division == ComplianceDivision.OPERATIONS && specificSubjectText.isNotBlank() -> specificSubjectText.trim()
                    division == ComplianceDivision.OPERATIONS -> operationScope.ifBlank { "Operation" }
                    division == ComplianceDivision.DISCIPLINE && effectiveTargetType == "division" ->
                        specificSubjectText.trim().ifBlank { "Student Decorum" }
                    division == ComplianceDivision.CDS -> "CDS Infrastructure"
                    else -> "Staff / Unit"
                }
                val actorDisplayName = state.customDisplayName.ifBlank { activeSession.displayName }.ifBlank { activeSession.email }
                val safeEffectText = effectText.trim().ifBlank { "Operational or academic compliance impact noted." }

                val payload = JSONObject().apply {
                    put("report_number", reportNumber)
                    put("reported_by", activeSession.userId)
                    put("reporter_id", activeSession.userId)
                    put("reporter_name", actorDisplayName)
                    put("reporting_officer", actorDisplayName)
                    put("reporter_role", activeSession.email)
                    put("incident_date", incidentDate)
                    put("date", incidentDate)
                    put("week_number", existingReport?.weekNumber ?: activeWeek)
                    put("term", existingReport?.term ?: settings.activeTerm)
                    put("division", division.dbValue)
                    put("department", resolvedStaff?.department ?: division.dbValue)
                    put("category", check?.name?.ifBlank { operationScope.ifBlank { division.label } } ?: operationScope.ifBlank { division.label })
                    put("target_type", effectiveTargetType)
                    if (resolvedCheckId != null) put("check_id", resolvedCheckId) else put("check_id", JSONObject.NULL)
                    put("compliance_check", check?.name ?: "General Compliance")
                    put("exception", exceptionText.trim())
                    put("exception_text", exceptionText.trim())
                    put("effect", safeEffectText)
                    put("effect_text", safeEffectText)
                    put("severity", "MEDIUM")
                    put("staff_id", resolvedStaffId ?: JSONObject.NULL)
                    put("staff_name", staffNameVal)
                    put("staff_code", resolvedStaff?.staffCode ?: JSONObject.NULL)
                    put("staff_category", resolvedStaff?.category ?: division.label)
                    put("staff_group", resolvedStaff?.staffGroup ?: operationScope.ifBlank { division.label })
                    put("role", resolvedStaff?.role ?: JSONObject.NULL)
                    put("assigned_location", assignedLocation.ifBlank { classroom?.name ?: "" })
                    put("class_id", resolvedClassId ?: JSONObject.NULL)
                    put("class_name", classroom?.name ?: JSONObject.NULL)
                    put("subject_id", resolvedSubjectId ?: JSONObject.NULL)
                    put("subject", subject?.name ?: JSONObject.NULL)
                    put("evidence_url", finalEvidenceUrl ?: JSONObject.NULL)
                    put("evidence_type", finalEvidenceType)
                    put("evidence_name", finalEvidenceName ?: JSONObject.NULL)
                    put("evidence_urls", JSONArray(finalUrls))
                    put("evidence_types", JSONArray(finalTypes))
                    if (existingReport == null) {
                        put("status", ReportResolutionStatus.OPEN.key)
                        put("review_status", "UNSEEN")
                        put("is_seen", false)
                        put("is_edited", false)
                    } else {
                        put("is_edited", true)
                        put("edited_at", java.time.Instant.now().toString())
                    }
                    if (isGroupSubmission) {
                        GroupReportHelpers.applyGroupFieldsToPayload(this, normalizedGroupMembers)
                    } else if (existingReport?.isGroupReport == true) {
                        put("is_group_report", false)
                        put("group_members", JSONArray())
                        put("exception_tags", JSONArray())
                    }
                }

                val result = if (existingReport != null) {
                    remoteRepo.updateReport(config, activeSession.accessToken, existingReport.id, payload)
                } else {
                    remoteRepo.createReport(config, activeSession, payload)
                }

                result.onSuccess { saved ->
                    if (sourceDraft != null) {
                        draftRepo.deleteDraft(activeSession.userId, sourceDraft.id, deleteMediaFile = cleanDraftMediaOnComplete)
                    }
                    if (existingReport == null) {
                        prefs.saveLastSubmittedReportDate(activeSession.userId, AcademicWeekEngine.todayIso())
                        draftRepo.clearComposerFormDraft(activeSession.userId)
                        remoteRepo.insertNotificationBestEffort(
                            config = config,
                            token = activeSession.accessToken,
                            recipientUserId = null,
                            recipientRole = "super_admin",
                            type = "NEW_SUBMISSION",
                            title = "New Compliance Exception",
                            body = "$actorDisplayName has submitted a new exception (${saved.complianceCheck.ifBlank { saved.reportNumber }}). Please review.",
                            reportId = saved.id,
                            reportNumber = saved.reportNumber,
                            actorName = actorDisplayName
                        )
                    } else {
                        val previousCloudPaths = (existingReport.evidenceUrls + listOfNotNull(existingReport.evidenceUrl))
                            .map { it.trim() }
                            .filter { it.isNotBlank() }
                            .distinct()
                        val removedPaths = previousCloudPaths.filterNot { it in finalUrls }
                        removedPaths.forEach { oldPath ->
                            runCatching {
                                remoteRepo.deleteEvidenceMedia(config, activeSession.accessToken, oldPath)
                            }
                        }
                        knownReportSnapshots = (knownReportSnapshots.orEmpty()) + (saved.id to saved.status)
                    }
                    val updatedList = if (existingReport != null) {
                        _uiState.value.reports.map { if (it.id == saved.id) saved else it }
                    } else {
                        listOf(saved) + _uiState.value.reports
                    }
                    _uiState.update { current ->
                        current.copy(
                            isLoading = false,
                            compressionLabel = null,
                            compressionProgress = null,
                            reports = updatedList,
                            showReportForm = false,
                            editingReport = null,
                            convertingDraft = null,
                            convertingDraftMedia = emptyList(),
                            savedFormDraft = if (existingReport == null) null else current.savedFormDraft,
                            showResumeReportPrompt = if (existingReport == null) false else current.showResumeReportPrompt
                        )
                    }
                    persistReportsWriteThrough(activeSession, updatedList, config)
                    notifyMessage(if (existingReport != null) "Exception report updated." else "Compliance exception submitted.")
                    onComplete()
                }.onFailure { err ->
                    val savedInDrafts = preserveFailedSubmissionInDrafts(activeSession.userId)
                    _uiState.update { it.copy(isLoading = false, compressionLabel = null, compressionProgress = null) }
                    val baseMsg = err.message ?: "Failed to save report."
                    notifyMessage(
                        if (savedInDrafts) "$baseMsg Saved to Offline Drafts." else baseMsg,
                        isError = true
                    )
                }
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                val savedInDrafts = preserveFailedSubmissionInDrafts(session.userId)
                _uiState.update { it.copy(isLoading = false, compressionLabel = null, compressionProgress = null) }
                val baseMsg = t.message ?: "Failed to submit report."
                notifyMessage(
                    if (savedInDrafts) "$baseMsg Saved to Offline Drafts." else baseMsg,
                    isError = true
                )
            }
        }
    }

    fun editSubmittedExceptionByUser(
        report: ComplianceReport,
        updatedCheck: String,
        updatedDetails: String,
        updatedDate: String
    ) {
        val state = preferencesState.value
        val session = state.session ?: return
        val isSuperAdmin = session.role.isSuperAdmin
        val isMine = report.reportedBy.equals(session.userId, ignoreCase = true)
        if (!isSuperAdmin && !isMine) {
            notifyMessage("Only Super Admins can edit another officer's exception.", isError = true)
            return
        }
        if (report.isReviewedFinal && !isSuperAdmin) {
            notifyMessage("Accepted or rejected exceptions are locked and cannot be modified.", isError = true)
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
            val activeSession = ensureFreshSession(state.supabaseConfig, session)
            val updates = JSONObject().apply {
                put("compliance_check", updatedCheck.trim())
                put("exception", updatedDetails.trim())
                put("exception_text", updatedDetails.trim())
                put("incident_date", updatedDate.trim())
                put("date", updatedDate.trim())
                put("is_edited", true)
                put("edited_at", java.time.Instant.now().toString())
            }
            remoteRepo.updateReport(state.supabaseConfig, activeSession.accessToken, report.id, updates)
                .onSuccess { updated ->
                    val updatedList = _uiState.value.reports.map { if (it.id == updated.id) updated else it }
                    _uiState.update { current ->
                        current.copy(
                            isLoading = false,
                            reports = updatedList,
                            selectedReportForDetail = if (current.selectedReportForDetail?.id == updated.id) updated else current.selectedReportForDetail
                        )
                    }
                    persistReportsWriteThrough(activeSession, updatedList, state.supabaseConfig)
                    notifyMessage("Exception updated.")
                }
                .onFailure { err ->
                    _uiState.update { it.copy(isLoading = false) }
                    notifyMessage(err.message ?: "Unable to update exception.", isError = true)
                }
        }
    }

    fun saveEvidenceFeedback(
        report: ComplianceReport,
        evidenceIndex: Int,
        verdict: EvidenceVerdict,
        note: String?
    ) {
        val state = preferencesState.value
        val session = state.session ?: return
        if (!session.role.isSuperAdmin) {
            notifyMessage("Only Super Admins can submit evidence moderation feedback.", isError = true)
            return
        }
        viewModelScope.launch {
            val activeSession = ensureFreshSession(state.supabaseConfig, session)
            val tag = "[Evidence #${evidenceIndex + 1} • ${verdict.name}]"
            val trimmedNote = note?.trim().orEmpty()
            val entry = when {
                trimmedNote.isNotBlank() -> "$tag $trimmedNote"
                verdict == EvidenceVerdict.FLAG -> "$tag Flagged by Directorate Reviewer"
                else -> null
            }

            val updatedEvidenceNotes = if (entry != null) {
                report.evidenceNotes + entry
            } else {
                report.evidenceNotes
            }

            val nextStatus = when (verdict) {
                EvidenceVerdict.PASS -> ReportResolutionStatus.ACCEPTED
                EvidenceVerdict.FLAG -> ReportResolutionStatus.ACTION_REQUIRED
                EvidenceVerdict.NOTE -> ReportResolutionStatus.PENDING
            }

            val baseResolution = report.resolutionNotes.orEmpty().trim()
            val nextResolution = when {
                entry == null -> baseResolution
                baseResolution.isBlank() -> entry
                else -> "$baseResolution\n$entry"
            }

            val adminActor = activeSession.displayName.ifBlank { activeSession.email }
            val nowIso = java.time.Instant.now().toString()
            val updates = JSONObject().apply {
                put("status", nextStatus.key)
                put("review_status", if (nextStatus == ReportResolutionStatus.PENDING) "PENDING" else "SEEN")
                put("is_seen", true)
                put("seen_at", nowIso)
                put("seen_by", adminActor)
                if (nextResolution.isNotBlank()) put("resolution_notes", nextResolution)
                put("evidence_notes", JSONArray(updatedEvidenceNotes))
                if (nextStatus == ReportResolutionStatus.PENDING) {
                    put("pending_at", nowIso)
                    put("pending_by", adminActor)
                }
                if (nextStatus == ReportResolutionStatus.ACCEPTED) {
                    put("resolved_by", adminActor)
                    put("resolved_at", nowIso)
                }
            }

            remoteRepo.updateReport(state.supabaseConfig, activeSession.accessToken, report.id, updates)
                .onSuccess { updated ->
                    knownReportSnapshots = (knownReportSnapshots.orEmpty()) + (updated.id to updated.status)
                    if (report.reportedBy.isNotBlank() &&
                        (nextStatus == ReportResolutionStatus.ACTION_REQUIRED || nextStatus == ReportResolutionStatus.ACCEPTED)
                    ) {
                        remoteRepo.insertNotificationBestEffort(
                            config = state.supabaseConfig,
                            token = activeSession.accessToken,
                            recipientUserId = report.reportedBy,
                            recipientRole = "user",
                            type = nextStatus.key,
                            title = if (nextStatus == ReportResolutionStatus.ACTION_REQUIRED) "Action Required on Exception" else "Exception Accepted",
                            body = if (nextStatus == ReportResolutionStatus.ACTION_REQUIRED) {
                                "Your exception (${updated.complianceCheck.ifBlank { updated.reportNumber }}) requires your attention. Please check and resolve it."
                            } else {
                                "Your exception (${updated.complianceCheck.ifBlank { updated.reportNumber }}) has been accepted."
                            },
                            reportId = updated.id,
                            reportNumber = updated.reportNumber,
                            actorName = adminActor
                        )
                    }
                    val updatedList = _uiState.value.reports.map { if (it.id == updated.id) updated else it }
                    _uiState.update { current ->
                        current.copy(
                            reports = updatedList,
                            selectedReportForDetail = if (current.selectedReportForDetail?.id == updated.id) updated else current.selectedReportForDetail
                        )
                    }
                    persistReportsWriteThrough(activeSession, updatedList, state.supabaseConfig)
                    notifyMessage(
                        if (verdict == EvidenceVerdict.NOTE) "Evidence note saved & marked Pending."
                        else "Evidence feedback saved (${nextStatus.label})."
                    )
                }
                .onFailure { err ->
                    notifyMessage(err.message ?: "Failed to save evidence feedback.", isError = true)
                }
        }
    }

    fun toggleSeenStatus(report: ComplianceReport) {
        val state = preferencesState.value
        val session = state.session ?: return
        if (!session.role.isSuperAdmin) {
            notifyMessage("Only Super Admins can change report review status.", isError = true)
            return
        }
        val targetSeen = !report.isSeen || report.isPending
        val clearPending = report.isPending
        viewModelScope.launch {
            remoteRepo.setReportSeenState(
                config = state.supabaseConfig,
                session = session,
                reportId = report.id,
                seen = targetSeen,
                clearPendingToInReview = clearPending,
                preserveStatus = report.status
            )
                .onSuccess { updated ->
                    knownReportSnapshots = (knownReportSnapshots.orEmpty()) + (updated.id to updated.status)
                    val updatedList = _uiState.value.reports.map { if (it.id == updated.id) updated else it }
                    _uiState.update { current ->
                        current.copy(
                            reports = updatedList,
                            selectedReportForDetail = if (current.selectedReportForDetail?.id == updated.id) updated else current.selectedReportForDetail
                        )
                    }
                    persistReportsWriteThrough(session, updatedList, state.supabaseConfig)
                    notifyMessage(if (updated.isSeen) "Marked as Reviewed (Seen)." else "Reverted to Open (Unseen).")
                }
                .onFailure { notifyMessage(it.message ?: "Unable to update review state.", isError = true) }
        }
    }

    fun updateResolution(report: ComplianceReport, status: ReportResolutionStatus, notes: String) {
        val state = preferencesState.value
        val session = state.session ?: return
        if (!session.role.isSuperAdmin) {
            notifyMessage("Only Super Admins can update exception resolution status.", isError = true)
            return
        }
        viewModelScope.launch {
            val activeSession = ensureFreshSession(state.supabaseConfig, session)
            val adminActor = activeSession.displayName.ifBlank { activeSession.email }
            remoteRepo.updateReportResolution(state.supabaseConfig, activeSession, report.id, status, notes)
                .onSuccess { updated ->
                    knownReportSnapshots = (knownReportSnapshots.orEmpty()) + (updated.id to updated.status)
                    if (report.reportedBy.isNotBlank() &&
                        (status == ReportResolutionStatus.ACTION_REQUIRED || status == ReportResolutionStatus.ACCEPTED)
                    ) {
                        remoteRepo.insertNotificationBestEffort(
                            config = state.supabaseConfig,
                            token = activeSession.accessToken,
                            recipientUserId = report.reportedBy,
                            recipientRole = "user",
                            type = status.key,
                            title = if (status == ReportResolutionStatus.ACTION_REQUIRED) "Action Required on Exception" else "Exception Accepted",
                            body = if (status == ReportResolutionStatus.ACTION_REQUIRED) {
                                "Your exception (${updated.complianceCheck.ifBlank { updated.reportNumber }}) requires your attention. Please check and resolve it."
                            } else {
                                "Your exception (${updated.complianceCheck.ifBlank { updated.reportNumber }}) has been accepted."
                            },
                            reportId = updated.id,
                            reportNumber = updated.reportNumber,
                            actorName = adminActor
                        )
                    }
                    val updatedList = _uiState.value.reports.map { if (it.id == updated.id) updated else it }
                    _uiState.update { current ->
                        current.copy(
                            reports = updatedList,
                            selectedReportForDetail = updated
                        )
                    }
                    persistReportsWriteThrough(activeSession, updatedList, state.supabaseConfig)
                    notifyMessage("Status updated to ${status.label}.")
                }
                .onFailure { notifyMessage(it.message ?: "Failed to update status.", isError = true) }
        }
    }

    fun remapReportCheck(report: ComplianceReport, newCheck: ComplianceCheck) {
        val state = preferencesState.value
        val session = state.session ?: return
        if (!session.role.isSuperAdmin) {
            notifyMessage("Only Super Admins can remap compliance standards.", isError = true)
            return
        }
        viewModelScope.launch {
            val updates = JSONObject().apply {
                put("check_id", newCheck.id)
                put("compliance_check", newCheck.name)
                put("category", newCheck.category)
                put("division", newCheck.division.dbValue)
            }
            remoteRepo.updateReport(state.supabaseConfig, session.accessToken, report.id, updates)
                .onSuccess { updated ->
                    val updatedList = _uiState.value.reports.map { if (it.id == updated.id) updated else it }
                    _uiState.update { current ->
                        current.copy(
                            reports = updatedList,
                            selectedReportForDetail = updated
                        )
                    }
                    persistReportsWriteThrough(session, updatedList, state.supabaseConfig)
                    notifyMessage("Remapped standard to ${newCheck.name}.")
                }
                .onFailure { notifyMessage(it.message ?: "Failed to remap check.", isError = true) }
        }
    }

    fun deleteReport(report: ComplianceReport) {
        val state = preferencesState.value
        val session = state.session ?: return
        if (!session.role.isSuperAdmin) {
            notifyMessage("Only Super Admins can delete compliance reports.", isError = true)
            return
        }
        viewModelScope.launch {
            val activeSession = ensureFreshSession(state.supabaseConfig, session)
            remoteRepo.deleteReport(state.supabaseConfig, activeSession.accessToken, report.id)
                .onSuccess {
                    val mediaToDelete = (report.evidenceUrls + listOfNotNull(report.evidenceUrl))
                        .map { it.trim() }
                        .filter { it.isNotBlank() }
                        .distinct()
                    mediaToDelete.forEach { mediaPath ->
                        runCatching {
                            remoteRepo.deleteEvidenceMedia(state.supabaseConfig, activeSession.accessToken, mediaPath)
                        }
                    }
                    val updatedList = _uiState.value.reports.filterNot { it.id == report.id }
                    _uiState.update { current ->
                        current.copy(
                            reports = updatedList,
                            selectedReportForDetail = null
                        )
                    }
                    persistReportsWriteThrough(activeSession, updatedList, state.supabaseConfig)
                    notifyMessage("Report permanently deleted.")
                }
                .onFailure { notifyMessage(it.message ?: "Unable to delete report.", isError = true) }
        }
    }

    suspend fun resolveSignedEvidenceUrl(storedPath: String): Result<String> {
        val state = preferencesState.value
        val token = state.session?.accessToken.orEmpty()
        return remoteRepo.getSignedEvidenceUrl(state.supabaseConfig, token, storedPath)
    }

    suspend fun resolveCachedEvidenceFile(storedPath: String): Result<File> {
        val state = preferencesState.value
        val token = state.session?.accessToken.orEmpty()
        return remoteRepo.resolveOrCacheEvidenceFile(state.supabaseConfig, token, storedPath)
    }

    fun getMediaRequestHeaders(resolvedUrl: String): Map<String, String> {
        val state = preferencesState.value
        return if (remoteRepo.isB2FileProxyUrl(state.supabaseConfig, resolvedUrl)) {
            remoteRepo.buildB2AuthHeaders(state.supabaseConfig, state.session?.accessToken)
        } else {
            emptyMap()
        }
    }

    fun downloadAndOpenEvidence(context: Context, storedPath: String, fileName: String) {
        val state = preferencesState.value
        val session = state.session
        viewModelScope.launch {
            val activeSession = if (session != null) ensureFreshSession(state.supabaseConfig, session) else null
            val token = activeSession?.accessToken.orEmpty()
            notifyMessage("Downloading evidence...")
            remoteRepo.downloadEvidenceToCache(state.supabaseConfig, token, storedPath, fileName)
                .onSuccess { file ->
                    runCatching {
                        val authority = "${context.packageName}.fileprovider"
                        val contentUri = FileProvider.getUriForFile(context, authority, file)
                        val ext = file.extension.lowercase()
                        val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "*/*"
                        val intent = Intent(Intent.ACTION_VIEW).apply {
                            setDataAndType(contentUri, mime)
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        context.startActivity(Intent.createChooser(intent, "Open ${file.name}").apply {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        })
                    }.onFailure { err ->
                        notifyMessage("Saved ${file.name}, but no viewer app found (${err.message ?: "open failed"}).", isError = true)
                    }
                }
                .onFailure { err ->
                    notifyMessage(err.message ?: "Failed to download evidence.", isError = true)
                }
        }
    }

    fun addCustomCheck(division: ComplianceDivision, name: String, category: String) {
        val cleanName = name.trim()
        if (cleanName.isBlank()) return
        val state = preferencesState.value
        val session = state.session
        viewModelScope.launch {
            if (session != null && state.supabaseConfig.isConfigured && session.role.isAdminOrAbove) {
                val activeSession = ensureFreshSession(state.supabaseConfig, session)
                val remoteRes = remoteRepo.createComplianceCheck(
                    state.supabaseConfig,
                    activeSession.accessToken,
                    division,
                    cleanName,
                    category
                )
                if (remoteRes.isSuccess) {
                    val created = remoteRes.getOrThrow()
                    val updatedChecks = _uiState.value.serverCustomChecks + created
                    _uiState.update { current ->
                        current.copy(serverCustomChecks = updatedChecks)
                    }
                    offlineCacheRepo.saveChecksOnly(activeSession.userId, updatedChecks)
                    notifyMessage("Custom compliance check saved to registry.")
                    return@launch
                }
            }
            val check = ComplianceCheck(
                id = "USR-${UUID.randomUUID().toString().take(6).uppercase()}",
                name = cleanName,
                category = category.ifBlank { division.label },
                division = division,
                isCustom = true
            )
            prefs.addCustomCheck(check)
            notifyMessage("Added custom compliance check locally.")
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
            remoteRepo.upsertStaff(state.supabaseConfig, session.accessToken, staff, isNew)
                .onSuccess { saved ->
                    val list = if (isNew) {
                        (_uiState.value.staffList + saved).sortedBy { it.name }
                    } else {
                        _uiState.value.staffList.map { if (it.id == saved.id) saved else it }
                    }
                    _uiState.update { current ->
                        current.copy(isLoading = false, staffList = list)
                    }
                    offlineCacheRepo.saveStaffOnly(session.userId, list)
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
            val newActive = !staff.isActive
            remoteRepo.setStaffActiveStatus(state.supabaseConfig, session.accessToken, staff.id, newActive)
                .onSuccess {
                    val updatedStaff = _uiState.value.staffList.map {
                        if (it.id == staff.id) it.copy(isActive = newActive) else it
                    }
                    _uiState.update { current ->
                        current.copy(staffList = updatedStaff)
                    }
                    offlineCacheRepo.saveStaffOnly(session.userId, updatedStaff)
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
            val updatedHolder = conflictHolder.copy(
                staffCode = newCodeForHolder.trim(),
                staffNumber = newCodeForHolder.trim()
            )
            val savedHolder = remoteRepo.upsertStaff(state.supabaseConfig, session.accessToken, updatedHolder, isNew = false)
                .getOrElse { err ->
                    _uiState.update { it.copy(isLoading = false) }
                    notifyMessage(err.message ?: "Failed to reassign conflicting code.", isError = true)
                    return@launch
                }
            remoteRepo.upsertStaff(state.supabaseConfig, session.accessToken, newStaff, isNew = isNew)
                .onSuccess { savedNew ->
                    val mergedBase = _uiState.value.staffList.map { item ->
                        when (item.id) {
                            savedHolder.id -> savedHolder
                            savedNew.id -> savedNew
                            else -> item
                        }
                    }
                    val updatedList = if (isNew && mergedBase.none { it.id == savedNew.id }) {
                        (mergedBase + savedNew).sortedBy { it.name }
                    } else {
                        mergedBase.sortedBy { it.name }
                    }
                    _uiState.update { it.copy(isLoading = false, staffList = updatedList) }
                    offlineCacheRepo.saveStaffOnly(session.userId, updatedList)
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
            val clearedCode = "${conflictHolder.staffCode}-ARCHIVED-${System.currentTimeMillis() % 10000}"
            val archivedTarget = conflictHolder.copy(staffCode = clearedCode, staffNumber = clearedCode, isActive = false)
            val savedArchived = remoteRepo.upsertStaff(
                state.supabaseConfig,
                session.accessToken,
                archivedTarget,
                isNew = false
            ).getOrDefault(archivedTarget)
            remoteRepo.upsertStaff(state.supabaseConfig, session.accessToken, newStaff, isNew = isNew)
                .onSuccess { savedNew ->
                    val mergedBase = _uiState.value.staffList.map { item ->
                        when (item.id) {
                            savedArchived.id -> savedArchived
                            savedNew.id -> savedNew
                            else -> item
                        }
                    }
                    val updatedList = if (isNew && mergedBase.none { it.id == savedNew.id }) {
                        (mergedBase + savedNew).sortedBy { it.name }
                    } else {
                        mergedBase.sortedBy { it.name }
                    }
                    _uiState.update { it.copy(isLoading = false, staffList = updatedList) }
                    offlineCacheRepo.saveStaffOnly(session.userId, updatedList)
                    notifyMessage("Former record archived and new staff record saved.")
                    onSuccess()
                }
                .onFailure { err ->
                    _uiState.update { it.copy(isLoading = false) }
                    notifyMessage(err.message ?: "Failed saving staff record.", isError = true)
                }
        }
    }

    fun refreshClassesAndSubjectsFromSupabase(silent: Boolean = false) {
        val state = preferencesState.value
        val session = state.session ?: return
        val config = state.supabaseConfig
        if (!config.isConfigured) {
            if (!silent) notifyMessage("Supabase connection is not configured.", isError = true)
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isRefreshing = true) }
            val classesDeferred = viewModelScope.async { remoteRepo.fetchClassesLive(config, session.accessToken) }
            val subjectsDeferred = viewModelScope.async { remoteRepo.fetchSubjectsLive(config, session.accessToken) }
            val classesRes = classesDeferred.await()
            val subjectsRes = subjectsDeferred.await()

            val nextClasses = classesRes.getOrNull()?.takeIf { it.isNotEmpty() } ?: _uiState.value.classes
            val nextSubjects = subjectsRes.getOrNull()?.takeIf { it.isNotEmpty() } ?: _uiState.value.subjects
            val classesOk = classesRes.isSuccess
            val subjectsOk = subjectsRes.isSuccess

            if (classesOk) offlineCacheRepo.saveClassesOnly(session.userId, nextClasses)
            if (subjectsOk) offlineCacheRepo.saveSubjectsOnly(session.userId, nextSubjects)

            _uiState.update { cur ->
                cur.copy(
                    isRefreshing = false,
                    classes = nextClasses,
                    subjects = nextSubjects,
                    classesSyncedFromSupabase = classesOk || cur.classesSyncedFromSupabase,
                    subjectsSyncedFromSupabase = subjectsOk || cur.subjectsSyncedFromSupabase
                )
            }
            if (!silent) {
                if (classesOk && subjectsOk) {
                    notifyMessage("Synced ${nextClasses.size} classes & ${nextSubjects.size} subjects from Supabase.")
                } else {
                    val errMsg = classesRes.exceptionOrNull()?.message
                        ?: subjectsRes.exceptionOrNull()?.message
                        ?: "Unable to sync Supabase classes & subjects."
                    notifyMessage(errMsg, isError = true)
                }
            }
        }
    }

    fun saveClassroom(classroom: Classroom, isNew: Boolean, onSuccess: () -> Unit) {
        val state = preferencesState.value
        val session = state.session ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
            remoteRepo.upsertClassroom(state.supabaseConfig, session.accessToken, classroom, isNew)
                .onSuccess { saved ->
                    val base = _uiState.value.classes
                    val updated = if (base.any { it.id.equals(saved.id, true) || (!isNew && it.id == classroom.id) }) {
                        base.map { if (it.id.equals(saved.id, true) || (!isNew && it.id == classroom.id)) saved else it }
                    } else {
                        base + saved
                    }.sortedBy { it.name.lowercase() }

                    _uiState.update { it.copy(isLoading = false, classes = updated, classesSyncedFromSupabase = true) }
                    offlineCacheRepo.saveClassesOnly(session.userId, updated)
                    notifyMessage(if (isNew) "Class '${saved.name}' added to Supabase." else "Class '${saved.name}' updated.")
                    onSuccess()
                }
                .onFailure { err ->
                    _uiState.update { it.copy(isLoading = false) }
                    notifyMessage(err.message ?: "Failed to save class.", isError = true)
                }
        }
    }

    fun saveSubjectItem(subject: SubjectItem, isNew: Boolean, onSuccess: () -> Unit) {
        val state = preferencesState.value
        val session = state.session ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
            remoteRepo.upsertSubject(state.supabaseConfig, session.accessToken, subject, isNew)
                .onSuccess { saved ->
                    val base = _uiState.value.subjects
                    val updated = if (base.any { it.id.equals(saved.id, true) || (!isNew && it.id == subject.id) }) {
                        base.map { if (it.id.equals(saved.id, true) || (!isNew && it.id == subject.id)) saved else it }
                    } else {
                        base + saved
                    }.sortedBy { it.name.lowercase() }

                    _uiState.update { it.copy(isLoading = false, subjects = updated, subjectsSyncedFromSupabase = true) }
                    offlineCacheRepo.saveSubjectsOnly(session.userId, updated)
                    notifyMessage(if (isNew) "Subject '${saved.name}' added to Supabase." else "Subject '${saved.name}' updated.")
                    onSuccess()
                }
                .onFailure { err ->
                    _uiState.update { it.copy(isLoading = false) }
                    notifyMessage(err.message ?: "Failed to save subject.", isError = true)
                }
        }
    }

    fun updateUserRole(user: DirectorateUser, newRole: UserRole) {
        val state = preferencesState.value
        val session = state.session ?: return
        viewModelScope.launch {
            remoteRepo.updateDirectorateUserRole(state.supabaseConfig, session.accessToken, user.userId, newRole)
                .onSuccess {
                    val updatedUsers = _uiState.value.directorateUsers.map {
                        if (it.userId == user.userId) it.copy(role = newRole) else it
                    }
                    _uiState.update { cur ->
                        cur.copy(directorateUsers = updatedUsers)
                    }
                    offlineCacheRepo.saveUsersOnly(session.userId, updatedUsers)
                    notifyMessage("Role updated to ${newRole.label}.")
                }
                .onFailure { notifyMessage(it.message ?: "Failed to update role.", isError = true) }
        }
    }

    fun toggleUserStatus(user: DirectorateUser) {
        val state = preferencesState.value
        val session = state.session ?: return
        val nextStatus = if (user.status.equals("active", ignoreCase = true)) "suspended" else "active"
        viewModelScope.launch {
            remoteRepo.updateDirectorateUserStatus(state.supabaseConfig, session.accessToken, user.userId, nextStatus)
                .onSuccess {
                    val updatedUsers = _uiState.value.directorateUsers.map {
                        if (it.userId == user.userId) it.copy(status = nextStatus) else it
                    }
                    _uiState.update { cur ->
                        cur.copy(directorateUsers = updatedUsers)
                    }
                    offlineCacheRepo.saveUsersOnly(session.userId, updatedUsers)
                    notifyMessage("User ${if (nextStatus == "active") "activated" else "suspended"}.")
                }
                .onFailure { notifyMessage(it.message ?: "Failed updating user status.", isError = true) }
        }
    }

    fun updateUserName(user: DirectorateUser, newName: String) {
        val state = preferencesState.value
        val session = state.session ?: return
        val cleanName = newName.trim()
        if (cleanName.isBlank()) {
            notifyMessage("Officer name cannot be empty.", isError = true)
            return
        }
        viewModelScope.launch {
            val activeSession = ensureFreshSession(state.supabaseConfig, session)
            remoteRepo.updateDirectorateUserName(state.supabaseConfig, activeSession.accessToken, user.userId, cleanName)
                .onSuccess {
                    val updatedUsers = _uiState.value.directorateUsers.map {
                        if (it.userId == user.userId) it.copy(displayName = cleanName) else it
                    }
                    _uiState.update { cur ->
                        cur.copy(directorateUsers = updatedUsers)
                    }
                    offlineCacheRepo.saveUsersOnly(activeSession.userId, updatedUsers)
                    if (user.userId.equals(activeSession.userId, ignoreCase = true)) {
                        prefs.saveProfileCustomization(cleanName, null)
                        prefs.saveSession(activeSession.copy(displayName = cleanName))
                    }
                    notifyMessage("Officer name updated.")
                }
                .onFailure { notifyMessage(it.message ?: "Failed updating officer name.", isError = true) }
        }
    }

    fun forceResetUserPassword(user: DirectorateUser) {
        val state = preferencesState.value
        val session = state.session ?: return
        viewModelScope.launch {
            remoteRepo.forceResetDirectoratePassword(state.supabaseConfig, session.accessToken, user.userId, user.email)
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
            ).onSuccess { newUser ->
                val merged = (listOf(newUser) + _uiState.value.directorateUsers.filterNot {
                    it.userId.equals(newUser.userId, true) || it.email.equals(newUser.email, true)
                })
                _uiState.update { current ->
                    current.copy(isLoading = false, directorateUsers = merged)
                }
                offlineCacheRepo.saveUsersOnly(activeSession.userId, merged)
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
        if (!session.role.isSuperAdmin) {
            notifyMessage("Only Super Admins can modify Academic Configuration.", isError = true)
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
            remoteRepo.updateSettings(state.supabaseConfig, session.accessToken, newSettings)
                .onSuccess { saved ->
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            systemSettings = saved,
                            selectedTerm = saved.activeTerm
                        )
                    }
                    offlineCacheRepo.saveSettingsOnly(session.userId, saved)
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
            remoteRepo.purgeEvidenceBucket(state.supabaseConfig, session.accessToken)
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

    fun exportAnalyticsReport(
        scope: ReportScope,
        format: String,
        term: String,
        startDate: String = "",
        endDate: String = ""
    ) {
        viewModelScope.launch {
            exportOfficialReport(scope, format, startDate, endDate, term)
                .onSuccess { msg -> notifyMessage(msg) }
                .onFailure { err -> notifyMessage(err.message ?: "$format generation failed.", isError = true) }
        }
    }

    fun exportOfficialPdf(
        scope: ReportScope,
        term: String,
        startDate: String = "",
        endDate: String = ""
    ) {
        exportAnalyticsReport(scope, "PDF", term, startDate, endDate)
    }

    suspend fun exportOfficialReport(
        scope: ReportScope,
        format: String,
        startDate: String = "",
        endDate: String = "",
        term: String = "ALL"
    ): Result<String> {
        val state = _uiState.value
        val session = preferencesState.value.session
        val accountReports = if (session == null || session.role.isAdminOrAbove) {
            state.reports
        } else {
            state.reports.filter { it.reportedBy.equals(session.userId, ignoreCase = true) }
        }
        val cleanFormat = format.uppercase()
        val exportResult = if (cleanFormat == "DOCX") {
            DocxReportExporter.exportAndShareWithResult(
                context = getApplication(),
                reports = accountReports,
                scope = scope,
                term = term,
                startDate = startDate,
                endDate = endDate,
                staffRoster = state.staffList
            )
        } else {
            val dateLabel = if (startDate.isBlank() && endDate.isBlank()) "All available dates"
            else "${startDate.ifBlank { "earliest" }} to ${endDate.ifBlank { "latest" }}"
            PdfReportExporter.exportAndShareWithResult(
                context = getApplication(),
                reports = accountReports,
                scope = scope,
                term = term,
                dateLabel = dateLabel,
                staffRoster = state.staffList,
                startDate = startDate,
                endDate = endDate
            )
        }
        return exportResult.map { (_, prepared) ->
            "Generated ${prepared.filename} (${prepared.records.size} records)."
        }
    }

    fun clearPptxExportStatus() {
        _uiState.update { it.copy(pptxExportSuccessMessage = null, pptxExportError = null) }
    }

    fun exportCompliancePptx(
        term: String,
        sessionLabel: String,
        reportingPeriod: String,
        slideConfig: PptxSlideConfig,
        filteredExceptions: List<ComplianceReport>
    ) {
        val prefsState = preferencesState.value
        val activeSession = prefsState.session ?: return
        if (!activeSession.role.isAdminOrAbove) {
            notifyMessage("Only administrators can generate official PowerPoint analysis decks.", isError = true)
            return
        }
        val config = prefsState.supabaseConfig
        if (!slideConfig.isValid) {
            _uiState.update {
                it.copy(pptxExportError = "Please complete all required slide headings before generating the deck.")
            }
            return
        }

        viewModelScope.launch {
            _uiState.update {
                it.copy(isExportingPptx = true, pptxExportError = null, pptxExportSuccessMessage = null)
            }
            val freshSession = ensureFreshSession(config, activeSession)
            val state = _uiState.value

            val sanitizedPeriod = reportingPeriod.replace(Regex("[^a-zA-Z0-9_-]"), "_")
            val filename = "JC-BEST-Compliance-Report-$sanitizedPeriod.pptx"

            val templateVars = JSONObject().apply {
                put("ACADEMIC_SESSION", sessionLabel)
                put("REPORTING_PERIOD", reportingPeriod)
                put("ACADEMIC_TERM", term)
                put("SLIDE_02_HEADING", slideConfig.slide2Heading)
                put("SLIDE_03_HEADING", slideConfig.slide3Heading)
                put("SLIDE_04_HEADING", slideConfig.slide4Heading)
                put("SLIDE_05_HEADING", slideConfig.slide5Heading)
            }

            val eligibleExceptions = filteredExceptions.filter { ReportExportData.isExportEligible(it) }
            if (eligibleExceptions.isEmpty()) {
                val msg = "No reportable records remain in this period after excluding unseen, flagged, action-required, rejected, and closed logs."
                _uiState.update { it.copy(isExportingPptx = false, pptxExportError = msg) }
                notifyMessage(msg, isError = true)
                return@launch
            }

            val exceptionsJson = JSONArray().apply {
                eligibleExceptions.forEach { r ->
                    put(
                        JSONObject().apply {
                            put("id", r.id)
                            put("report_number", r.reportNumber)
                            put("incident_date", r.incidentDate)
                            put("week_number", r.weekNumber)
                            put("term", r.term)
                            put("session", r.session ?: sessionLabel)
                            put("staff_id", r.staffId ?: JSONObject.NULL)
                            put("staff_name", r.staffName ?: JSONObject.NULL)
                            put("staff_code", r.staffCode ?: JSONObject.NULL)
                            put("staff_category", r.staffCategory ?: JSONObject.NULL)
                            put("staff_group", r.staffGroup ?: JSONObject.NULL)
                            put("department", r.department ?: JSONObject.NULL)
                            put("discipline_group", r.disciplineGroup ?: JSONObject.NULL)
                            put("school_section", r.schoolSection ?: JSONObject.NULL)
                            put("class_name", r.className ?: JSONObject.NULL)
                            put("subject", r.subject ?: JSONObject.NULL)
                            put("category", r.category)
                            put("compliance_check", r.complianceCheck)
                            put("division", r.division)
                            put("target_type", r.targetType)
                            put("status", r.status.key)
                            put("review_status", r.reviewStatus)
                            put("is_seen", r.isSeen)
                        }
                    )
                }
            }

            val staffJson = JSONArray().apply {
                state.staffList.forEach { s ->
                    put(
                        JSONObject().apply {
                            put("id", s.id)
                            put("staff_number", s.staffNumber)
                            put("staff_code", s.staffCode)
                            put("name", s.name)
                            put("category", s.category)
                            put("staff_group", s.staffGroup)
                            put("role", s.role)
                            put("department", s.department)
                            put("assigned_location", s.assignedLocation)
                            put("school_section", s.schoolSection)
                            put("subjects", s.subjects)
                            put("is_active", s.isActive)
                        }
                    )
                }
            }

            val payload = JSONObject().apply {
                put("term", term)
                put("session", sessionLabel)
                put("reportingPeriod", reportingPeriod)
                put("slide2Heading", slideConfig.slide2Heading)
                put("slide3Heading", slideConfig.slide3Heading)
                put("slide4Heading", slideConfig.slide4Heading)
                put("slide5Heading", slideConfig.slide5Heading)
                put("templateVariables", templateVars)
                put("exceptions", exceptionsJson)
                put("staff", staffJson)
            }.toString()

            remoteRepo.downloadCompliancePptx(config, freshSession.accessToken, payload, filename)
                .onSuccess { outFile ->
                    runCatching {
                        val ctx = getApplication<Application>()
                        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", outFile)
                        val shareIntent = Intent(Intent.ACTION_SEND).apply {
                            type = "application/vnd.openxmlformats-officedocument.presentationml.presentation"
                            putExtra(Intent.EXTRA_STREAM, uri)
                            putExtra(Intent.EXTRA_SUBJECT, "JC-BEST Official Compliance Presentation - $reportingPeriod")
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        val chooser = Intent.createChooser(shareIntent, "Share Compliance Analysis Presentation (.pptx)").apply {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                        ctx.startActivity(chooser)
                    }.onFailure { shareErr ->
                        notifyMessage(shareErr.message ?: "Saved $filename, but no app could open it.", isError = true)
                    }
                    _uiState.update {
                        it.copy(
                            isExportingPptx = false,
                            pptxExportSuccessMessage = "Generated $filename"
                        )
                    }
                    notifyMessage("Generated official PowerPoint presentation ($filename).")
                }
                .onFailure { err ->
                    val msg = err.message ?: "Failed to generate PowerPoint presentation."
                    _uiState.update {
                        it.copy(isExportingPptx = false, pptxExportError = msg)
                    }
                    notifyMessage(msg, isError = true)
                }
        }
    }
}
