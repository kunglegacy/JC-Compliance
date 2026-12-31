package com.example.data.model

enum class ThemePreference(val key: String, val label: String) {
    LIGHT("light", "Light Mode"),
    DARK("dark", "Dark Mode"),
    SYSTEM("system", "System Default");

    companion object {
        fun fromKey(key: String?): ThemePreference =
            entries.firstOrNull { it.key.equals(key, ignoreCase = true) } ?: SYSTEM
    }
}

enum class AccentPalette(val key: String, val label: String) {
    SOLAR("solar", "Orange"),
    SAPPHIRE("sapphire", "Blue"),
    ROSE("rose", "Red"),
    AMETHYST("amethyst", "Purple"),
    TITANIUM("titanium", "Grey");

    companion object {
        fun fromKey(key: String?): AccentPalette =
            entries.firstOrNull { it.key.equals(key, ignoreCase = true) } ?: SOLAR
    }
}

enum class LockPolicy(val key: String, val title: String, val subtitle: String) {
    ALWAYS("always", "Always Lock", "Require auth on every access."),
    HOURS_24("24h", "24-Hour Lock", "Lock after 24h of inactivity."),
    NEVER("never", "Stay Unlocked", "No password required on return.");

    companion object {
        fun fromKey(key: String?): LockPolicy =
            entries.firstOrNull { it.key.equals(key, ignoreCase = true) } ?: HOURS_24
    }
}

enum class UserRole(val key: String, val label: String) {
    SUPER_ADMIN("super_admin", "Super Admin"),
    ADMIN("admin", "Administrator"),
    STANDARD("standard", "Reporting Officer");

    val isAdminOrAbove: Boolean
        get() = this == SUPER_ADMIN || this == ADMIN

    val isSuperAdmin: Boolean
        get() = this == SUPER_ADMIN

    companion object {
        fun fromKey(key: String?): UserRole = when (key?.lowercase()?.trim()) {
            "super_admin" -> SUPER_ADMIN
            "admin" -> ADMIN
            else -> STANDARD
        }
    }
}

data class UserSession(
    val userId: String,
    val email: String,
    val accessToken: String,
    val refreshToken: String,
    val displayName: String,
    val staffNumber: String = "",
    val role: UserRole = UserRole.STANDARD,
    val status: String = "active",
    val isVerified: Boolean = true,
    val isOwner: Boolean = false,
    val avatarUrl: String = ""
)

data class DirectorateUser(
    val userId: String,
    val email: String,
    val displayName: String,
    val staffNumber: String,
    val role: UserRole,
    val status: String,
    val isVerified: Boolean,
    val isOwner: Boolean,
    val isFounder: Boolean,
    val department: String = "Directorate Quality Assurance",
    val avatarUrl: String = "",
    val createdAt: String? = null
)

data class StaffMember(
    val id: String,
    val staffNumber: String,
    val staffCode: String,
    val name: String,
    val category: String, // "Academic" or "Non-Academic"
    val staffGroup: String,
    val role: String,
    val department: String,
    val assignedLocation: String,
    val allocationLevel: String? = null,
    val isActive: Boolean = true
)

data class Classroom(
    val id: String,
    val name: String,
    val section: String
)

data class SubjectItem(
    val id: String,
    val name: String,
    val department: String
)

data class AcademicDisciplineGroup(
    val id: String,
    val name: String,
    val description: String = "",
    val orderIndex: Int = 0
)

enum class ComplianceDivision(val key: String, val dbValue: String, val label: String) {
    ACADEMIC("academic", "Academic", "Academic"),
    OPERATIONS("operations", "Operation", "Operation"),
    CDS("cds", "CDS", "CDS"),
    DISCIPLINE("discipline", "Discipline", "Discipline");

    companion object {
        fun fromAny(raw: String?): ComplianceDivision? {
            val s = raw?.lowercase()?.trim().orEmpty()
            return when {
                s.contains("academ") || s.contains("aca") -> ACADEMIC
                s.contains("cds") -> CDS
                s.contains("disc") || s.contains("decorum") -> DISCIPLINE
                s.contains("oper") || s.contains("opr") || s.contains("maint") ||
                    s.contains("transp") || s.contains("minder") || s.contains("sec") ||
                    s.contains("hostel") || s.contains("kitchen") -> OPERATIONS
                else -> null
            }
        }
    }
}

data class ComplianceCheck(
    val id: String,
    val name: String,
    val category: String,
    val division: ComplianceDivision,
    val subSection: String = "",
    val defaultEffect: String = "",
    val severityWeight: Int = 2,
    val isCustom: Boolean = false
)

enum class ReportResolutionStatus(val key: String, val label: String) {
    OPEN("OPEN", "Open"),
    IN_REVIEW("IN_REVIEW", "In Review"),
    ACTION_REQUIRED("ACTION_REQUIRED", "Action Required"),
    ESCALATED("ESCALATED", "Escalated"),
    RESOLVED("RESOLVED", "Resolved"),
    REJECTED("REJECTED", "Rejected");

    companion object {
        fun fromKey(raw: String?): ReportResolutionStatus = when (raw?.uppercase()?.trim()) {
            "IN_REVIEW" -> IN_REVIEW
            "ACTION_REQUIRED" -> ACTION_REQUIRED
            "ESCALATED" -> ESCALATED
            "RESOLVED" -> RESOLVED
            "REJECTED", "DISMISSED" -> REJECTED
            else -> OPEN
        }
    }
}

enum class SeverityLevel(val label: String, val rank: Int) {
    NONE("No recorded exceptions", 0),
    LOW("Low", 1),
    MEDIUM("Medium", 2),
    HIGH("High", 3),
    CRITICAL("Critical", 4);

    companion object {
        fun fromCount(count: Int): SeverityLevel = when {
            count <= 0 -> NONE
            count == 1 -> LOW
            count == 2 -> MEDIUM
            count == 3 -> HIGH
            else -> CRITICAL
        }
    }
}

data class GroupReportMember(
    val staffId: String,
    val staffCode: String = "",
    val staffName: String,
    val staffGroup: String = "Academic",
    val role: String = "Subject Teacher",
    val classId: String? = null,
    val className: String = "None",
    val subjectId: String? = null,
    val subjectName: String = "General"
)

data class ComplianceReport(
    val id: String,
    val reportNumber: String,
    val reportedBy: String,
    val reporterName: String,
    val reporterRole: String,
    val incidentDate: String, // YYYY-MM-DD
    val weekNumber: Int,
    val term: String,
    val staffId: String? = null,
    val staffName: String? = null,
    val staffCode: String? = null,
    val staffCategory: String? = null,
    val staffGroup: String? = null,
    val role: String? = null,
    val department: String? = null,
    val assignedLocation: String? = null,
    val checkId: String? = null,
    val classId: String? = null,
    val className: String? = null,
    val subjectId: String? = null,
    val subject: String? = null,
    val isGroupReport: Boolean = false,
    val groupMembers: List<GroupReportMember> = emptyList(),
    val severity: String = "MEDIUM",
    val exceptionText: String,
    val effectText: String,
    val category: String,
    val division: String,
    val targetType: String,
    val complianceCheck: String,
    val evidenceUrl: String? = null,
    val evidenceType: String = "none",
    val evidenceName: String? = null,
    val evidenceUrls: List<String> = emptyList(),
    val evidenceTypes: List<String> = emptyList(),
    val status: ReportResolutionStatus = ReportResolutionStatus.OPEN,
    val isSeen: Boolean = false,
    val seenAt: String? = null,
    val seenBy: String? = null,
    val resolutionNotes: String? = null,
    val resolvedBy: String? = null,
    val resolvedAt: String? = null,
    val createdAt: String = ""
)

data class ComplianceNotification(
    val id: String,
    val userId: String? = null,
    val targetRole: String? = null,
    val reportId: String? = null,
    val type: String = "NEW_SUBMISSION",
    val title: String,
    val message: String,
    val isRead: Boolean = false,
    val createdAt: String = ""
)

data class OfflineDraft(
    val id: String,
    val title: String,
    val notes: String,
    val mediaPath: String? = null,
    val mediaType: String = "none", // image, video, audio, document, none
    val mediaName: String? = null,
    val incidentDate: String,
    val createdAtMillis: Long
)

data class SystemSettings(
    val academicSession: String = "2026/2027",
    val activeTerm: String = "First Term",
    val termStartDate: String = "2025-09-08",
    val manualWeekOverride: String = "none", // "none", "1".."12", "end_of_term"
    val schoolName: String = "JCBest Schools International",
    val webAppUrl: String = ""
)

data class AcademicWeekStatus(
    val weekNumber: Int,
    val isEndOfTerm: Boolean,
    val label: String,
    val isHistorical: Boolean
)

enum class ReportScope(val key: String, val label: String) {
    ALL("All", "All Divisions"),
    ACADEMIC("Academic", "All Academic"),
    JUNIOR_SECONDARY("Junior Secondary", "Junior Secondary"),
    SENIOR_SECONDARY("Senior Secondary", "Senior Secondary"),
    JUNIOR_PRIMARY("Junior Primary", "Junior Primary"),
    SENIOR_PRIMARY("Senior Primary", "Senior Primary"),
    NURSERY("Nursery", "Nursery"),
    MENTORSHIP("Mentorship", "Mentorship"),
    DISCIPLINE("Discipline", "Discipline"),
    MAINTENANCE("Maintenance", "Maintenance"),
    SECURITY("Security", "Security"),
    TRANSPORT("Transport", "Transport"),
    MINDERS("Minders", "Minders"),
    HOSTEL_KITCHEN("Hostel / Kitchen", "Hostel / Kitchen"),
    CDS("CDS", "CDS")
}

data class StaffAggregateMetric(
    val staffKey: String,
    val staffId: String?,
    val staffName: String,
    val staffCode: String,
    val department: String,
    val exceptionCount: Int,
    val seenCount: Int,
    val unseenCount: Int,
    val severity: SeverityLevel,
    val latestIncidentDate: String,
    val reports: List<ComplianceReport>
)

data class OfficerMetric(
    val officerKey: String,
    val officerName: String,
    val officerEmail: String,
    val totalReports: Int,
    val seenCount: Int,
    val unseenCount: Int,
    val rejectedCount: Int
)

enum class OfficerSortOption(val label: String) {
    HIGHEST_TOTAL("Highest Total Reports"),
    MOST_UNSEEN("Most Unseen"),
    MOST_REJECTED("Most Rejected")
}

data class BiometricStatus(
    val available: Boolean,
    val enrolled: Boolean,
    val status: String,
    val message: String
)

data class SupabaseConfig(
    val url: String,
    val anonKey: String,
    val webAppUrl: String = ""
) {
    val isConfigured: Boolean
        get() = isRealUrl(url) && isRealKey(anonKey)

    companion object {
        fun isRealUrl(candidate: String?): Boolean {
            val s = candidate?.trim().orEmpty()
            return s.isNotBlank() &&
                s.startsWith("http", ignoreCase = true) &&
                !s.contains("your-project-id", ignoreCase = true) &&
                !s.contains("placeholder", ignoreCase = true)
        }

        fun isRealKey(candidate: String?): Boolean {
            val s = candidate?.trim().orEmpty()
            return s.isNotBlank() &&
                !s.contains("your_key_here", ignoreCase = true) &&
                !s.contains("your-anon", ignoreCase = true) &&
                !s.contains("placeholder", ignoreCase = true)
        }
    }
}
