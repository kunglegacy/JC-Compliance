package com.example.ui.screens.dashboard

import android.content.res.Configuration
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.Gavel
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.HourglassTop
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.ReportProblem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.example.data.local.AcademicWeekEngine
import com.example.data.model.ComplianceDivision
import com.example.data.model.ComplianceNotification
import com.example.data.model.ComplianceReport
import com.example.data.model.ReportResolutionStatus
import com.example.data.model.StaffMember
import com.example.data.model.SystemSettings
import com.example.data.model.ThemePreference
import com.example.data.model.UserRole
import com.example.domain.ReportClassifier
import com.example.ui.components.AuditScoreHeroCard
import com.example.ui.components.CircularRingMetricTile
import com.example.ui.components.EmptyStatePanel
import com.example.ui.components.EvidenceThumbItem
import com.example.ui.components.GlassCard
import com.example.ui.components.GlassCircleButton
import com.example.ui.components.LivingAtmosphericBackground
import com.example.ui.components.MicroLabel
import com.example.ui.components.ResolutionBadge
import com.example.ui.components.SchoolCrestBadge
import com.example.ui.components.SeenBadge
import com.example.ui.components.SiteMapEvidenceCard
import com.example.ui.components.StatusGlassChip
import com.example.ui.components.complianceGlassCard
import com.example.ui.screens.reports.EvidencePreviewItem
import com.example.ui.screens.reports.EvidenceViewerDialog
import com.example.ui.theme.ComplianceTheme
import com.example.ui.theme.JCBestTheme
import com.example.ui.theme.LocalCompliancePalette

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OverviewScreen(
    displayName: String,
    reports: List<ComplianceReport>,
    staffList: List<StaffMember>,
    settings: SystemSettings,
    selectedTerm: String,
    isRefreshing: Boolean,
    onSelectTerm: (String) -> Unit,
    onRefresh: () -> Unit,
    onNewReport: () -> Unit,
    onSelectReport: (ComplianceReport) -> Unit,
    onNavigateToDivision: (ComplianceDivision) -> Unit,
    userRole: UserRole = UserRole.ADMIN,
    currentUserId: String = "",
    avatarUri: String = "",
    notifications: List<ComplianceNotification> = emptyList(),
    onMarkNotificationRead: (String) -> Unit = {},
    onMarkAllNotificationsRead: () -> Unit = {},
    onResolveSignedUrl: (suspend (String) -> Result<String>)? = null
) {
    val p = LocalCompliancePalette.current
    val ext = ComplianceTheme.extended
    val isAdmin = userRole.isAdminOrAbove
    val scopedReports = remember(reports, isAdmin, currentUserId) {
        if (isAdmin) reports
        else if (currentUserId.isNotBlank()) reports.filter { it.reportedBy.equals(currentUserId, ignoreCase = true) }
        else reports
    }
    val staffMap = remember(staffList) { ReportClassifier.buildStaffLookup(staffList) }
    val termReports = remember(scopedReports, selectedTerm) {
        ReportClassifier.filterReports(scopedReports, term = selectedTerm)
    }
    val weekStatus = remember(settings, selectedTerm) {
        AcademicWeekEngine.calculateAcademicWeek(settings, selectedTerm)
    }

    val totalExceptions = termReports.size
    val seenCount = remember(termReports) { termReports.count { it.isSeen } }
    val unseenCount = totalExceptions - seenCount
    val resolvedCases = remember(termReports) { termReports.count { it.status == ReportResolutionStatus.RESOLVED } }
    val activeCases = totalExceptions - resolvedCases
    val divisionCounts = remember(termReports, staffMap) {
        ComplianceDivision.entries.map { div ->
            div to termReports.count { r ->
                ReportClassifier.resolveDivision(r, ReportClassifier.findStaff(r, staffMap)) == div
            }
        }
    }

    val staffAffectedCount = remember(termReports, staffList) {
        ReportClassifier.calculateStaffAggregates(termReports, staffList).size
    }

    val reviewRatio = if (totalExceptions > 0) seenCount.toFloat() / totalExceptions.toFloat() else 0f
    val reviewPct = (reviewRatio * 100).toInt()
    val pendingRatio = if (totalExceptions > 0) unseenCount.toFloat() / totalExceptions.toFloat() else 0f
    val activeRatio = if (totalExceptions > 0) activeCases.toFloat() / totalExceptions.toFloat() else 0f
    val staffRatio = remember(staffList.size, staffAffectedCount) {
        if (staffList.isNotEmpty()) (staffAffectedCount.toFloat() / staffList.size.toFloat()).coerceIn(0f, 1f) else 0.25f
    }

    val unreadNotifCount = remember(notifications) { notifications.count { !it.isRead } }
    var showNotificationsSheet by remember { mutableStateOf(false) }

    val evidenceReports = remember(termReports) {
        termReports.filter { !it.evidenceUrl.isNullOrBlank() && it.evidenceType != "none" }.take(10)
    }
    val evidenceThumbs = remember(evidenceReports) {
        evidenceReports.map { report ->
            EvidenceThumbItem(
                id = report.id,
                title = report.evidenceName?.ifBlank { report.complianceCheck } ?: report.complianceCheck,
                mediaType = report.evidenceType,
                previewModel = null
            )
        }
    }
    val evidencePreviewItems = remember(evidenceReports) {
        evidenceReports.map { report ->
            EvidencePreviewItem(
                id = report.id,
                storedPath = report.evidenceUrl.orEmpty(),
                mediaType = report.evidenceType,
                title = report.evidenceName?.ifBlank { report.complianceCheck } ?: report.complianceCheck,
                inspectorName = report.reporterName.ifBlank { "Compliance Officer" }
            )
        }
    }

    var showEvidencePreviewer by remember { mutableStateOf(false) }
    var selectedEvidenceIndex by remember { mutableIntStateOf(0) }

    LivingAtmosphericBackground {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 112.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Compact greeting header row + Notifications Bell + Refresh + New Report
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (avatarUri.isNotBlank()) {
                        AsyncImage(
                            model = avatarUri,
                            contentDescription = "Profile Picture",
                            contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                            modifier = Modifier
                                .size(46.dp)
                                .clip(CircleShape)
                                .border(1.5.dp, p.tangerine.copy(alpha = 0.7f), CircleShape)
                        )
                    } else {
                        SchoolCrestBadge(size = 46.dp)
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Welcome back,",
                            style = MaterialTheme.typography.bodySmall,
                            color = p.textSecondary
                        )
                        Text(
                            text = displayName.ifBlank { "Officer" },
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.ExtraBold,
                            color = p.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box {
                            GlassCircleButton(
                                icon = Icons.Default.Notifications,
                                contentDescription = "Notifications",
                                onClick = { showNotificationsSheet = true },
                                tint = if (unreadNotifCount > 0) p.tangerine else p.textPrimary,
                                modifier = Modifier.testTag("overview_notifications_button")
                            )
                            if (unreadNotifCount > 0) {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .clip(CircleShape)
                                        .background(p.rose)
                                        .padding(horizontal = 5.dp, vertical = 1.dp)
                                ) {
                                    Text(
                                        text = if (unreadNotifCount > 9) "9+" else "$unreadNotifCount",
                                        color = Color.White,
                                        fontSize = 9.sp,
                                        fontWeight = FontWeight.ExtraBold
                                    )
                                }
                            }
                        }
                        GlassCircleButton(
                            icon = Icons.Default.Refresh,
                            contentDescription = "Refresh Data",
                            onClick = { if (!isRefreshing) onRefresh() },
                            modifier = Modifier.testTag("overview_refresh_button")
                        )
                        GlassCircleButton(
                            icon = Icons.Default.Add,
                            contentDescription = "New Exception Report",
                            onClick = onNewReport,
                            tint = p.tangerine,
                            modifier = Modifier.testTag("overview_new_report_fab")
                        )
                    }
                }
            }

            // Frosted Glass Audit Score Hero Card (Electric Tangerine -> Signal Emerald arc)
            item {
                val termLabel = "$selectedTerm • ${weekStatus.label}"
                AuditScoreHeroCard(
                    siteName = termLabel,
                    scorePercent = reviewPct,
                    passed = seenCount,
                    flagged = unseenCount,
                    eyebrow = if (isAdmin) "AUDIT COMPLIANCE SCORE" else "MY ACCOUNT EXCEPTION SCORE"
                )
            }

            // Term Switcher Pills (First, Second, Third Term only — no All Terms)
            item {
                val terms = listOf("First Term", "Second Term", "Third Term")
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    terms.forEach { term ->
                        val selected = selectedTerm == term
                        Surface(
                            onClick = { onSelectTerm(term) },
                            shape = CircleShape,
                            color = if (selected) p.tangerine else p.trackFill,
                            contentColor = if (selected) Color.White else p.textPrimary,
                            border = BorderStroke(
                                1.dp,
                                if (selected) p.tangerine else p.borderBottom
                            ),
                            modifier = Modifier.testTag("overview_term_${term.lowercase().replace(" ", "_")}")
                        ) {
                            Text(
                                text = term,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = if (selected) Color.White else p.textPrimary,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp)
                            )
                        }
                    }
                }
            }

            // Circular Glass Division Icon Pills Row
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    MicroLabel(if (isAdmin) "Divisional Quick Filter" else "My Exceptions by Division")
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        divisionCounts.forEach { (division, count) ->
                            DivisionCirclePill(
                                division = division,
                                count = count,
                                onClick = { onNavigateToDivision(division) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }

            // 2x2 Grid of Bento Circular-Ring Progress Metric Tiles
            item {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                        CircularRingMetricTile(
                            title = if (isAdmin) "Exceptions" else "My Exceptions",
                            value = "$totalExceptions",
                            subtitle = if (selectedTerm == "ALL") "All sessions" else selectedTerm,
                            progress = if (totalExceptions > 0) 0.85f else 0.12f,
                            icon = Icons.Default.ReportProblem,
                            ringColor = p.tangerine,
                            modifier = Modifier.weight(1f)
                        )
                        if (isAdmin) {
                            CircularRingMetricTile(
                                title = "Staff Reported",
                                value = "$staffAffectedCount",
                                subtitle = "Active roster scope",
                                progress = staffRatio,
                                icon = Icons.Default.Groups,
                                ringColor = ext.indigo,
                                modifier = Modifier.weight(1f)
                            )
                        } else {
                            CircularRingMetricTile(
                                title = "Open Cases",
                                value = "$activeCases",
                                subtitle = "Awaiting resolution",
                                progress = activeRatio,
                                icon = Icons.Default.Groups,
                                ringColor = ext.indigo,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                        CircularRingMetricTile(
                            title = "Reviewed",
                            value = "$seenCount",
                            subtitle = "$reviewPct% verified",
                            progress = reviewRatio,
                            icon = Icons.Default.CheckCircle,
                            ringColor = p.emerald,
                            modifier = Modifier.weight(1f)
                        )
                        CircularRingMetricTile(
                            title = "Pending",
                            value = "$unseenCount",
                            subtitle = "Awaiting sign-off",
                            progress = pendingRatio,
                            icon = Icons.Default.HourglassTop,
                            ringColor = p.rose,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }
    }

    if (showNotificationsSheet) {
        ModalBottomSheet(
            onDismissRequest = { showNotificationsSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = if (ext.isDark) Color(0xFF131720) else Color(0xFFF4F7FB),
            contentColor = MaterialTheme.colorScheme.onSurface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        MicroLabel("Directorate Feed")
                        Text(
                            text = "Notifications ($unreadNotifCount unread)",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.ExtraBold
                        )
                    }
                    if (unreadNotifCount > 0) {
                        TextButton(onClick = onMarkAllNotificationsRead) {
                            Icon(Icons.Default.DoneAll, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Mark all read", fontWeight = FontWeight.Bold)
                        }
                    }
                }

                if (notifications.isEmpty()) {
                    EmptyStatePanel(
                        icon = Icons.Default.Notifications,
                        title = "All Caught Up",
                        subtitle = "New submission alerts and review status updates appear here."
                    )
                    Spacer(Modifier.height(16.dp))
                } else {
                    LazyColumn(
                        modifier = Modifier.height(380.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        items(notifications, key = { it.id }) { notif ->
                            GlassCard(
                                modifier = Modifier.fillMaxWidth(),
                                cornerRadius = 18.dp,
                                contentPadding = 14.dp,
                                onClick = {
                                    if (!notif.isRead) onMarkNotificationRead(notif.id)
                                    notif.reportId?.let { rid ->
                                        reports.firstOrNull { it.id == rid }?.let { matched ->
                                            showNotificationsSheet = false
                                            onSelectReport(matched)
                                        }
                                    }
                                }
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = notif.title,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = if (notif.isRead) FontWeight.SemiBold else FontWeight.ExtraBold,
                                        color = if (notif.isRead) p.textPrimary else p.tangerine,
                                        modifier = Modifier.weight(1f)
                                    )
                                    if (!notif.isRead) {
                                        Box(
                                            modifier = Modifier
                                                .size(8.dp)
                                                .clip(CircleShape)
                                                .background(p.tangerine)
                                        )
                                    }
                                }
                                if (notif.message.isNotBlank()) {
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        text = notif.message,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = p.textSecondary
                                    )
                                }
                                if (notif.createdAt.isNotBlank()) {
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        text = notif.createdAt.take(16).replace('T', ' '),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = p.textSecondary.copy(alpha = 0.75f)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showEvidencePreviewer && onResolveSignedUrl != null && evidencePreviewItems.isNotEmpty()) {
        val currentPreview = evidencePreviewItems.getOrElse(selectedEvidenceIndex) { evidencePreviewItems.first() }
        EvidenceViewerDialog(
            storedPath = currentPreview.storedPath,
            evidenceType = currentPreview.mediaType,
            evidenceName = currentPreview.title,
            inspectorName = currentPreview.inspectorName,
            items = evidencePreviewItems,
            initialIndex = selectedEvidenceIndex,
            onResolveSignedUrl = onResolveSignedUrl,
            onVerdict = { item, _, _ ->
                evidenceReports.firstOrNull { it.id == item.id }?.let(onSelectReport)
                showEvidencePreviewer = false
            },
            onDismiss = { showEvidencePreviewer = false }
        )
    }
}

@Composable
private fun DivisionCirclePill(
    division: ComplianceDivision,
    count: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val p = LocalCompliancePalette.current
    val ext = ComplianceTheme.extended
    val (icon: ImageVector, tint: Color) = when (division) {
        ComplianceDivision.ACADEMIC -> Icons.Default.MenuBook to p.tangerine
        ComplianceDivision.OPERATIONS -> Icons.Default.Build to ext.amber
        ComplianceDivision.CDS -> Icons.Default.Computer to ext.indigo
        ComplianceDivision.DISCIPLINE -> Icons.Default.Gavel to p.rose
    }

    Column(
        modifier = modifier
            .complianceGlassCard(20.dp)
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp, horizontal = 6.dp)
            .testTag("overview_division_${division.key}"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(tint.copy(alpha = if (p.isDark) 0.22f else 0.14f))
                .border(1.dp, tint.copy(alpha = 0.45f), CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = division.label, tint = tint, modifier = Modifier.size(18.dp))
        }
        Text(
            text = division.label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            color = p.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = "$count",
            style = MaterialTheme.typography.titleSmall.merge(TextStyle(fontFeatureSettings = "tnum")),
            fontWeight = FontWeight.ExtraBold,
            color = tint
        )
    }
}

@Composable
fun RecentReportCard(
    report: ComplianceReport,
    resolvedDivision: ComplianceDivision,
    onClick: () -> Unit
) {
    val p = LocalCompliancePalette.current
    val hasMedia = !report.evidenceUrl.isNullOrBlank() && report.evidenceType != "none"

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .complianceGlassCard(22.dp)
            .clickable(onClick = onClick)
            .padding(16.dp)
            .testTag("report_card_${report.id}")
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            MicroLabel("${resolvedDivision.label} • ${report.incidentDate}")
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                SeenBadge(report.isSeen)
                ResolutionBadge(report.status)
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = (report.staffName ?: report.assignedLocation ?: report.division).ifBlank { "Exception Record" },
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = p.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = report.complianceCheck,
            style = MaterialTheme.typography.labelMedium,
            color = p.tangerine,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        if (report.exceptionText.isNotBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = report.exceptionText,
                style = MaterialTheme.typography.bodySmall,
                color = p.textSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = listOfNotNull(report.className, report.subject).joinToString(" • ").ifBlank { report.category },
                style = MaterialTheme.typography.labelSmall,
                color = p.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (hasMedia) {
                Spacer(Modifier.width(6.dp))
                StatusGlassChip(p.tangerine, report.evidenceType.uppercase())
            }
            Spacer(Modifier.width(8.dp))
            Text(
                text = "By ${report.reporterName.ifBlank { "Officer" }}",
                style = MaterialTheme.typography.labelSmall,
                color = p.textSecondary
            )
        }
    }
}

@Preview(name = "Overview Smoked Obsidian", uiMode = Configuration.UI_MODE_NIGHT_YES, showBackground = true)
@Composable
private fun PreviewOverviewDark() {
    JCBestTheme(themePreference = ThemePreference.DARK) {
        OverviewScreen(
            displayName = "A. Bello",
            reports = emptyList(),
            staffList = emptyList(),
            settings = SystemSettings(),
            selectedTerm = "First Term",
            isRefreshing = false,
            onSelectTerm = {},
            onRefresh = {},
            onNewReport = {},
            onSelectReport = {},
            onNavigateToDivision = {}
        )
    }
}

@Preview(name = "Overview Frosted Alabaster", uiMode = Configuration.UI_MODE_NIGHT_NO, showBackground = true)
@Composable
private fun PreviewOverviewLight() {
    JCBestTheme(themePreference = ThemePreference.LIGHT) {
        OverviewScreen(
            displayName = "C. Okafor",
            reports = emptyList(),
            staffList = emptyList(),
            settings = SystemSettings(),
            selectedTerm = "First Term",
            isRefreshing = false,
            onSelectTerm = {},
            onRefresh = {},
            onNewReport = {},
            onSelectReport = {},
            onNavigateToDivision = {}
        )
    }
}
