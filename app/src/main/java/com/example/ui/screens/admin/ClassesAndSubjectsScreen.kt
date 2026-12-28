package com.example.ui.screens.admin

import android.os.Build
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.MeetingRoom
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import com.example.data.local.ComplianceTaxonomy
import com.example.data.model.Classroom
import com.example.data.model.SubjectItem
import com.example.ui.components.AtmosphericGlassBackground
import com.example.ui.components.EmptyStatePanel
import com.example.ui.components.GlassCard
import com.example.ui.components.GlowingPrimaryButton
import com.example.ui.components.MicroLabel
import com.example.ui.components.MonoCodeText
import com.example.ui.components.SearchInputBar
import com.example.ui.components.SubScreenTopRow
import com.example.ui.components.glassFieldColors
import com.example.ui.theme.ComplianceTheme
import com.example.ui.theme.LocalCompliancePalette
import java.util.UUID

private val ClassSectionOptions = listOf(
    "Nursery & KG",
    "Junior Primary",
    "Senior Primary",
    "Junior Secondary",
    "Senior Secondary"
)

private val SubjectDepartmentOptions = listOf(
    "Languages",
    "Life Sciences",
    "Physical Sciences",
    "Social Sciences",
    "Academic"
)

@Composable
fun ClassesAndSubjectsScreen(
    classes: List<Classroom>,
    subjects: List<SubjectItem>,
    classesSyncedFromSupabase: Boolean,
    subjectsSyncedFromSupabase: Boolean,
    supabaseUrl: String,
    isLoading: Boolean,
    isRefreshing: Boolean,
    onRefreshFromSupabase: () -> Unit,
    onSaveClass: (Classroom, Boolean, () -> Unit) -> Unit,
    onSaveSubject: (SubjectItem, Boolean, () -> Unit) -> Unit,
    onBack: () -> Unit
) {
    BackHandler { onBack() }

    LaunchedEffect(Unit) {
        onRefreshFromSupabase()
    }

    val ext = ComplianceTheme.extended
    val p = LocalCompliancePalette.current

    var selectedTab by remember { mutableIntStateOf(0) } // 0 = Classes, 1 = Subjects
    var search by remember { mutableStateOf("") }
    var classTierFilter by remember { mutableStateOf("All Tiers") }
    var subjectDeptFilter by remember { mutableStateOf("All Departments") }

    var showClassDialog by remember { mutableStateOf(false) }
    var editingClass by remember { mutableStateOf<Classroom?>(null) }

    var showSubjectDialog by remember { mutableStateOf(false) }
    var editingSubject by remember { mutableStateOf<SubjectItem?>(null) }

    val filteredClasses = remember(classes, search, classTierFilter) {
        val q = search.trim().lowercase()
        classes.filter { cls ->
            val tierOk = classTierFilter == "All Tiers" || cls.section.equals(classTierFilter, ignoreCase = true)
            val qOk = q.isBlank() ||
                cls.name.lowercase().contains(q) ||
                cls.section.lowercase().contains(q) ||
                cls.id.lowercase().contains(q)
            tierOk && qOk
        }
    }

    val filteredSubjects = remember(subjects, search, subjectDeptFilter) {
        val q = search.trim().lowercase()
        subjects.filter { subj ->
            val deptOk = subjectDeptFilter == "All Departments" ||
                subj.department.equals(subjectDeptFilter, ignoreCase = true)
            val qOk = q.isBlank() ||
                subj.name.lowercase().contains(q) ||
                subj.department.lowercase().contains(q) ||
                subj.id.lowercase().contains(q)
            deptOk && qOk
        }
    }

    val hasModalOverlay = showClassDialog || showSubjectDialog
    val screenBlurRadius by animateDpAsState(
        targetValue = if (hasModalOverlay) 16.dp else 0.dp,
        animationSpec = tween(durationMillis = 220),
        label = "classes_subjects_modal_blur"
    )

    AtmosphericGlassBackground {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .then(if (screenBlurRadius > 0.dp) Modifier.blur(screenBlurRadius) else Modifier)
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            SubScreenTopRow(
                title = "Classes & Subjects",
                subtitle = "${classes.size} classes • ${subjects.size} subjects",
                onBack = onBack,
                trailing = {
                    Surface(
                        onClick = {
                            if (selectedTab == 0) {
                                editingClass = null
                                showClassDialog = true
                            } else {
                                editingSubject = null
                                showSubjectDialog = true
                            }
                        },
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("add_catalog_item_button")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                            Text(
                                text = if (selectedTab == 0) " Class" else " Subject",
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            )

            Column(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // Segmented Tabs: Classes vs Subjects
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(p.trackFill)
                        .border(1.dp, p.borderBottom, RoundedCornerShape(16.dp))
                        .padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    CatalogTabPill(
                        label = "Classes (${classes.size})",
                        icon = Icons.Default.MeetingRoom,
                        selected = selectedTab == 0,
                        onClick = { selectedTab = 0 },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("tab_classes")
                    )
                    CatalogTabPill(
                        label = "Subjects (${subjects.size})",
                        icon = Icons.AutoMirrored.Filled.MenuBook,
                        selected = selectedTab == 1,
                        onClick = { selectedTab = 1 },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("tab_subjects")
                    )
                }

                SearchInputBar(
                    value = search,
                    onValueChange = { search = it },
                    placeholder = if (selectedTab == 0) "Search class name or section..." else "Search subject or department..."
                )

                // Tier / Department Filter Pills
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (selectedTab == 0) {
                        ComplianceTaxonomy.academicClassTiers.forEach { tier ->
                            val selected = classTierFilter == tier
                            CatalogFilterChip(
                                label = tier,
                                selected = selected,
                                onClick = { classTierFilter = tier }
                            )
                        }
                    } else {
                        (ComplianceTaxonomy.academicDepartments + "Academic").distinct().forEach { dept ->
                            val selected = subjectDeptFilter == dept
                            CatalogFilterChip(
                                label = dept,
                                selected = selected,
                                onClick = { subjectDeptFilter = dept }
                            )
                        }
                    }
                }
            }

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 36.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (selectedTab == 0) {
                    if (filteredClasses.isEmpty()) {
                        item {
                            EmptyStatePanel(
                                title = "No Classes Found",
                                subtitle = "Tap + Class to add a class to public.classes in Supabase, or clear your search filter."
                            )
                        }
                    } else {
                        items(filteredClasses, key = { it.id.ifBlank { it.name } }) { cls ->
                            val isLocalFallback = cls.id.startsWith("cls-")
                            GlassCard(
                                onClick = {
                                    editingClass = cls
                                    showClassDialog = true
                                },
                                cornerRadius = 20.dp,
                                contentPadding = 14.dp,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("class_row_${cls.id}")
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Surface(
                                                shape = CircleShape,
                                                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                                            ) {
                                                Text(
                                                    text = cls.section.ifBlank { "General" },
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontWeight = FontWeight.Bold,
                                                    color = MaterialTheme.colorScheme.primary,
                                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                                )
                                            }
                                            if (isLocalFallback) {
                                                Surface(
                                                    shape = CircleShape,
                                                    color = ext.amber.copy(alpha = 0.14f)
                                                ) {
                                                    Text(
                                                        text = "Default",
                                                        style = MaterialTheme.typography.labelSmall,
                                                        fontWeight = FontWeight.Bold,
                                                        color = ext.amber,
                                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                                    )
                                                }
                                            }
                                        }
                                        Text(
                                            text = cls.name,
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        MonoCodeText("public.classes • id: ${cls.id.take(18)}")
                                    }
                                    IconButton(
                                        onClick = {
                                            editingClass = cls
                                            showClassDialog = true
                                        },
                                        modifier = Modifier
                                            .size(48.dp)
                                            .testTag("edit_class_${cls.id}")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Edit,
                                            contentDescription = "Edit ${cls.name}",
                                            tint = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                }
                            }
                        }
                    }
                } else {
                    if (filteredSubjects.isEmpty()) {
                        item {
                            EmptyStatePanel(
                                title = "No Subjects Found",
                                subtitle = "Tap + Subject to add a subject to public.subjects in Supabase, or clear your search filter."
                            )
                        }
                    } else {
                        items(filteredSubjects, key = { it.id.ifBlank { it.name } }) { subj ->
                            val isLocalFallback = subj.id.startsWith("sub-")
                            GlassCard(
                                onClick = {
                                    editingSubject = subj
                                    showSubjectDialog = true
                                },
                                cornerRadius = 20.dp,
                                contentPadding = 14.dp,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("subject_row_${subj.id}")
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Surface(
                                                shape = CircleShape,
                                                color = ext.indigo.copy(alpha = 0.14f)
                                            ) {
                                                Text(
                                                    text = subj.department.ifBlank { "Academic" },
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontWeight = FontWeight.Bold,
                                                    color = ext.indigo,
                                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                                )
                                            }
                                            if (isLocalFallback) {
                                                Surface(
                                                    shape = CircleShape,
                                                    color = ext.amber.copy(alpha = 0.14f)
                                                ) {
                                                    Text(
                                                        text = "Default",
                                                        style = MaterialTheme.typography.labelSmall,
                                                        fontWeight = FontWeight.Bold,
                                                        color = ext.amber,
                                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                                    )
                                                }
                                            }
                                        }
                                        Text(
                                            text = subj.name,
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        MonoCodeText("public.subjects • id: ${subj.id.take(18)}")
                                    }
                                    IconButton(
                                        onClick = {
                                            editingSubject = subj
                                            showSubjectDialog = true
                                        },
                                        modifier = Modifier
                                            .size(48.dp)
                                            .testTag("edit_subject_${subj.id}")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Edit,
                                            contentDescription = "Edit ${subj.name}",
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

    if (showClassDialog) {
        ClassAddEditModalDialog(
            editing = editingClass,
            isLoading = isLoading,
            onSave = { model, isNew ->
                onSaveClass(model, isNew) { showClassDialog = false }
            },
            onDismiss = { showClassDialog = false }
        )
    }

    if (showSubjectDialog) {
        SubjectAddEditModalDialog(
            editing = editingSubject,
            isLoading = isLoading,
            onSave = { model, isNew ->
                onSaveSubject(model, isNew) { showSubjectDialog = false }
            },
            onDismiss = { showSubjectDialog = false }
        )
    }
}

@Composable
private fun CatalogTabPill(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val p = LocalCompliancePalette.current
    Row(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) p.tangerine.copy(alpha = 0.20f) else Color.Transparent)
            .border(1.dp, if (selected) p.tangerine else Color.Transparent, RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (selected) p.tangerine else p.textSecondary,
            modifier = Modifier.size(16.dp)
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = label,
            color = if (selected) p.tangerine else p.textPrimary,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.ExtraBold else FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun CatalogFilterChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    val ext = ComplianceTheme.extended
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = if (selected) MaterialTheme.colorScheme.primary else ext.glassBottom,
        contentColor = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(1.dp, if (selected) MaterialTheme.colorScheme.primary else ext.glassRimEnd)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Bold,
            color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
        )
    }
}

@Composable
private fun ApplyCatalogModalWindowBlur(
    dimAmount: Float = 0.40f,
    blurRadiusPx: Int = 40
) {
    val view = LocalView.current
    LaunchedEffect(view) {
        val window = (view.parent as? DialogWindowProvider)?.window ?: return@LaunchedEffect
        window.setDimAmount(dimAmount)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            window.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
            window.attributes = window.attributes.apply {
                blurBehindRadius = blurRadiusPx
            }
        }
    }
}

@Composable
private fun ClassAddEditModalDialog(
    editing: Classroom?,
    isLoading: Boolean,
    onSave: (Classroom, Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    val p = LocalCompliancePalette.current
    val ext = ComplianceTheme.extended
    var name by remember(editing) { mutableStateOf(editing?.name.orEmpty()) }
    var section by remember(editing) {
        mutableStateOf(
            editing?.section?.takeIf { it.isNotBlank() } ?: "Junior Secondary"
        )
    }
    var showSectionMenu by remember { mutableStateOf(false) }

    val sectionOptions = remember(section) {
        (ClassSectionOptions + section).distinct()
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        ApplyCatalogModalWindowBlur(dimAmount = 0.40f, blurRadiusPx = 40)
        val modalShape = RoundedCornerShape(26.dp)
        val modalGlassTop = if (p.isDark) Color(0xFF151A25).copy(alpha = 0.90f) else Color.White.copy(alpha = 0.94f)
        val modalGlassBottom = if (p.isDark) Color(0xFF0E121A).copy(alpha = 0.93f) else Color(0xFFF2F6FC).copy(alpha = 0.92f)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.40f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss
                )
                .padding(horizontal = 20.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 520.dp)
                    .shadow(24.dp, modalShape, ambientColor = p.shadow, spotColor = p.shadow)
                    .clip(modalShape)
                    .background(Brush.verticalGradient(listOf(modalGlassTop, modalGlassBottom)), modalShape)
                    .border(1.dp, Brush.verticalGradient(listOf(p.borderTop, p.borderBottom)), modalShape)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {}
                    )
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        MicroLabel("SUPABASE • public.classes")
                        Text(
                            text = if (editing == null) "Add Class" else "Edit Class",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.ExtraBold,
                            color = p.textPrimary
                        )
                    }
                    IconButton(onClick = onDismiss, modifier = Modifier.size(48.dp)) {
                        Icon(Icons.Default.Close, contentDescription = "Close", tint = p.textPrimary)
                    }
                }

                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Class Name (e.g. Basic 3 Gold, JSS 1 Silver)") },
                    singleLine = true,
                    colors = glassFieldColors(),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("class_name_input")
                )

                Box(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .minimumInteractiveComponentSize()
                            .clip(RoundedCornerShape(14.dp))
                            .background(ext.glassBottom)
                            .border(1.dp, ext.glassRimEnd, RoundedCornerShape(14.dp))
                            .clickable { showSectionMenu = true }
                            .padding(horizontal = 14.dp, vertical = 12.dp)
                            .testTag("class_section_dropdown"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column {
                            Text(
                                text = "SCHOOL SECTION / TIER",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = section,
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        Icon(
                            imageVector = Icons.Default.KeyboardArrowDown,
                            contentDescription = "Select school section",
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }

                    DropdownMenu(
                        expanded = showSectionMenu,
                        onDismissRequest = { showSectionMenu = false }
                    ) {
                        sectionOptions.forEach { opt ->
                            DropdownMenuItem(
                                text = {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(opt, modifier = Modifier.weight(1f))
                                        if (opt == section) {
                                            Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                                        }
                                    }
                                },
                                onClick = {
                                    section = opt
                                    showSectionMenu = false
                                }
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(
                        onClick = onDismiss,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(50.dp)
                    ) {
                        Text("Cancel")
                    }
                    GlowingPrimaryButton(
                        onClick = {
                            val isNew = editing == null
                            val model = Classroom(
                                id = editing?.id ?: UUID.randomUUID().toString(),
                                name = name.trim(),
                                section = section.trim()
                            )
                            onSave(model, isNew)
                        },
                        enabled = name.isNotBlank() && !isLoading,
                        modifier = Modifier
                            .weight(1.3f)
                            .testTag("save_class_button")
                    ) {
                        if (isLoading) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = Color.White)
                        } else {
                            Text(if (editing == null) "Save Class" else "Update Class", fontWeight = FontWeight.ExtraBold)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SubjectAddEditModalDialog(
    editing: SubjectItem?,
    isLoading: Boolean,
    onSave: (SubjectItem, Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    val p = LocalCompliancePalette.current
    val ext = ComplianceTheme.extended
    var name by remember(editing) { mutableStateOf(editing?.name.orEmpty()) }
    var department by remember(editing) {
        mutableStateOf(
            editing?.department?.takeIf { it.isNotBlank() } ?: "Languages"
        )
    }
    var showDeptMenu by remember { mutableStateOf(false) }

    val deptOptions = remember(department) {
        (SubjectDepartmentOptions + department).distinct()
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        ApplyCatalogModalWindowBlur(dimAmount = 0.40f, blurRadiusPx = 40)
        val modalShape = RoundedCornerShape(26.dp)
        val modalGlassTop = if (p.isDark) Color(0xFF151A25).copy(alpha = 0.90f) else Color.White.copy(alpha = 0.94f)
        val modalGlassBottom = if (p.isDark) Color(0xFF0E121A).copy(alpha = 0.93f) else Color(0xFFF2F6FC).copy(alpha = 0.92f)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.40f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss
                )
                .padding(horizontal = 20.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 520.dp)
                    .shadow(24.dp, modalShape, ambientColor = p.shadow, spotColor = p.shadow)
                    .clip(modalShape)
                    .background(Brush.verticalGradient(listOf(modalGlassTop, modalGlassBottom)), modalShape)
                    .border(1.dp, Brush.verticalGradient(listOf(p.borderTop, p.borderBottom)), modalShape)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {}
                    )
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        MicroLabel("SUPABASE • public.subjects")
                        Text(
                            text = if (editing == null) "Add Subject" else "Edit Subject",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.ExtraBold,
                            color = p.textPrimary
                        )
                    }
                    IconButton(onClick = onDismiss, modifier = Modifier.size(48.dp)) {
                        Icon(Icons.Default.Close, contentDescription = "Close", tint = p.textPrimary)
                    }
                }

                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Subject Name (e.g. Mathematics, Biology)") },
                    singleLine = true,
                    colors = glassFieldColors(),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("subject_name_input")
                )

                Box(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .minimumInteractiveComponentSize()
                            .clip(RoundedCornerShape(14.dp))
                            .background(ext.glassBottom)
                            .border(1.dp, ext.glassRimEnd, RoundedCornerShape(14.dp))
                            .clickable { showDeptMenu = true }
                            .padding(horizontal = 14.dp, vertical = 12.dp)
                            .testTag("subject_department_dropdown"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column {
                            Text(
                                text = "DEPARTMENT",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = department,
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        Icon(
                            imageVector = Icons.Default.KeyboardArrowDown,
                            contentDescription = "Select department",
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }

                    DropdownMenu(
                        expanded = showDeptMenu,
                        onDismissRequest = { showDeptMenu = false }
                    ) {
                        deptOptions.forEach { opt ->
                            DropdownMenuItem(
                                text = {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(opt, modifier = Modifier.weight(1f))
                                        if (opt == department) {
                                            Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                                        }
                                    }
                                },
                                onClick = {
                                    department = opt
                                    showDeptMenu = false
                                }
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(
                        onClick = onDismiss,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(50.dp)
                    ) {
                        Text("Cancel")
                    }
                    GlowingPrimaryButton(
                        onClick = {
                            val isNew = editing == null
                            val model = SubjectItem(
                                id = editing?.id ?: UUID.randomUUID().toString(),
                                name = name.trim(),
                                department = department.trim()
                            )
                            onSave(model, isNew)
                        },
                        enabled = name.isNotBlank() && !isLoading,
                        modifier = Modifier
                            .weight(1.3f)
                            .testTag("save_subject_button")
                    ) {
                        if (isLoading) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = Color.White)
                        } else {
                            Text(if (editing == null) "Save Subject" else "Update Subject", fontWeight = FontWeight.ExtraBold)
                        }
                    }
                }
            }
        }
    }
}
