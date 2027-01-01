package com.example.ui.screens.reports

import android.app.DatePickerDialog
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.FilterList
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.model.ComplianceReport
import com.example.data.model.ReportResolutionStatus
import com.example.data.model.ReportScope
import com.example.data.model.StaffMember
import com.example.domain.ReportClassifier
import com.example.ui.components.LivingAtmosphericBackground
import com.example.ui.components.SeverityBadge
import com.example.ui.components.StatusGlassChip
import com.example.ui.components.complianceGlassCard
import com.example.ui.screens.dashboard.RecentReportCard
import com.example.ui.theme.LocalCompliancePalette
import java.util.Calendar
import java.util.Locale

@Composable
fun ReportsScreen(
    reports: List<ComplianceReport>,
    staffList: List<StaffMember>,
    selectedTerm: String,
    initialScope: ReportScope = ReportScope.ALL,
    onSelectTerm: (String) -> Unit,
    onExportPdf: (ReportScope, String) -> Unit,
    onExportDocx: ((ReportScope, String) -> Unit)? = null,
    onSelectReport: (ComplianceReport) -> Unit
) {
    val context = LocalContext.current
    val p = LocalCompliancePalette.current

    var selectedDivision by remember(initialScope) {
        mutableStateOf(
            when (initialScope) {
                ReportScope.ALL -> "ALL"
                ReportScope.ACADEMIC,
                ReportScope.NURSERY,
                ReportScope.JUNIOR_PRIMARY,
                ReportScope.SENIOR_PRIMARY,
                ReportScope.JUNIOR_SECONDARY,
                ReportScope.SENIOR_SECONDARY,
                ReportScope.MENTORSHIP -> "Academic"
                ReportScope.MAINTENANCE,
                ReportScope.SECURITY,
                ReportScope.TRANSPORT,
                ReportScope.MINDERS,
                ReportScope.HOSTEL_KITCHEN -> "Operation"
                ReportScope.CDS -> "CDS"
                ReportScope.DISCIPLINE -> "Discipline"
            }
        )
    }
    var selectedSubDivision by remember(initialScope) {
        mutableStateOf(
            when (initialScope) {
                ReportScope.NURSERY -> "Nursery"
                ReportScope.JUNIOR_PRIMARY -> "Junior Primary"
                ReportScope.SENIOR_PRIMARY -> "Senior Primary"
                ReportScope.JUNIOR_SECONDARY -> "Junior Secondary"
                ReportScope.SENIOR_SECONDARY -> "Senior Secondary"
                else -> "ALL"
            }
        )
    }
    val effectiveScope = remember(selectedDivision, selectedSubDivision) {
        when (selectedDivision) {
            "Academic" -> when (selectedSubDivision) {
                "Nursery" -> ReportScope.NURSERY
                "Junior Primary" -> ReportScope.JUNIOR_PRIMARY
                "Senior Primary" -> ReportScope.SENIOR_PRIMARY
                "Junior Secondary" -> ReportScope.JUNIOR_SECONDARY
                "Senior Secondary" -> ReportScope.SENIOR_SECONDARY
                else -> ReportScope.ACADEMIC
            }
            "Operation" -> ReportScope.MAINTENANCE
            "CDS" -> ReportScope.CDS
            "Discipline" -> ReportScope.DISCIPLINE
            else -> ReportScope.ALL
        }
    }

    var viewMode by remember { mutableIntStateOf(0) } // 0 = By Exception (default recent exceptions), 1 = By Staff
    var search by remember { mutableStateOf("") }
    var seenFilter by remember { mutableStateOf("ALL") }
    var fromDate by remember { mutableStateOf("") }
    var toDate by remember { mutableStateOf("") }
    var showDateRangeDialog by remember { mutableStateOf(false) }

    // Dynamic collapsible filter drawer state (Search + Term + Division + Sub-Division + Seen/Unseen)
    var filtersExpanded by remember { mutableStateOf(true) }
    var scrollDragDelta by remember { mutableFloatStateOf(0f) }

    val listState = rememberLazyListState()
    val staffMap = remember(staffList) { ReportClassifier.buildStaffLookup(staffList) }

    val filteredReports = remember(reports, selectedTerm, selectedDivision, selectedSubDivision, search, seenFilter, fromDate, toDate, staffMap) {
        val q = search.trim().lowercase()
        val fDate = fromDate.trim()
        val tDate = toDate.trim()
        ReportClassifier.filterReports(reports, term = selectedTerm, startDate = fDate, endDate = tDate)
            .filter { r ->
                val resolvedDiv = ReportClassifier.resolveDivision(r, ReportClassifier.findStaff(r, staffMap))
                when (selectedDivision) {
                    "Academic" -> {
                        if (resolvedDiv != com.example.data.model.ComplianceDivision.ACADEMIC) return@filter false
                        if (selectedSubDivision != "ALL") {
                            val sec = ReportClassifier.resolveAcademicSection(r, ReportClassifier.findStaff(r, staffMap))
                            if (!sec.equals(selectedSubDivision, ignoreCase = true)) return@filter false
                        }
                    }
                    "Operation" -> {
                        if (resolvedDiv != com.example.data.model.ComplianceDivision.OPERATIONS) return@filter false
                    }
                    "CDS" -> {
                        if (resolvedDiv != com.example.data.model.ComplianceDivision.CDS) return@filter false
                    }
                    "Discipline" -> {
                        if (resolvedDiv != com.example.data.model.ComplianceDivision.DISCIPLINE) return@filter false
                    }
                }
                if (seenFilter == "SEEN" && !r.isSeen) return@filter false
                if (seenFilter == "UNSEEN" && r.isSeen) return@filter false
                if (seenFilter == "ACTION_REQUIRED" && r.status != ReportResolutionStatus.ACTION_REQUIRED && !r.status.name.contains("REJECT", ignoreCase = true)) return@filter false
                if (q.isNotBlank()) {
                    val hay = "${r.staffName.orEmpty()} ${r.staffCode.orEmpty()} ${r.complianceCheck} ${r.exceptionText} ${r.className.orEmpty()} ${r.reporterName}".lowercase()
                    if (!hay.contains(q)) return@filter false
                }
                true
            }
    }

    val staffAggregates = remember(filteredReports, staffList) {
        ReportClassifier.calculateStaffAggregates(filteredReports, staffList)
    }

    val hasDateRange = fromDate.isNotBlank() || toDate.isNotBlank()
    val activeFilterCount = remember(search, selectedDivision, selectedSubDivision, seenFilter, fromDate, toDate) {
        var count = 0
        if (search.isNotBlank()) count++
        if (selectedDivision != "ALL") count++
        if (selectedDivision == "Academic" && selectedSubDivision != "ALL") count++
        if (seenFilter != "ALL") count++
        if (fromDate.isNotBlank() || toDate.isNotBlank()) count++
        count
    }

    // Dynamic NestedScrollConnection: swipe up/scroll down collapses filters, swipe down/scroll up reveals them
    val dynamicFilterScrollConnection = remember {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source != NestedScrollSource.UserInput) return Offset.Zero
                val dy = available.y
                if (dy < 0f) {
                    scrollDragDelta = if (scrollDragDelta < 0f) scrollDragDelta + dy else dy
                    if (scrollDragDelta < -32f && filtersExpanded) {
                        filtersExpanded = false
                        scrollDragDelta = 0f
                    }
                } else if (dy > 0f) {
                    scrollDragDelta = if (scrollDragDelta > 0f) scrollDragDelta + dy else dy
                    if (scrollDragDelta > 42f && !filtersExpanded) {
                        filtersExpanded = true
                        scrollDragDelta = 0f
                    }
                }
                return Offset.Zero
            }
        }
    }

    fun openSystemDatePicker(initialIso: String, onPicked: (String) -> Unit) {
        val cal = Calendar.getInstance()
        val parts = initialIso.split("-")
        if (parts.size == 3) {
            parts[0].toIntOrNull()?.let { cal.set(Calendar.YEAR, it) }
            parts[1].toIntOrNull()?.let { cal.set(Calendar.MONTH, (it - 1).coerceIn(0, 11)) }
            parts[2].toIntOrNull()?.let { cal.set(Calendar.DAY_OF_MONTH, it.coerceIn(1, 31)) }
        }
        DatePickerDialog(
            context,
            { _, year, month, day ->
                onPicked(String.format(Locale.US, "%04d-%02d-%02d", year, month + 1, day))
            },
            cal.get(Calendar.YEAR),
            cal.get(Calendar.MONTH),
            cal.get(Calendar.DAY_OF_MONTH)
        ).show()
    }

    LivingAtmosphericBackground {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .nestedScroll(dynamicFilterScrollConnection)
        ) {
            // 1. Always-Visible Compact Top Header + Mode Switch
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(top = 12.dp, bottom = 6.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "INSTITUTIONAL ARCHIVE",
                            color = p.textSecondary,
                            fontSize = 10.sp,
                            letterSpacing = 1.2.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Compliance Reports",
                            color = p.textPrimary,
                            fontSize = 22.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (onExportDocx != null) {
                            Row(
                                modifier = Modifier
                                    .height(42.dp)
                                    .clip(CircleShape)
                                    .background(p.trackFill)
                                    .border(1.dp, p.borderTop, CircleShape)
                                    .clickable { onExportDocx(effectiveScope, selectedTerm) }
                                    .padding(horizontal = 13.dp)
                                    .testTag("export_reports_docx_button"),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Description,
                                    contentDescription = null,
                                    tint = p.tangerine,
                                    modifier = Modifier.size(15.dp)
                                )
                                Text(
                                    text = "DOCX",
                                    color = p.textPrimary,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }

                        Row(
                            modifier = Modifier
                                .height(42.dp)
                                .shadow(12.dp, CircleShape, spotColor = p.tangerine.copy(alpha = 0.42f))
                                .clip(CircleShape)
                                .background(Brush.horizontalGradient(listOf(p.tangerine, p.tangerineEnd)))
                                .border(1.dp, Color.White.copy(alpha = 0.28f), CircleShape)
                                .clickable { onExportPdf(effectiveScope, selectedTerm) }
                                .padding(horizontal = 15.dp)
                                .testTag("export_reports_pdf_button"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.PictureAsPdf,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = "PDF",
                                color = Color.White,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }

                // Segmented Mode Switch (By Exception / By Staff)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .complianceGlassCard(50.dp)
                        .padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    ReportsModeSegment(
                        label = "By Exception (${filteredReports.size})",
                        selected = viewMode == 0,
                        onClick = { viewMode = 0 },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("reports_mode_exception")
                    )
                    ReportsModeSegment(
                        label = "By Staff (${staffAggregates.size})",
                        selected = viewMode == 1,
                        onClick = { viewMode = 1 },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("reports_mode_staff")
                    )
                }
            }

            // 2. Dynamic Swipe-Up Collapsible Filter Drawer (Terms, Search, Divisions, Seen/Unseen, Date)
            AnimatedVisibility(
                visible = filtersExpanded,
                enter = fadeIn() + expandVertically(animationSpec = spring(stiffness = Spring.StiffnessMediumLow)),
                exit = fadeOut() + shrinkVertically(animationSpec = spring(stiffness = Spring.StiffnessMediumLow))
            ) {
                var drawerDrag by remember { mutableFloatStateOf(0f) }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                        .complianceGlassCard(22.dp)
                        .pointerInput(Unit) {
                            detectVerticalDragGestures(
                                onDragEnd = { drawerDrag = 0f },
                                onDragCancel = { drawerDrag = 0f }
                            ) { _, dragAmount ->
                                drawerDrag += dragAmount
                                if (drawerDrag < -28f) {
                                    filtersExpanded = false
                                    drawerDrag = 0f
                                }
                            }
                        }
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    // Search + System Calendar Date Filter
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        ReportsGlassSearchBar(
                            value = search,
                            onValueChange = { search = it },
                            placeholder = "Search teacher, class, category...",
                            modifier = Modifier.weight(1f)
                        )
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(RoundedCornerShape(15.dp))
                                .background(
                                    if (hasDateRange) p.tangerine.copy(alpha = 0.20f)
                                    else p.trackFill
                                )
                                .border(
                                    width = 1.dp,
                                    color = if (hasDateRange) p.tangerine else p.borderBottom,
                                    shape = RoundedCornerShape(15.dp)
                                )
                                .clickable { showDateRangeDialog = true },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.CalendarMonth,
                                contentDescription = "Filter by date range",
                                tint = if (hasDateRange) p.tangerine else p.textPrimary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }

                    // Active Date Range Indicator
                    if (hasDateRange) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Range: ${fromDate.ifBlank { "Start" }} → ${toDate.ifBlank { "Today" }}",
                                color = p.tangerine,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "Clear",
                                color = p.textSecondary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.clickable { fromDate = ""; toDate = "" }
                            )
                        }
                    }

                    // 1. Term Selector (First, Second, Third Term ONLY — no All Terms)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf("First Term", "Second Term", "Third Term").forEach { term ->
                            GlassFilterChip(
                                label = term,
                                selected = selectedTerm == term,
                                onClick = { onSelectTerm(term) }
                            )
                        }
                    }

                    // 2. Division Selector (Database divisions: Academic, Operation, CDS, Discipline)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf(
                            "ALL" to "All Divisions",
                            "Academic" to "Academic",
                            "Operation" to "Operation",
                            "CDS" to "CDS",
                            "Discipline" to "Discipline"
                        ).forEach { (key, label) ->
                            GlassFilterChip(
                                label = label,
                                selected = selectedDivision == key,
                                activeColor = p.emerald,
                                onClick = {
                                    selectedDivision = key
                                    if (key != "Academic") selectedSubDivision = "ALL"
                                }
                            )
                        }
                    }

                    // 3. Sub-Division Selector (ONLY shown when Academic is selected!)
                    if (selectedDivision == "Academic") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            listOf(
                                "ALL" to "All Levels",
                                "Nursery" to "Nursery",
                                "Junior Primary" to "Junior Primary",
                                "Senior Primary" to "Senior Primary",
                                "Junior Secondary" to "Junior Secondary",
                                "Senior Secondary" to "Senior Secondary"
                            ).forEach { (key, label) ->
                                GlassFilterChip(
                                    label = label,
                                    selected = selectedSubDivision == key,
                                    activeColor = p.tangerine,
                                    onClick = { selectedSubDivision = key }
                                )
                            }
                        }
                    }

                    // 4. Seen / Not Seen + Swipe-Up Collapse Handle
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf("ALL" to "All", "UNSEEN" to "Unseen", "SEEN" to "Seen", "ACTION_REQUIRED" to "Action Required").forEach { (k, lbl) ->
                                GlassFilterChip(
                                    label = lbl,
                                    selected = seenFilter == k,
                                    onClick = { seenFilter = k }
                                )
                            }
                        }

                        Row(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(p.trackFill)
                                .clickable { filtersExpanded = false }
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ExpandLess,
                                contentDescription = "Collapse filters",
                                tint = p.textSecondary,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = "Hide",
                                color = p.textSecondary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }

            // 3. Compact Pull-Down / Tap Pill When Filters Are Swiped Up
            AnimatedVisibility(
                visible = !filtersExpanded,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically()
            ) {
                var handleDrag by remember { mutableFloatStateOf(0f) }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                        .complianceGlassCard(50.dp)
                        .pointerInput(Unit) {
                            detectVerticalDragGestures(
                                onDragEnd = { handleDrag = 0f },
                                onDragCancel = { handleDrag = 0f }
                            ) { _, dragAmount ->
                                handleDrag += dragAmount
                                if (handleDrag > 20f) {
                                    filtersExpanded = true
                                    handleDrag = 0f
                                }
                            }
                        }
                        .clickable { filtersExpanded = true }
                        .padding(horizontal = 14.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.FilterList,
                            contentDescription = null,
                            tint = p.tangerine,
                            modifier = Modifier.size(16.dp)
                        )
                        val summaryText = buildString {
                            append(selectedTerm)
                            append(" • ")
                            append(if (selectedDivision == "ALL") "All Divisions" else selectedDivision)
                            if (selectedDivision == "Academic" && selectedSubDivision != "ALL") append(" • $selectedSubDivision")
                            if (seenFilter != "ALL") append(" • ${seenFilter.lowercase().replaceFirstChar { it.uppercase() }}")
                            if (hasDateRange) append(" • ${fromDate.ifBlank { "..." }}–${toDate.ifBlank { "..." }}")
                        }
                        Text(
                            text = summaryText,
                            color = p.textPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (activeFilterCount > 0) {
                            Box(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(p.tangerine.copy(alpha = 0.2f))
                                    .padding(horizontal = 7.dp, vertical = 2.dp)
                            ) {
                                Text(
                                    text = "$activeFilterCount",
                                    color = p.tangerine,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    style = TextStyle(fontFeatureSettings = "tnum")
                                )
                            }
                        }
                        Icon(
                            imageVector = Icons.Rounded.ExpandMore,
                            contentDescription = "Expand filters",
                            tint = p.textSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            // 4. Maximum-Real-Estate Reports Feed (Exceptions or Staff)
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 112.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (viewMode == 0) {
                    if (filteredReports.isEmpty()) {
                        item {
                            ReportsEmptyGlassCard(
                                title = "No Matching Reports",
                                subtitle = "Try adjusting your scope, term, date, or search filter.",
                                showReset = activeFilterCount > 0,
                                onReset = {
                                    search = ""
                                    selectedDivision = "ALL"
                                    selectedSubDivision = "ALL"
                                    seenFilter = "ALL"
                                    fromDate = ""
                                    toDate = ""
                                }
                            )
                        }
                    } else {
                        items(filteredReports, key = { it.id }) { report ->
                            RecentReportCard(
                                report = report,
                                resolvedDivision = ReportClassifier.resolveDivision(report, staffMap[report.staffId?.lowercase()]),
                                onClick = { onSelectReport(report) }
                            )
                        }
                    }
                } else {
                    if (staffAggregates.isEmpty()) {
                        item {
                            ReportsEmptyGlassCard(
                                title = "No Staff Reported",
                                subtitle = "No staff exceptions recorded under the current filter.",
                                showReset = activeFilterCount > 0,
                                onReset = {
                                    search = ""
                                    selectedDivision = "ALL"
                                    selectedSubDivision = "ALL"
                                    seenFilter = "ALL"
                                    fromDate = ""
                                    toDate = ""
                                }
                            )
                        }
                    } else {
                        items(staffAggregates, key = { it.staffKey }) { item ->
                            val initials = remember(item.staffName) {
                                item.staffName
                                    .trim()
                                    .split(Regex("\\s+"))
                                    .filter { it.isNotBlank() }
                                    .take(2)
                                    .joinToString("") { it.first().uppercaseChar().toString() }
                                    .ifBlank { "S" }
                            }
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .complianceGlassCard(24.dp)
                                    .clickable { item.reports.firstOrNull()?.let(onSelectReport) }
                                    .padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(44.dp)
                                            .clip(CircleShape)
                                            .background(p.tangerine.copy(alpha = if (p.isDark) 0.20f else 0.14f))
                                            .border(1.dp, p.tangerine.copy(alpha = 0.45f), CircleShape),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = initials,
                                            color = p.tangerine,
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }

                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "${item.department.uppercase()}${if (item.staffCode.isNotBlank()) " • ${item.staffCode}" else ""}",
                                            color = p.textSecondary,
                                            fontSize = 10.sp,
                                            letterSpacing = 1.sp,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = item.staffName,
                                            color = p.textPrimary,
                                            fontSize = 16.sp,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    SeverityBadge(item.severity)
                                }

                                HorizontalDivider(thickness = 0.8.dp, color = p.borderBottom)

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    StatusGlassChip(p.tangerine, "${item.exceptionCount} Total")
                                    StatusGlassChip(p.emerald, "${item.seenCount} Seen")
                                    if (item.unseenCount > 0) {
                                        StatusGlassChip(p.rose, "${item.unseenCount} Unseen")
                                    }
                                }

                                item.reports.firstOrNull()?.let { latest ->
                                    Text(
                                        text = "Latest (${latest.incidentDate}): ${latest.complianceCheck}",
                                        color = p.tangerine,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showDateRangeDialog) {
        var draftFrom by remember(fromDate) { mutableStateOf(fromDate) }
        var draftTo by remember(toDate) { mutableStateOf(toDate) }
        AlertDialog(
            onDismissRequest = { showDateRangeDialog = false },
            containerColor = if (p.isDark) Color(0xFF151923) else Color(0xFFF6F8FC),
            titleContentColor = p.textPrimary,
            textContentColor = p.textSecondary,
            title = {
                Text("Select Date Range", fontWeight = FontWeight.Bold)
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        text = "Filter compliance reports between two dates.",
                        fontSize = 13.sp,
                        color = p.textSecondary
                    )
                    OutlinedButton(
                        onClick = { openSystemDatePicker(draftFrom) { draftFrom = it } },
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Rounded.CalendarMonth, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = if (draftFrom.isBlank()) "From Date: Select..." else "From: $draftFrom",
                            color = p.textPrimary,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    OutlinedButton(
                        onClick = { openSystemDatePicker(draftTo.ifBlank { draftFrom }) { draftTo = it } },
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Rounded.CalendarMonth, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = if (draftTo.isBlank()) "To Date: Select..." else "To: $draftTo",
                            color = p.textPrimary,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(containerColor = p.tangerine, contentColor = Color.White),
                    shape = RoundedCornerShape(12.dp),
                    onClick = {
                        fromDate = draftFrom
                        toDate = draftTo
                        showDateRangeDialog = false
                    }
                ) {
                    Text("Apply Range", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                Row {
                    if (draftFrom.isNotBlank() || draftTo.isNotBlank() || hasDateRange) {
                        TextButton(onClick = {
                            fromDate = ""
                            toDate = ""
                            showDateRangeDialog = false
                        }) {
                            Text("Clear", color = p.rose)
                        }
                    }
                    TextButton(onClick = { showDateRangeDialog = false }) {
                        Text("Cancel", color = p.textSecondary)
                    }
                }
            }
        )
    }
}

@Composable
private fun ReportsModeSegment(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val p = LocalCompliancePalette.current
    Box(
        modifier = modifier
            .clip(CircleShape)
            .then(
                if (selected) Modifier.background(Brush.horizontalGradient(listOf(p.tangerine, p.tangerineEnd)))
                else Modifier.background(Color.Transparent)
            )
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp, horizontal = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            color = if (selected) Color.White else p.textPrimary,
            style = TextStyle(fontFeatureSettings = "tnum"),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun GlassFilterChip(
    label: String,
    selected: Boolean,
    activeColor: Color = LocalCompliancePalette.current.tangerine,
    onClick: () -> Unit
) {
    val p = LocalCompliancePalette.current
    Box(
        modifier = Modifier
            .clip(CircleShape)
            .then(
                if (selected) {
                    Modifier
                        .background(activeColor)
                        .border(1.dp, Color.White.copy(alpha = 0.28f), CircleShape)
                } else {
                    Modifier
                        .background(p.trackFill)
                        .border(1.dp, p.borderBottom, CircleShape)
                }
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 13.dp, vertical = 7.dp)
    ) {
        Text(
            text = label,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (selected) Color.White else p.textPrimary,
            maxLines = 1
        )
    }
}

@Composable
private fun ReportsGlassSearchBar(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier
) {
    val p = LocalCompliancePalette.current
    Row(
        modifier = modifier
            .height(44.dp)
            .clip(RoundedCornerShape(15.dp))
            .background(p.trackFill)
            .border(1.dp, p.borderBottom, RoundedCornerShape(15.dp))
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(
            imageVector = Icons.Rounded.Search,
            contentDescription = null,
            tint = p.textSecondary,
            modifier = Modifier.size(17.dp)
        )
        Box(
            modifier = Modifier.weight(1f),
            contentAlignment = Alignment.CenterStart
        ) {
            if (value.isEmpty()) {
                Text(
                    text = placeholder,
                    color = p.textSecondary,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                textStyle = TextStyle(
                    color = p.textPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium
                ),
                cursorBrush = SolidColor(p.tangerine),
                modifier = Modifier.fillMaxWidth()
            )
        }
        if (value.isNotEmpty()) {
            Icon(
                imageVector = Icons.Rounded.Close,
                contentDescription = "Clear search",
                tint = p.textSecondary,
                modifier = Modifier
                    .size(17.dp)
                    .clickable { onValueChange("") }
            )
        }
    }
}

@Composable
private fun ReportsEmptyGlassCard(
    title: String,
    subtitle: String,
    showReset: Boolean,
    onReset: () -> Unit
) {
    val p = LocalCompliancePalette.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 12.dp)
            .complianceGlassCard(26.dp)
            .padding(28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(
            modifier = Modifier
                .size(56.dp)
                .clip(CircleShape)
                .background(p.trackFill)
                .border(1.dp, p.borderTop, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.Description,
                contentDescription = null,
                tint = p.tangerine,
                modifier = Modifier.size(26.dp)
            )
        }
        Text(title, color = p.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        Text(subtitle, color = p.textSecondary, fontSize = 13.sp, textAlign = TextAlign.Center)
        if (showReset) {
            TextButton(onClick = onReset) {
                Text("Reset Filters", color = p.tangerine, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}