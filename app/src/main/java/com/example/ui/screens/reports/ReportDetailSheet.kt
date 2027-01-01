package com.example.ui.screens.reports

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Attachment
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.local.ComplianceTaxonomy
import com.example.data.model.ComplianceCheck
import com.example.data.model.ComplianceReport
import com.example.data.model.ReportResolutionStatus
import com.example.data.model.UserRole
import com.example.domain.ReportClassifier
import com.example.ui.components.GlassCard
import com.example.ui.components.GlowingPrimaryButton
import com.example.ui.components.MicroLabel
import com.example.ui.components.MonoCodeText
import com.example.ui.components.ResolutionBadge
import com.example.ui.components.SeenBadge
import com.example.ui.components.glassFieldColors
import com.example.ui.theme.ComplianceTheme

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReportDetailSheet(
    report: ComplianceReport,
    userRole: UserRole,
    customChecks: List<ComplianceCheck>,
    onDismiss: () -> Unit,
    onToggleSeen: (ComplianceReport) -> Unit,
    onUpdateResolution: (ComplianceReport, ReportResolutionStatus, String) -> Unit,
    onRemapCheck: (ComplianceReport, ComplianceCheck) -> Unit,
    onEdit: (ComplianceReport) -> Unit,
    onDelete: (ComplianceReport) -> Unit,
    onResolveSignedUrl: suspend (String) -> Result<String>
) {
    val ext = ComplianceTheme.extended
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var showEvidenceViewer by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var showRemapDialog by remember { mutableStateOf(false) }
    var remapQuery by remember { mutableStateOf("") }
    var selectedStatus by remember(report.id) { mutableStateOf(report.status) }
    var resolutionNotes by remember(report.id) { mutableStateOf(report.resolutionNotes.orEmpty()) }

    val div = ReportClassifier.resolveDivision(report)
    val reportAreaScope = remember(report) {
        report.staffGroup.orEmpty().ifBlank { report.subject.orEmpty() }.ifBlank { report.category }
    }
    val applicableChecks = remember(div, reportAreaScope, customChecks) {
        val base = ComplianceTaxonomy.getApplicableChecks(div, reportAreaScope, customChecks)
        val areaLower = reportAreaScope.lowercase()
        base.filter { chk ->
            val idUp = chk.id.trim().uppercase()
            val catLow = chk.category.trim().lowercase()
            when (div) {
                com.example.data.model.ComplianceDivision.ACADEMIC ->
                    !idUp.startsWith("DIS") && catLow != "discipline"
                com.example.data.model.ComplianceDivision.DISCIPLINE ->
                    idUp.startsWith("DIS") || catLow == "discipline" || chk.division == div
                com.example.data.model.ComplianceDivision.OPERATIONS -> when {
                    areaLower.contains("transport") -> catLow.contains("transport") || Regex("^OPR([1-9]|1[0-2])$").matches(idUp)
                    areaLower.contains("maint") || areaLower.contains("facilit") ->
                        catLow.contains("maint") || catLow.contains("facilit") || Regex("^OPR(1[3-9]|2[0-4]|32)$").matches(idUp) || idUp == "OPR33"
                    areaLower.contains("hostel") || areaLower.contains("kitchen") ->
                        catLow.contains("hostel") || catLow.contains("kitchen") || Regex("^OPR(2[5-9]|30)$").matches(idUp) || idUp == "OPR33"
                    areaLower.contains("minder") -> catLow.contains("minder") || idUp in setOf("OPR31", "OPR33", "OPR34")
                    areaLower.contains("secur") -> catLow.contains("secur") || idUp.startsWith("SEC") || idUp in setOf("OPR33", "OPR34")
                    else -> true
                }
                else -> true
            }
        }.ifEmpty { base }
    }

    val filteredRemapChecks = remember(applicableChecks, remapQuery) {
        val q = remapQuery.trim().lowercase()
        if (q.isEmpty()) return@remember applicableChecks
        fun lev(a: String, b: String): Int {
            if (a == b) return 0
            if (a.isEmpty()) return b.length
            if (b.isEmpty()) return a.length
            var prev = IntArray(b.length + 1) { it }
            for (i in 1..a.length) {
                val curr = IntArray(b.length + 1)
                curr[0] = i
                for (j in 1..b.length) {
                    val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                    curr[j] = minOf(curr[j - 1] + 1, prev[j] + 1, prev[j - 1] + cost)
                }
                prev = curr
            }
            return prev[b.length]
        }
        val tokens = q.split(Regex("\\s+")).filter { it.isNotBlank() }
        applicableChecks.mapNotNull { chk ->
            val name = chk.name.lowercase()
            val cat = chk.category.lowercase()
            val words = "$name $cat".split(Regex("[^a-z0-9]+")).filter { it.isNotBlank() }
            var score = when {
                name == q -> 1000
                name.startsWith(q) -> 700
                name.contains(q) -> 500
                "$name $cat".contains(q) -> 350
                else -> 0
            }
            for (qt in tokens) {
                var best = 0
                for (w in words) {
                    if (w.startsWith(qt)) { best = maxOf(best, 120); continue }
                    if (w.contains(qt)) { best = maxOf(best, 80); continue }
                    val d = lev(qt, w)
                    val maxLen = maxOf(qt.length, w.length)
                    val sim = if (maxLen > 0) 1.0 - d.toDouble() / maxLen else 0.0
                    if (sim >= 0.45) best = maxOf(best, (sim * 100).toInt())
                }
                score += best
            }
            if (score >= 38) chk to score else null
        }.sortedByDescending { it.second }.map { it.first }
    }

    val evidencePreviewItems = remember(report) {
        val urls = if (report.evidenceUrls.isNotEmpty()) report.evidenceUrls else listOfNotNull(report.evidenceUrl)
        urls.filter { it.isNotBlank() }.mapIndexed { idx, url ->
            val type = report.evidenceTypes.getOrNull(idx) ?: report.evidenceType
            EvidencePreviewItem(
                id = "${report.id}_$idx",
                storedPath = url,
                mediaType = type,
                title = if (urls.size > 1) "${report.evidenceName ?: report.complianceCheck} (${idx + 1}/${urls.size})"
                else (report.evidenceName ?: report.complianceCheck),
                inspectorName = report.reporterName.ifBlank { "Compliance Officer" }
            )
        }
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
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                MonoCodeText(report.reportNumber)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SeenBadge(report.isSeen)
                    ResolutionBadge(report.status)
                }
            }

            Text(
                text = (report.staffName ?: report.assignedLocation ?: report.division).ifBlank { "Exception Record" },
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.ExtraBold
            )
            Text(
                text = "${div.label} • ${report.term} • Week ${report.weekNumber} • ${report.incidentDate}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            GlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 24.dp, contentPadding = 16.dp) {
                MicroLabel("Compliance Category Cited")
                Spacer(Modifier.height(4.dp))
                Text(
                    report.complianceCheck,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        MicroLabel("Division")
                        Text(div.label, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        MicroLabel("Department")
                        Text(
                            report.staffGroup.orEmpty().ifBlank { reportAreaScope.ifBlank { div.label } },
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        MicroLabel("Subject & Class")
                        val subjClass = listOfNotNull(
                            report.subject?.takeIf { it.isNotBlank() && !it.equals("none", ignoreCase = true) },
                            report.className?.takeIf { it.isNotBlank() && !it.equals("none", ignoreCase = true) }
                        ).joinToString(" · ").ifBlank { "—" }
                        Text(
                            subjClass,
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
                if (!report.className.isNullOrBlank() || !report.subject.isNullOrBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = listOfNotNull(report.className, report.subject).joinToString(" • "),
                        style = MaterialTheme.typography.bodySmall
                    )
                }

                if (report.isGroupReport && report.groupMembers.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    MicroLabel("Group Personnel (${report.groupMembers.size})")
                    Spacer(Modifier.height(4.dp))
                    report.groupMembers.forEach { gm ->
                        Text(
                            text = "• ${gm.staffName} (${gm.staffCode.ifBlank { "Staff" }}) — ${gm.className} • ${gm.subjectName}",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }

                Spacer(Modifier.height(10.dp))
                MicroLabel("Observed Exception")
                Spacer(Modifier.height(2.dp))
                Text(report.exceptionText.ifBlank { "-" }, style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(10.dp))
                MicroLabel("Operational / Student Effect")
                Spacer(Modifier.height(2.dp))
                Text(report.effectText.ifBlank { "-" }, style = MaterialTheme.typography.bodyMedium)

                if ((report.status == ReportResolutionStatus.ACTION_REQUIRED ||
                        report.status == ReportResolutionStatus.REJECTED) &&
                    !report.resolutionNotes.isNullOrBlank()
                ) {
                    Spacer(Modifier.height(10.dp))
                    MicroLabel("Action Required Note / Directives")
                    Spacer(Modifier.height(2.dp))
                    Text(
                        report.resolutionNotes,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (report.status == ReportResolutionStatus.REJECTED) ext.rose else ext.amber,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                Spacer(Modifier.height(10.dp))
                Text(
                    text = "Reported by ${report.reporterName.ifBlank { "Officer" }}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            // Evidence Viewer Trigger
            if (evidencePreviewItems.isNotEmpty() && report.evidenceType != "none") {
                OutlinedButton(
                    onClick = { showEvidenceViewer = true },
                    shape = CircleShape,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("view_report_evidence_button")
                ) {
                    Icon(Icons.Default.Attachment, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    val countSuffix = if (evidencePreviewItems.size > 1) " (${evidencePreviewItems.size})" else ""
                    Text(
                        "View ${report.evidenceType.replaceFirstChar { it.uppercase() }} Evidence$countSuffix",
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            // Action Controls
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(
                    onClick = { onEdit(report) },
                    shape = CircleShape,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("edit_report_button")
                ) {
                    Icon(Icons.Default.Edit, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("Edit")
                }

                if (userRole.isAdminOrAbove) {
                    Button(
                        onClick = { onToggleSeen(report) },
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (report.isSeen) ext.amber else ext.emerald,
                            contentColor = if (ext.isDark) Color(0xFF0A0C10) else Color.White
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("toggle_seen_button")
                    ) {
                        Icon(if (report.isSeen) Icons.Default.VisibilityOff else Icons.Default.Visibility, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text(if (report.isSeen) "Mark Unseen" else "Mark Seen", fontWeight = FontWeight.Bold)
                    }
                }
            }

            if (userRole.isAdminOrAbove) {
                HorizontalDivider(color = ext.glassRimEnd)
                MicroLabel("Directorate Decision & Evidence Verdict")

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            selectedStatus = ReportResolutionStatus.ACTION_REQUIRED
                        },
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (selectedStatus == ReportResolutionStatus.ACTION_REQUIRED) ext.amber else ext.amberContainer,
                            contentColor = if (selectedStatus == ReportResolutionStatus.ACTION_REQUIRED) Color.White else ext.amber
                        ),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Action Required", maxLines = 1, fontWeight = FontWeight.Bold)
                    }
                    Button(
                        onClick = {
                            selectedStatus = ReportResolutionStatus.RESOLVED
                            onUpdateResolution(report, ReportResolutionStatus.RESOLVED, "")
                        },
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (selectedStatus == ReportResolutionStatus.RESOLVED) ext.emerald else ext.emeraldContainer,
                            contentColor = if (selectedStatus == ReportResolutionStatus.RESOLVED) Color.White else ext.emerald
                        ),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Accept", maxLines = 1, fontWeight = FontWeight.Bold)
                    }
                }

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            selectedStatus = ReportResolutionStatus.RESOLVED
                            onUpdateResolution(report, ReportResolutionStatus.RESOLVED, "Evidence passed review.")
                        },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Evidence PASS", maxLines = 1, fontWeight = FontWeight.Bold)
                    }
                    OutlinedButton(
                        onClick = {
                            selectedStatus = ReportResolutionStatus.ACTION_REQUIRED
                            if (resolutionNotes.isBlank()) {
                                resolutionNotes = "Attached evidence flagged for review — please re-upload clear evidence."
                            }
                        },
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = ext.rose),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Evidence FLAG", maxLines = 1, fontWeight = FontWeight.Bold)
                    }
                }

                OutlinedButton(
                    onClick = {
                        remapQuery = ""
                        showRemapDialog = true
                    },
                    shape = CircleShape,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.SwapHoriz, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("Remap Category (${div.label})")
                }

                // Action Required Note ONLY shows when Action Required or Rejected is marked
                val showActionNote = selectedStatus == ReportResolutionStatus.ACTION_REQUIRED ||
                    selectedStatus == ReportResolutionStatus.REJECTED
                if (showActionNote) {
                    OutlinedTextField(
                        value = resolutionNotes,
                        onValueChange = { resolutionNotes = it },
                        label = { Text("Action Required Note / Directives") },
                        placeholder = { Text("Explain what needs review or re-submission...") },
                        minLines = 2,
                        colors = glassFieldColors(),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                GlowingPrimaryButton(
                    onClick = {
                        onUpdateResolution(
                            report,
                            selectedStatus,
                            if (showActionNote) resolutionNotes else ""
                        )
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("save_resolution_button")
                ) {
                    Text("Save Audit Update", fontWeight = FontWeight.ExtraBold)
                }

                if (userRole.isSuperAdmin) {
                    OutlinedButton(
                        onClick = { showDeleteConfirm = true },
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = ext.rose),
                        shape = CircleShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("delete_report_button")
                    ) {
                        Icon(Icons.Default.Delete, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("Delete Exception Permanently")
                    }
                }
            }

            Spacer(Modifier.height(16.dp))
        }
    }

    if (showEvidenceViewer && evidencePreviewItems.isNotEmpty()) {
        val first = evidencePreviewItems.first()
        EvidenceViewerDialog(
            storedPath = first.storedPath,
            evidenceType = first.mediaType,
            evidenceName = first.title,
            inspectorName = first.inspectorName,
            items = evidencePreviewItems,
            initialIndex = 0,
            onResolveSignedUrl = onResolveSignedUrl,
            onVerdict = { _, verdict, note ->
                when (verdict) {
                    EvidenceVerdict.PASS -> {
                        selectedStatus = ReportResolutionStatus.RESOLVED
                        if (userRole.isAdminOrAbove) {
                            onUpdateResolution(report, ReportResolutionStatus.RESOLVED, resolutionNotes)
                        }
                    }
                    EvidenceVerdict.FLAG -> {
                        selectedStatus = ReportResolutionStatus.ACTION_REQUIRED
                        if (userRole.isAdminOrAbove) {
                            onUpdateResolution(report, ReportResolutionStatus.ACTION_REQUIRED, resolutionNotes)
                        }
                    }
                    EvidenceVerdict.NOTE -> {
                        if (!note.isNullOrBlank()) {
                            val updatedNotes = if (resolutionNotes.isBlank()) note else "$resolutionNotes\n$note"
                            resolutionNotes = updatedNotes
                            if (userRole.isAdminOrAbove) {
                                onUpdateResolution(report, selectedStatus, updatedNotes)
                            }
                        }
                    }
                }
            },
            onDismiss = { showEvidenceViewer = false }
        )
    }

    if (showRemapDialog) {
        AlertDialog(
            onDismissRequest = { showRemapDialog = false },
            containerColor = if (ext.isDark) Color(0xFF151923) else Color(0xFFF6F8FC),
            titleContentColor = MaterialTheme.colorScheme.onSurface,
            textContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            title = { Text("Remap Category (${div.label})") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = remapQuery,
                        onValueChange = { remapQuery = it },
                        label = { Text("Search categories (typo-tolerant)") },
                        singleLine = true,
                        colors = glassFieldColors(),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 280.dp)
                    ) {
                        items(filteredRemapChecks, key = { it.id + it.name }) { chk ->
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        showRemapDialog = false
                                        onRemapCheck(report, chk)
                                    }
                                    .padding(vertical = 10.dp, horizontal = 4.dp)
                            ) {
                                Text(
                                    text = chk.name,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = chk.category.ifBlank { div.label },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            HorizontalDivider(color = ext.glassRimEnd)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showRemapDialog = false }) { Text("Close") }
            }
        )
    }

    if (showDeleteConfirm) {
        val isAccepted = report.status.name.equals("ACCEPTED", ignoreCase = true) ||
            report.status == ReportResolutionStatus.RESOLVED
        var countdown by remember(report.id, showDeleteConfirm) {
            mutableStateOf(if (isAccepted) 60 else 0)
        }
        androidx.compose.runtime.LaunchedEffect(countdown) {
            if (countdown > 0) {
                kotlinx.coroutines.delay(1000L)
                countdown -= 1
            }
        }
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            containerColor = if (ext.isDark) Color(0xFF151923) else Color(0xFFF6F8FC),
            titleContentColor = MaterialTheme.colorScheme.onSurface,
            textContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            title = { Text(if (isAccepted) "Delete Accepted Exception?" else "Delete Compliance Exception?") },
            text = {
                Text(
                    if (countdown > 0)
                        "This record is marked as Accepted. Wait ${countdown}s before deleting ${report.reportNumber} permanently."
                    else
                        "This action permanently removes ${report.reportNumber} from the cloud archive."
                )
            },
            confirmButton = {
                Button(
                    enabled = countdown <= 0,
                    onClick = {
                        showDeleteConfirm = false
                        onDelete(report)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = ext.rose)
                ) {
                    Text(if (countdown > 0) "Delete (${countdown}s)" else "Delete")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) { Text("Cancel") }
            }
        )
    }
}
