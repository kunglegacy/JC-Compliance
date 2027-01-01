package com.example.ui.screens.reports

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.example.data.local.AcademicWeekEngine
import com.example.data.local.ComplianceAutoFillEngine
import com.example.data.local.ComplianceTaxonomy
import com.example.data.model.Classroom
import com.example.data.model.ComplianceCheck
import com.example.data.model.ComplianceDivision
import com.example.domain.OperationNameSuggester
import com.example.data.model.ComplianceReport
import com.example.data.model.GroupReportMember
import com.example.data.model.OfflineDraft
import com.example.data.model.StaffMember
import com.example.data.model.SubjectItem
import com.example.data.remote.EvidenceMimeResolver
import com.example.ui.components.GlowingPrimaryButton
import com.example.ui.components.MicroLabel
import com.example.ui.components.PreSubmitAuditSheet
import com.example.ui.components.glassFieldColors
import com.example.ui.theme.ComplianceTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

private suspend fun stagePickedUriToCache(
    context: Context,
    uri: Uri,
    hintCategory: String? = null
): Triple<File, String, String>? = withContext(Dispatchers.IO) {
    runCatching {
        val rawMime = context.contentResolver.getType(uri)
        val rawName = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { c ->
                if (c.moveToFirst()) {
                    val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) c.getString(idx) else null
                } else null
            } ?: uri.lastPathSegment ?: "evidence_${System.currentTimeMillis()}"

        val resolved = EvidenceMimeResolver.resolve(rawName, rawMime, hintCategory)
        val safeBase = rawName.substringBeforeLast('.')
            .replace(Regex("[^a-zA-Z0-9_-]"), "_")
            .take(32)
            .ifBlank { "evidence" }
        val finalName = "$safeBase.${resolved.extension}"
        val dir = File(context.cacheDir, "picked_evidence").apply { if (!exists()) mkdirs() }
        val dest = File(dir, "${System.currentTimeMillis()}_$finalName")
        context.contentResolver.openInputStream(uri)?.use { input ->
            FileOutputStream(dest).use { output -> input.copyTo(output) }
        }
        if (dest.exists() && dest.length() > 0L) Triple(dest, finalName, resolved.category) else null
    }.getOrNull()
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReportFormSheet(
    editingReport: ComplianceReport?,
    sourceDraft: OfflineDraft?,
    staffList: List<StaffMember>,
    classes: List<Classroom>,
    subjects: List<SubjectItem>,
    customChecks: List<ComplianceCheck>,
    historicalReports: List<ComplianceReport> = emptyList(),
    autoFillEnabled: Boolean,
    isLoading: Boolean,
    onAddCustomCheck: (ComplianceDivision, String, String) -> Unit,
    onSaveAsDraft: ((title: String, notes: String, file: File?, uri: Uri?, mediaType: String, mediaName: String?) -> Unit)? = null,
    onDismiss: () -> Unit,
    onSubmit: (
        division: ComplianceDivision,
        targetType: String,
        staff: StaffMember?,
        classroom: Classroom?,
        subject: SubjectItem?,
        isGroupReport: Boolean,
        groupMembers: List<GroupReportMember>,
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
        cleanDraftMedia: Boolean
    ) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val ext = ComplianceTheme.extended
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var division by remember {
        mutableStateOf(
            ComplianceDivision.fromAny(editingReport?.division) ?: ComplianceDivision.ACADEMIC
        )
    }
    var targetType by remember {
        mutableStateOf(
            editingReport?.targetType
                ?: if (division == ComplianceDivision.CDS || division == ComplianceDivision.OPERATIONS) "division" else "staff"
        )
    }
    var isGroupReport by remember { mutableStateOf(editingReport?.isGroupReport ?: false) }
    var groupMembers by remember { mutableStateOf(editingReport?.groupMembers.orEmpty()) }

    var classTierFilter by remember {
        mutableStateOf(
            if (
                editingReport != null &&
                (editingReport.category.equals("Mentorship", true) ||
                    editingReport.staffGroup.equals("Mentorship", true))
            ) {
                "Mentorship"
            } else {
                "All Tiers"
            }
        )
    }
    val isAcademicMentorship = division == ComplianceDivision.ACADEMIC &&
        classTierFilter.equals("Mentorship", ignoreCase = true)
    var staffSearch by remember { mutableStateOf("") }
    var selectedStaff by remember {
        mutableStateOf(
            editingReport?.staffId?.let { id -> staffList.firstOrNull { it.id == id } }
                ?: editingReport?.staffName?.let { n -> staffList.firstOrNull { it.name.equals(n, true) } }
        )
    }
    var selectedClass by remember {
        mutableStateOf(
            editingReport?.classId?.let { id -> classes.firstOrNull { it.id == id } }
                ?: editingReport?.className?.let { n -> classes.firstOrNull { it.name.equals(n, true) } }
        )
    }
    var selectedSubject by remember {
        mutableStateOf(
            editingReport?.subjectId?.let { id -> subjects.firstOrNull { it.id == id } }
                ?: editingReport?.subject?.let { n -> subjects.firstOrNull { it.name.equals(n, true) } }
        )
    }

    var operationScope by remember {
        mutableStateOf(
            editingReport?.category?.takeIf { it in ComplianceTaxonomy.operationSubScopes } ?: "Maintenance"
        )
    }
    var selectedBus by remember { mutableStateOf("Bus 1") }
    var opPersonOrLocation by remember { mutableStateOf(editingReport?.assignedLocation.orEmpty()) }
    var showOpSuggestions by remember { mutableStateOf(false) }
    val opNameHistory = remember(historicalReports, operationScope, division) {
        if (division == ComplianceDivision.OPERATIONS) {
            OperationNameSuggester.buildHistory(historicalReports, operationScope)
        } else {
            emptyList()
        }
    }
    val opSuggestions = remember(opNameHistory, opPersonOrLocation) {
        OperationNameSuggester.suggest(opNameHistory, opPersonOrLocation, limit = 6)
    }
    var studentNamesArm by remember { mutableStateOf(editingReport?.className.orEmpty()) }
    var incidentDate by remember {
        mutableStateOf(editingReport?.incidentDate ?: sourceDraft?.incidentDate ?: AcademicWeekEngine.todayIso())
    }
    var exceptionText by remember {
        mutableStateOf(editingReport?.exceptionText ?: sourceDraft?.notes.orEmpty())
    }
    var effectText by remember { mutableStateOf(editingReport?.effectText.orEmpty()) }
    var formValidationError by remember { mutableStateOf<String?>(null) }

    val checks = remember(division, operationScope, customChecks) {
        ComplianceTaxonomy.getApplicableChecks(division, operationScope, customChecks)
    }
    var selectedCheck by remember(division, operationScope, checks.size) {
        mutableStateOf(
            checks.firstOrNull { it.name.equals(editingReport?.complianceCheck, true) || it.id == editingReport?.checkId }
                ?: checks.firstOrNull()
        )
    }

    var showStaffMenu by remember { mutableStateOf(false) }
    var showClassMenu by remember { mutableStateOf(false) }
    var showSubjectMenu by remember { mutableStateOf(false) }
    var classSearchQuery by remember { mutableStateOf("") }
    var subjectSearchQuery by remember { mutableStateOf("") }
    var showCheckMenu by remember { mutableStateOf(false) }
    var checkSearchQuery by remember { mutableStateOf("") }
    var showBusMenu by remember { mutableStateOf(false) }
    var showCustomCheckDialog by remember { mutableStateOf(false) }
    var showNoEvidenceWarning by remember { mutableStateOf(false) }
    var cleanDraftMedia by remember { mutableStateOf(true) }

    // Media attachments — handle both local file paths and content:// URIs from drafts
    var localMediaFile by remember {
        mutableStateOf(
            sourceDraft?.mediaPath
                ?.takeIf { !it.startsWith("content://", true) }
                ?.removePrefix("file://")
                ?.let { File(it) }
                ?.takeIf { it.exists() }
        )
    }
    var pickedMediaUri by remember {
        mutableStateOf(
            sourceDraft?.mediaPath
                ?.takeIf { it.startsWith("content://", true) }
                ?.let { Uri.parse(it) }
        )
    }
    var evidenceType by remember {
        mutableStateOf(editingReport?.evidenceType ?: sourceDraft?.mediaType ?: "none")
    }
    var evidenceName by remember {
        mutableStateOf(editingReport?.evidenceName ?: sourceDraft?.mediaName)
    }
    var isStagingMedia by remember { mutableStateOf(false) }

    var pendingPhotoFile by remember { mutableStateOf<File?>(null) }
    var pendingVideoFile by remember { mutableStateOf<File?>(null) }
    var pendingCamMode by remember { mutableStateOf("photo") }

    val takePhotoLauncher = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val f = pendingPhotoFile
        pendingPhotoFile = null
        if (ok && f != null && f.exists() && f.length() > 0L) {
            localMediaFile = f
            pickedMediaUri = null
            evidenceType = "image"
            evidenceName = f.name
            formValidationError = null
        }
    }

    val captureVideoLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CaptureVideo()) { ok ->
        val f = pendingVideoFile
        pendingVideoFile = null
        if (ok && f != null && f.exists() && f.length() > 0L) {
            localMediaFile = f
            pickedMediaUri = null
            evidenceType = "video"
            evidenceName = f.name
            formValidationError = null
        }
    }

    val mediaPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            isStagingMedia = true
            scope.launch {
                val staged = stagePickedUriToCache(context, uri, null)
                if (staged != null) {
                    localMediaFile = staged.first
                    pickedMediaUri = null
                    evidenceName = staged.second
                    evidenceType = staged.third
                } else {
                    val mime = context.contentResolver.getType(uri).orEmpty()
                    pickedMediaUri = uri
                    localMediaFile = null
                    evidenceType = if (mime.startsWith("video/")) "video" else "image"
                    evidenceName = uri.lastPathSegment ?: "Picked media"
                }
                isStagingMedia = false
                formValidationError = null
            }
        }
    }

    val docPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            isStagingMedia = true
            scope.launch {
                val staged = stagePickedUriToCache(context, uri, "document")
                if (staged != null) {
                    localMediaFile = staged.first
                    pickedMediaUri = null
                    evidenceName = staged.second
                    evidenceType = staged.third
                } else {
                    pickedMediaUri = uri
                    localMediaFile = null
                    evidenceType = "document"
                    evidenceName = uri.lastPathSegment ?: "Attached document"
                }
                isStagingMedia = false
                formValidationError = null
            }
        }
    }

    // Audio memo recording
    var isRecordingAudio by remember { mutableStateOf(false) }
    var recorder by remember { mutableStateOf<MediaRecorder?>(null) }
    var recordingFile by remember { mutableStateOf<File?>(null) }

    DisposableEffect(Unit) {
        onDispose {
            runCatching {
                recorder?.stop()
                recorder?.release()
            }
        }
    }

    fun startAudioRecording() {
        val out = File(context.cacheDir, "audio_memo_${System.currentTimeMillis()}.m4a")
        val mr = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) MediaRecorder(context) else MediaRecorder()
        mr.apply {
            setAudioSource(MediaRecorder.AudioSource.MIC)
            setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            setAudioEncodingBitRate(96_000)
            setAudioSamplingRate(44_100)
            setOutputFile(out.absolutePath)
            prepare()
            start()
        }
        recordingFile = out
        recorder = mr
        isRecordingAudio = true
    }

    fun stopAudioRecording() {
        runCatching {
            recorder?.stop()
            recorder?.release()
        }
        recorder = null
        isRecordingAudio = false
        val f = recordingFile
        if (f != null && f.exists() && f.length() > 0L) {
            localMediaFile = f
            pickedMediaUri = null
            evidenceType = "audio"
            evidenceName = f.name
            formValidationError = null
        }
    }

    val audioPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startAudioRecording()
    }

    val camPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            if (pendingCamMode == "video") {
                val f = File(context.cacheDir, "report_video_${System.currentTimeMillis()}.mp4")
                pendingVideoFile = f
                val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", f)
                captureVideoLauncher.launch(uri)
            } else {
                val f = File(context.cacheDir, "report_photo_${System.currentTimeMillis()}.jpg")
                pendingPhotoFile = f
                val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", f)
                takePhotoLauncher.launch(uri)
            }
        }
    }

    val isManualCategory = selectedCheck?.id?.startsWith("custom", ignoreCase = true) == true ||
        selectedCheck?.id.equals("none-listed", ignoreCase = true)

    fun runAutoFill(force: Boolean = true) {
        if (isManualCategory) return
        if (!force && !autoFillEnabled) return
        val effectiveStaffName = if (division == ComplianceDivision.ACADEMIC && isGroupReport && groupMembers.isNotEmpty()) {
            groupMembers.joinToString(", ") { it.staffName }
        } else {
            selectedStaff?.name.orEmpty()
        }
        val effectiveClassName = if (isAcademicMentorship) {
            ""
        } else if (division == ComplianceDivision.ACADEMIC && isGroupReport && groupMembers.isNotEmpty()) {
            groupMembers.map { it.className }.distinct().joinToString(", ")
        } else {
            selectedClass?.name.orEmpty()
        }
        val res = ComplianceAutoFillEngine.generate(
            division = division,
            targetType = targetType,
            checkId = selectedCheck?.id.orEmpty(),
            checkName = selectedCheck?.name.orEmpty(),
            staffName = effectiveStaffName,
            className = effectiveClassName,
            subjectName = if (isAcademicMentorship) "" else selectedSubject?.name.orEmpty(),
            driverName = opPersonOrLocation,
            selectedBus = selectedBus,
            minderName = opPersonOrLocation,
            minderLocation = opPersonOrLocation,
            securityName = opPersonOrLocation,
            maintenanceLocation = opPersonOrLocation,
            studentNamesArm = studentNamesArm,
            operationScope = operationScope
        )
        exceptionText = res.exceptionText
        effectText = res.effectText
    }

    val filteredClasses = remember(classes, classTierFilter) {
        if (classTierFilter == "All Tiers") classes else classes.filter { it.section.equals(classTierFilter, true) }
    }
    fun matchesAllocationLevelFilter(staff: StaffMember, selectedTier: String): Boolean {
        if (selectedTier == "All Tiers" || selectedTier.equals("Mentorship", ignoreCase = true)) return true
        val normTier = selectedTier.trim().lowercase()
        val alloc = staff.allocationLevel?.trim()?.uppercase().orEmpty()
        if (alloc.isNotEmpty()) {
            if ((alloc == "SNR_JNR_PRIMARY" || alloc == "JUNIOR_SENIOR_PRIMARY") &&
                (normTier.contains("junior primary") || normTier.contains("senior primary"))) {
                return true
            }
            if ((alloc == "SNR_JNR_SECONDARY" || alloc == "JUNIOR_SENIOR_SECONDARY") &&
                (normTier.contains("junior secondary") || normTier.contains("senior secondary"))) {
                return true
            }
            val matchesExact = when (alloc) {
                "NURSERY", "NURSERY_KG" -> normTier.contains("nursery") || normTier.contains("kg")
                "JUNIOR_PRIMARY" -> normTier.contains("junior primary")
                "SENIOR_PRIMARY" -> normTier.contains("senior primary")
                "JUNIOR_SECONDARY" -> normTier.contains("junior secondary")
                "SENIOR_SECONDARY" -> normTier.contains("senior secondary")
                else -> false
            }
            return matchesExact
        }
        val loc = staff.assignedLocation.lowercase()
        return when {
            normTier.contains("nursery") -> loc.contains("nursery") || loc.contains("kg")
            normTier.contains("junior primary") -> loc.contains("junior primary") || loc.contains("jnr pri") || loc.contains("basic 1") || loc.contains("basic 2") || loc.contains("basic 3")
            normTier.contains("senior primary") -> loc.contains("senior primary") || loc.contains("snr pri") || loc.contains("basic 4") || loc.contains("basic 5") || loc.contains("basic 6")
            normTier.contains("junior secondary") -> loc.contains("junior secondary") || loc.contains("jnr sec") || loc.contains("jss")
            normTier.contains("senior secondary") -> loc.contains("senior secondary") || loc.contains("snr sec") || loc.contains("sss") || loc.contains("ss ")
            else -> true
        }
    }
    val activeStaff = remember(staffList, division, staffSearch, classTierFilter) {
        val q = staffSearch.trim().lowercase()
        staffList.filter { it.isActive }.filter { s ->
            val deptMatch = when (division) {
                ComplianceDivision.ACADEMIC -> s.department.contains("academ", true)
                ComplianceDivision.OPERATIONS -> s.department.contains("oper", true) || s.category.contains("non", true)
                else -> true
            }
            val tierMatch = if (division == ComplianceDivision.ACADEMIC) {
                matchesAllocationLevelFilter(s, classTierFilter)
            } else {
                true
            }
            val qMatch = q.isBlank() || s.name.lowercase().contains(q) || s.staffCode.lowercase().contains(q)
            deptMatch && tierMatch && qMatch
        }
    }

    val hasEvidence = localMediaFile != null || pickedMediaUri != null || !editingReport?.evidenceUrl.isNullOrBlank()

    fun validateBeforeSubmit(): Boolean {
        if (division == ComplianceDivision.ACADEMIC) {
            if (isGroupReport) {
                if (groupMembers.isEmpty()) {
                    formValidationError = "Please add at least one staff member to the Academic Group Report."
                    return false
                }
            } else if (selectedStaff == null) {
                formValidationError = "Please select an active staff member from the Staff Roster for Academic exceptions."
                return false
            }
        }
        if (division == ComplianceDivision.DISCIPLINE && targetType == "staff" && selectedStaff == null) {
            formValidationError = "Please select the monitoring staff member from the Staff Roster."
            return false
        }
        if (exceptionText.isBlank()) {
            formValidationError = "Please describe the observed compliance exception."
            return false
        }
        if (effectText.isBlank()) {
            formValidationError = "Please enter the operational or academic effect (or tap Auto-Fill)."
            return false
        }
        formValidationError = null
        return true
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = if (ext.isDark) Color(0xFF131720) else Color(0xFFF4F7FB),
        contentColor = MaterialTheme.colorScheme.onSurface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .imePadding()
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (editingReport != null) "Edit Exception" else "Log Compliance Exception",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.ExtraBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Default.Close, contentDescription = "Close", tint = MaterialTheme.colorScheme.onSurface)
                }
            }

            MicroLabel("Division")
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ComplianceDivision.entries.forEach { div ->
                    FilterChip(
                        selected = division == div,
                        onClick = {
                            division = div
                            targetType = when (div) {
                                ComplianceDivision.CDS, ComplianceDivision.OPERATIONS -> "division"
                                ComplianceDivision.DISCIPLINE -> "division"
                                ComplianceDivision.ACADEMIC -> if (isGroupReport) "division" else "staff"
                            }
                            formValidationError = null
                        },
                        label = { Text(div.label) },
                        modifier = Modifier.testTag("form_div_${div.key}")
                    )
                }
            }

            if (division == ComplianceDivision.ACADEMIC) {
                // Single Staff vs Group Report Mode (matches Compliance Web)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = !isGroupReport,
                        onClick = {
                            isGroupReport = false
                            targetType = "staff"
                        },
                        leadingIcon = { Icon(Icons.Default.Person, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        label = { Text("Single Staff") }
                    )
                    FilterChip(
                        selected = isGroupReport,
                        onClick = {
                            isGroupReport = true
                            targetType = "division"
                            val currentStaff = selectedStaff
                            if (currentStaff != null && groupMembers.none { it.staffId == currentStaff.id }) {
                                groupMembers = groupMembers + GroupReportMember(
                                    staffId = currentStaff.id,
                                    staffCode = currentStaff.staffCode,
                                    staffName = currentStaff.name,
                                    staffGroup = if (isAcademicMentorship) "Mentorship" else currentStaff.staffGroup,
                                    role = currentStaff.role,
                                    classId = if (isAcademicMentorship) null else selectedClass?.id,
                                    className = if (isAcademicMentorship) "None" else (selectedClass?.name ?: "None"),
                                    subjectId = if (isAcademicMentorship) null else selectedSubject?.id,
                                    subjectName = if (isAcademicMentorship) "General" else (selectedSubject?.name ?: "General")
                                )
                            }
                            formValidationError = null
                        },
                        leadingIcon = { Icon(Icons.Default.Groups, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        label = { Text("Group Report (${groupMembers.size})") }
                    )
                }

                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    ComplianceTaxonomy.academicClassTiers.forEach { tier ->
                        FilterChip(
                            selected = classTierFilter == tier,
                            onClick = {
                                classTierFilter = tier
                                if (tier.equals("Mentorship", ignoreCase = true)) {
                                    selectedClass = null
                                    selectedSubject = null
                                }
                            },
                            label = { Text(tier) }
                        )
                    }
                }

                if (!isAcademicMentorship) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Box(modifier = Modifier.weight(1f)) {
                        OutlinedButton(
                            onClick = {
                                classSearchQuery = ""
                                showClassMenu = true
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(selectedClass?.name ?: "Select Class", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        DropdownMenu(
                            expanded = showClassMenu,
                            onDismissRequest = { showClassMenu = false },
                            modifier = Modifier.heightIn(max = 320.dp)
                        ) {
                            Box(modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
                                OutlinedTextField(
                                    value = classSearchQuery,
                                    onValueChange = { classSearchQuery = it },
                                    placeholder = { Text("Search class...", style = MaterialTheme.typography.bodySmall) },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                            val q = classSearchQuery.trim().lowercase()
                            val matchingClasses = if (q.isBlank()) filteredClasses else filteredClasses.filter { it.name.lowercase().contains(q) }
                            if (matchingClasses.isEmpty()) {
                                DropdownMenuItem(
                                    text = { Text("No matching classes", color = MaterialTheme.colorScheme.onSurfaceVariant) },
                                    onClick = { showClassMenu = false },
                                    enabled = false
                                )
                            } else {
                                matchingClasses.forEach { c ->
                                    DropdownMenuItem(
                                        text = { Text(c.name) },
                                        onClick = { selectedClass = c; classSearchQuery = ""; showClassMenu = false }
                                    )
                                }
                            }
                        }
                    }
                    Box(modifier = Modifier.weight(1f)) {
                        OutlinedButton(
                            onClick = {
                                subjectSearchQuery = ""
                                showSubjectMenu = true
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(selectedSubject?.name ?: "Select Subject", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        DropdownMenu(
                            expanded = showSubjectMenu,
                            onDismissRequest = { showSubjectMenu = false },
                            modifier = Modifier.heightIn(max = 320.dp)
                        ) {
                            Box(modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
                                OutlinedTextField(
                                    value = subjectSearchQuery,
                                    onValueChange = { subjectSearchQuery = it },
                                    placeholder = { Text("Search subject...", style = MaterialTheme.typography.bodySmall) },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                            val sq = subjectSearchQuery.trim().lowercase()
                            val matchingSubjects = if (sq.isBlank()) subjects else subjects.filter { it.name.lowercase().contains(sq) }
                            if (matchingSubjects.isEmpty()) {
                                DropdownMenuItem(
                                    text = { Text("No matching subjects", color = MaterialTheme.colorScheme.onSurfaceVariant) },
                                    onClick = { showSubjectMenu = false },
                                    enabled = false
                                )
                            } else {
                                matchingSubjects.forEach { subj ->
                                    DropdownMenuItem(
                                        text = { Text(subj.name) },
                                        onClick = { selectedSubject = subj; subjectSearchQuery = ""; showSubjectMenu = false }
                                    )
                                }
                            }
                        }
                    }
                }
                }

                OutlinedButton(
                    onClick = {
                        staffSearch = ""
                        showStaffMenu = true
                    },
                    modifier = Modifier.fillMaxWidth().testTag("form_select_staff_button")
                ) {
                    Icon(
                        if (isGroupReport) Icons.Default.Groups else Icons.Default.Person,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = if (isGroupReport) {
                            if (groupMembers.isEmpty()) "Select Staff Members for Group"
                            else "Manage Group Staff (${groupMembers.size} selected)"
                        } else {
                            selectedStaff?.let { "${it.name} (${it.staffCode})" } ?: "Select Staff Member"
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                if (isGroupReport && groupMembers.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        MicroLabel("Selected Group Staff (${groupMembers.size})")
                        groupMembers.forEach { gm ->
                            Surface(
                                color = ext.glassBottom,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "${gm.staffName} (${gm.staffCode})",
                                            style = MaterialTheme.typography.bodySmall,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Text(
                                            text = "${gm.className} • ${gm.subjectName}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    IconButton(
                                        onClick = { groupMembers = groupMembers.filterNot { it.staffId == gm.staffId } },
                                        modifier = Modifier.size(28.dp)
                                    ) {
                                        Icon(Icons.Default.Close, contentDescription = "Remove", modifier = Modifier.size(16.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (division == ComplianceDivision.OPERATIONS) {
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ComplianceTaxonomy.operationSubScopes.forEach { sc ->
                        FilterChip(
                            selected = operationScope == sc,
                            onClick = { operationScope = sc },
                            label = { Text(sc) }
                        )
                    }
                }
                if (operationScope == "Transport") {
                    Box {
                        OutlinedButton(onClick = { showBusMenu = true }, modifier = Modifier.fillMaxWidth()) {
                            Text("Fleet Vehicle: $selectedBus")
                        }
                        DropdownMenu(expanded = showBusMenu, onDismissRequest = { showBusMenu = false }) {
                            ComplianceTaxonomy.fleetBuses.forEach { b ->
                                DropdownMenuItem(
                                    text = { Text(b) },
                                    onClick = { selectedBus = b; showBusMenu = false }
                                )
                            }
                        }
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(
                        value = opPersonOrLocation,
                        onValueChange = {
                            opPersonOrLocation = it
                            showOpSuggestions = true
                        },
                        label = {
                            Text(
                                when (operationScope) {
                                    "Transport" -> "Driver Name"
                                    "Minders" -> "Minder Name & Wing"
                                    "Security" -> "Security Officer / Post"
                                    else -> "Facility Location / Unit"
                                }
                            )
                        },
                        singleLine = true,
                        colors = glassFieldColors(),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .onFocusChanged { focusState ->
                                if (focusState.isFocused) {
                                    showOpSuggestions = true
                                }
                            }
                    )

                    if (showOpSuggestions && opSuggestions.isNotEmpty()) {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            tonalElevation = 4.dp,
                            shadowElevation = 6.dp,
                            color = MaterialTheme.colorScheme.surface,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 220.dp)
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .verticalScroll(rememberScrollState())
                                    .padding(vertical = 6.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
                                ) {
                                    Icon(
                                        Icons.Default.History,
                                        contentDescription = null,
                                        modifier = Modifier.size(14.dp),
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                    Text(
                                        text = if (opPersonOrLocation.isBlank()) {
                                            "Suggested $operationScope names"
                                        } else {
                                            "Closest $operationScope matches"
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                opSuggestions.forEach { suggestion ->
                                    val isExact = opPersonOrLocation.trim().equals(suggestion.name, ignoreCase = true)
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable {
                                                opPersonOrLocation = suggestion.name
                                                showOpSuggestions = false
                                            }
                                            .padding(horizontal = 14.dp, vertical = 10.dp)
                                    ) {
                                        Text(
                                            text = suggestion.name,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = if (isExact) FontWeight.Bold else FontWeight.Medium,
                                            color = if (isExact) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Text(
                                                text = "${suggestion.count}×",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                            if (isExact) {
                                                Icon(
                                                    Icons.Default.Check,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(16.dp),
                                                    tint = MaterialTheme.colorScheme.primary
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (division == ComplianceDivision.DISCIPLINE) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = targetType == "division",
                        onClick = { targetType = "division" },
                        label = { Text("Student Decorum") }
                    )
                    FilterChip(
                        selected = targetType == "staff",
                        onClick = { targetType = "staff" },
                        label = { Text("Staff Monitor") }
                    )
                }
                if (targetType == "division") {
                    OutlinedTextField(
                        value = studentNamesArm,
                        onValueChange = { studentNamesArm = it },
                        label = { Text("Student Name(s) & Class Arm") },
                        singleLine = true,
                        colors = glassFieldColors(),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                } else {
                    OutlinedButton(
                        onClick = {
                            staffSearch = ""
                            showStaffMenu = true
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(selectedStaff?.name ?: "Select Monitoring Staff")
                    }
                }
            }

            // Compliance Categories Picker (Searchable, NO IDs displayed)
            MicroLabel("Compliance Categories")
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = {
                        checkSearchQuery = ""
                        showCheckMenu = true
                    },
                    modifier = Modifier.weight(1f).testTag("form_select_category_button")
                ) {
                    Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        selectedCheck?.name ?: "Select Compliance Category",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(onClick = { showCustomCheckDialog = true }) {
                    Icon(Icons.Default.Add, contentDescription = "Add Custom Compliance Category")
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = incidentDate,
                    onValueChange = { incidentDate = it },
                    label = { Text("Incident Date") },
                    singleLine = true,
                    colors = glassFieldColors(),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.weight(1f)
                )
                if (autoFillEnabled && !isManualCategory) {
                    OutlinedButton(
                        onClick = { runAutoFill(true) },
                        modifier = Modifier.testTag("autofill_narrative_button")
                    ) {
                        Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Auto-Fill")
                    }
                }
            }

            OutlinedTextField(
                value = exceptionText,
                onValueChange = { exceptionText = it; formValidationError = null },
                label = { Text("Exception Observation") },
                minLines = 3,
                colors = glassFieldColors(),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth().testTag("form_exception_text")
            )

            OutlinedTextField(
                value = effectText,
                onValueChange = { effectText = it; formValidationError = null },
                label = { Text("Operational / Academic Effect") },
                minLines = 2,
                colors = glassFieldColors(),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth().testTag("form_effect_text")
            )

            MicroLabel("Evidence Attachment")
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(onClick = {
                    pendingCamMode = "photo"
                    if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                        val f = File(context.cacheDir, "report_photo_${System.currentTimeMillis()}.jpg")
                        pendingPhotoFile = f
                        takePhotoLauncher.launch(FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", f))
                    } else camPermLauncher.launch(Manifest.permission.CAMERA)
                }) {
                    Icon(Icons.Default.CameraAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Photo")
                }
                OutlinedButton(onClick = {
                    pendingCamMode = "video"
                    if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                        val f = File(context.cacheDir, "report_video_${System.currentTimeMillis()}.mp4")
                        pendingVideoFile = f
                        captureVideoLauncher.launch(FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", f))
                    } else camPermLauncher.launch(Manifest.permission.CAMERA)
                }) {
                    Icon(Icons.Default.Videocam, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Video")
                }
                OutlinedButton(onClick = {
                    mediaPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
                }) {
                    Icon(Icons.Default.PhotoLibrary, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Gallery")
                }
                OutlinedButton(onClick = {
                    docPicker.launch(
                        arrayOf(
                            "application/pdf",
                            "application/msword",
                            "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                            "text/plain"
                        )
                    )
                }) {
                    Icon(Icons.Default.Description, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Document")
                }
                OutlinedButton(onClick = {
                    if (isRecordingAudio) stopAudioRecording()
                    else if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) startAudioRecording()
                    else audioPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                }) {
                    Icon(if (isRecordingAudio) Icons.Default.Stop else Icons.Default.Mic, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(if (isRecordingAudio) "Stop Audio" else "Voice Memo")
                }
            }

            if (isStagingMedia) {
                Text(
                    text = "Preparing selected media attachment...",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }

            if (evidenceType != "none" && (!evidenceName.isNullOrBlank() || hasEvidence)) {
                Surface(
                    color = ext.emeraldContainer,
                    contentColor = ext.emerald,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Attached (${evidenceType.uppercase()}): ${evidenceName ?: "Evidence Media"}",
                            style = MaterialTheme.typography.bodySmall,
                            color = ext.emerald,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        if (localMediaFile != null || pickedMediaUri != null) {
                            IconButton(
                                onClick = {
                                    localMediaFile = null
                                    pickedMediaUri = null
                                    if (editingReport?.evidenceUrl.isNullOrBlank()) {
                                        evidenceType = "none"
                                        evidenceName = null
                                    }
                                },
                                modifier = Modifier.size(26.dp)
                            ) {
                                Icon(Icons.Default.Close, contentDescription = "Remove attachment", tint = ext.emerald, modifier = Modifier.size(15.dp))
                            }
                        }
                    }
                }
            }

            if (!formValidationError.isNullOrBlank()) {
                Surface(
                    color = ext.roseContainer,
                    contentColor = ext.rose,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = formValidationError.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = ext.rose,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }

            if (sourceDraft != null && !sourceDraft.mediaPath.isNullOrBlank()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = cleanDraftMedia, onCheckedChange = { cleanDraftMedia = it })
                    Text(
                        text = "Clean local draft media after submission",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }

            fun performSubmit() {
                onSubmit(
                    division,
                    if (division == ComplianceDivision.ACADEMIC && isGroupReport) "division" else targetType,
                    if (isGroupReport) null else selectedStaff,
                    if (isAcademicMentorship) null else selectedClass,
                    if (isAcademicMentorship) null else selectedSubject,
                    division == ComplianceDivision.ACADEMIC && isGroupReport,
                    if (division == ComplianceDivision.ACADEMIC && isGroupReport) groupMembers else emptyList(),
                    if (isAcademicMentorship) "Mentorship" else operationScope,
                    if (division == ComplianceDivision.OPERATIONS) {
                        if (operationScope == "Transport") "$selectedBus ($opPersonOrLocation)" else opPersonOrLocation
                    } else studentNamesArm,
                    opPersonOrLocation,
                    selectedCheck,
                    incidentDate,
                    exceptionText,
                    effectText,
                    localMediaFile,
                    pickedMediaUri,
                    evidenceType,
                    evidenceName,
                    cleanDraftMedia
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                if (editingReport == null && onSaveAsDraft != null) {
                    OutlinedButton(
                        onClick = {
                            val draftTitle = selectedCheck?.name ?: "${division.label} Draft"
                            onSaveAsDraft(
                                draftTitle,
                                exceptionText,
                                localMediaFile,
                                pickedMediaUri,
                                evidenceType,
                                evidenceName
                            )
                        },
                        enabled = !isLoading && !isStagingMedia,
                        shape = CircleShape,
                        modifier = Modifier.height(54.dp)
                    ) {
                        Icon(Icons.Default.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Draft", fontWeight = FontWeight.Bold)
                    }
                }

                GlowingPrimaryButton(
                    onClick = {
                        if (validateBeforeSubmit()) {
                            showNoEvidenceWarning = true
                        }
                    },
                    enabled = !isLoading && !isStagingMedia && exceptionText.isNotBlank(),
                    modifier = Modifier.weight(1f).testTag("submit_report_button")
                ) {
                    Text(
                        if (isLoading) "Uploading & Saving..." else "Submit Exception Report",
                        fontWeight = FontWeight.ExtraBold
                    )
                }
            }
            Spacer(Modifier.height(14.dp))

            if (showNoEvidenceWarning) {
                Dialog(
                    onDismissRequest = { showNoEvidenceWarning = false },
                    properties = DialogProperties(usePlatformDefaultWidth = false)
                ) {
                    Box(modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
                        PreSubmitAuditSheet(
                            checks = listOf(
                                "${division.label} • ${selectedCheck?.name ?: "Standard Check"}" to (selectedCheck != null),
                                "Observation & Impact Entered" to (exceptionText.isNotBlank() && effectText.isNotBlank()),
                                "Date Anchored ($incidentDate)" to incidentDate.isNotBlank(),
                                (if (hasEvidence) "Evidence Attached (${evidenceType.uppercase()})" else "No Media Attached (Optional — tap X to attach)") to hasEvidence
                            ),
                            isLoading = isLoading,
                            onDismiss = { showNoEvidenceWarning = false },
                            onSubmit = {
                                showNoEvidenceWarning = false
                                performSubmit()
                            }
                        )
                    }
                }
            }
        }
    }

    if (showStaffMenu) {
        val isMultiGroup = division == ComplianceDivision.ACADEMIC && isGroupReport
        val staffCandidates = remember(staffList, division, staffSearch) {
            fun lev(a: String, b: String): Int {
                if (a == b) return 0
                if (a.isEmpty()) return b.length
                if (b.isEmpty()) return a.length
                val row = IntArray(b.length + 1) { it }
                for (i in 1..a.length) {
                    var prev = i - 1
                    row[0] = i
                    for (j in 1..b.length) {
                        val tmp = row[j]
                        val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                        row[j] = minOf(row[j] + 1, row[j - 1] + 1, prev + cost)
                        prev = tmp
                    }
                }
                return row[b.length]
            }
            fun fuzzyMatch(haystack: String, query: String): Boolean {
                if (query.isBlank() || haystack.contains(query)) return true
                val qTokens = query.split(Regex("\\s+")).filter { it.isNotBlank() }
                val hTokens = haystack.split(Regex("[\\s\\-_/.,()]+")).filter { it.isNotBlank() }
                val allMatch = qTokens.all { qt ->
                    hTokens.any { ht ->
                        if (ht.contains(qt) || qt.startsWith(ht)) true
                        else {
                            val maxDist = if (qt.length >= 6) 2 else if (qt.length >= 3) 1 else 0
                            maxDist > 0 && kotlin.math.abs(ht.length - qt.length) <= maxDist && lev(qt, ht) <= maxDist
                        }
                    }
                }
                if (allMatch) return true
                var qi = 0
                for (ch in haystack) {
                    if (qi < query.length && ch == query[qi]) qi++
                }
                return qi == query.length
            }
            val q = staffSearch.trim().lowercase()
            staffList.filter { it.isActive }.filter { s ->
                val d = s.department.lowercase()
                val isAcademic = d.isBlank() || d.contains("academ") || (!d.contains("oper") && !d.contains("disc") && !d.contains("cds"))
                val hay = "${s.name} ${s.staffCode} ${s.staffGroup}".lowercase()
                isAcademic && fuzzyMatch(hay, q)
            }
        }
        AlertDialog(
            onDismissRequest = { showStaffMenu = false },
            containerColor = if (ext.isDark) Color(0xFF151923) else Color(0xFFF6F8FC),
            titleContentColor = MaterialTheme.colorScheme.onSurface,
            textContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            title = {
                Text(
                    if (isMultiGroup) "Select Group Staff (${groupMembers.size})" else "Select Staff Member",
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = staffSearch,
                        onValueChange = { staffSearch = it },
                        placeholder = { Text("Search staff by name or code...") },
                        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                        trailingIcon = {
                            if (staffSearch.isNotBlank()) {
                                IconButton(onClick = { staffSearch = "" }) {
                                    Icon(Icons.Default.Close, contentDescription = "Clear")
                                }
                            }
                        },
                        singleLine = true,
                        colors = glassFieldColors(),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth().testTag("staff_picker_search")
                    )

                    if (staffCandidates.isEmpty()) {
                        Text(
                            text = "No active staff match your search.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        LazyColumn(
                            modifier = Modifier.fillMaxWidth().height(280.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            itemsIndexed(staffCandidates, key = { idx, s -> "${idx}_${s.id}" }) { _, s ->
                                val isSelected = if (isMultiGroup) {
                                    groupMembers.any { it.staffId == s.id }
                                } else {
                                    selectedStaff?.id == s.id
                                }
                                Surface(
                                    color = if (isSelected) MaterialTheme.colorScheme.primaryContainer else ext.glassBottom,
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            if (isMultiGroup) {
                                                groupMembers = if (isSelected) {
                                                    groupMembers.filterNot { it.staffId == s.id }
                                                } else {
                                                    groupMembers + GroupReportMember(
                                                        staffId = s.id,
                                                        staffCode = s.staffCode,
                                                        staffName = s.name,
                                                        staffGroup = if (isAcademicMentorship) "Mentorship" else s.staffGroup,
                                                        role = s.role,
                                                        classId = if (isAcademicMentorship) null else selectedClass?.id,
                                                        className = if (isAcademicMentorship) "None" else (selectedClass?.name ?: "None"),
                                                        subjectId = if (isAcademicMentorship) null else selectedSubject?.id,
                                                        subjectName = if (isAcademicMentorship) "General" else (selectedSubject?.name ?: "General")
                                                    )
                                                }
                                                formValidationError = null
                                            } else {
                                                selectedStaff = s
                                                formValidationError = null
                                                showStaffMenu = false
                                            }
                                        }
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = s.name,
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = FontWeight.SemiBold,
                                                color = MaterialTheme.colorScheme.onSurface
                                            )
                                            Text(
                                                text = listOfNotNull(s.staffCode.takeIf { it.isNotBlank() }, s.staffGroup.takeIf { it.isNotBlank() }).joinToString(" • "),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        if (isMultiGroup) {
                                            Checkbox(
                                                checked = isSelected,
                                                onCheckedChange = null
                                            )
                                        } else if (isSelected) {
                                            Icon(
                                                Icons.Default.Check,
                                                contentDescription = "Selected",
                                                tint = MaterialTheme.colorScheme.primary
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(onClick = { showStaffMenu = false }) {
                    Text(if (isMultiGroup) "Done (${groupMembers.size})" else "Close")
                }
            }
        )
    }

    if (showCheckMenu) {
        val filteredChecks = remember(checks, checkSearchQuery) {
            val q = checkSearchQuery.trim().lowercase()
            if (q.isBlank()) checks
            else checks.filter {
                it.name.lowercase().contains(q) ||
                    it.category.lowercase().contains(q) ||
                    it.subSection.lowercase().contains(q)
            }
        }
        AlertDialog(
            onDismissRequest = { showCheckMenu = false },
            containerColor = if (ext.isDark) Color(0xFF151923) else Color(0xFFF6F8FC),
            titleContentColor = MaterialTheme.colorScheme.onSurface,
            textContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            title = { Text("Compliance Categories", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = checkSearchQuery,
                        onValueChange = { checkSearchQuery = it },
                        placeholder = { Text("Search compliance categories...") },
                        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                        trailingIcon = {
                            if (checkSearchQuery.isNotBlank()) {
                                IconButton(onClick = { checkSearchQuery = "" }) {
                                    Icon(Icons.Default.Close, contentDescription = "Clear")
                                }
                            }
                        },
                        singleLine = true,
                        colors = glassFieldColors(),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth().testTag("category_picker_search")
                    )

                    if (filteredChecks.isEmpty()) {
                        Text(
                            text = "No matching compliance categories.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        LazyColumn(
                            modifier = Modifier.fillMaxWidth().height(300.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            itemsIndexed(filteredChecks, key = { idx, chk -> "${idx}_${chk.id}" }) { _, chk ->
                                val isSelected = selectedCheck?.name.equals(chk.name, ignoreCase = true)
                                Surface(
                                    color = if (isSelected) MaterialTheme.colorScheme.primaryContainer else ext.glassBottom,
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            selectedCheck = chk
                                            showCheckMenu = false
                                            if (autoFillEnabled && exceptionText.isBlank()) runAutoFill(true)
                                        }
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(
                                            text = chk.name,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier.weight(1f)
                                        )
                                        if (isSelected) {
                                            Spacer(Modifier.width(8.dp))
                                            Icon(
                                                Icons.Default.Check,
                                                contentDescription = "Selected",
                                                tint = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showCheckMenu = false }) { Text("Close") }
            }
        )
    }

    if (showCustomCheckDialog) {
        var newCheckName by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showCustomCheckDialog = false },
            containerColor = if (ext.isDark) Color(0xFF151923) else Color(0xFFF6F8FC),
            titleContentColor = MaterialTheme.colorScheme.onSurface,
            textContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            title = { Text("Add Custom Compliance Category") },
            text = {
                OutlinedTextField(
                    value = newCheckName,
                    onValueChange = { newCheckName = it },
                    label = { Text("Standard Name") },
                    singleLine = true,
                    colors = glassFieldColors(),
                    shape = RoundedCornerShape(14.dp)
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (newCheckName.isNotBlank()) {
                            onAddCustomCheck(division, newCheckName, division.label)
                            showCustomCheckDialog = false
                        }
                    }
                ) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { showCustomCheckDialog = false }) { Text("Cancel") } }
        )
    }
}
