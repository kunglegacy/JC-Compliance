package com.example.data.local

import com.example.data.model.ComplianceDivision
import kotlin.math.min
import kotlin.random.Random

data class AutoFillResult(
    val exceptionText: String,
    val effectText: String
)

/**
 * Next-Generation Dynamic Natural Compliance Auto-Fill Engine (Android parity with Web & Appraisal).
 * - Teacher-centric ACA1–ACA30 observations (all Academic categories address teacher accountability)
 * - Accurate Minders operational modeling (school cleaners / sanitation & housekeeping support workers)
 * - Anti-repetition history per category so consecutive taps always yield fresh, natural wording
 * - Returns empty strings for manual/unlisted categories ("none-listed")
 */
object ComplianceAutoFillEngine {

    private val recentHistory = mutableMapOf<String, MutableList<Int>>()

    private fun pickFresh(historyKey: String, items: List<String>): String {
        if (items.isEmpty()) return ""
        if (items.size == 1) return items[0]
        val recent = recentHistory.getOrPut(historyKey) { mutableListOf() }
        val maxMem = min(items.size - 1, 3)
        val candidates = items.indices.filter { it !in recent }
        val pool = if (candidates.isNotEmpty()) candidates else items.indices.toList()
        val chosen = pool[Random.nextInt(pool.size)]
        recent.add(chosen)
        while (recent.size > maxMem) recent.removeAt(0)
        return items[chosen]
    }

    private fun clean(s: String): String = s.replace(Regex("\\s+"), " ").trim()

    private fun capFirst(s: String): String =
        if (s.isEmpty()) "" else s[0].uppercaseChar() + s.substring(1)

    private fun ensurePeriod(s: String): String {
        val t = clean(s)
        if (t.isEmpty()) return ""
        return if (t.last() in listOf('.', '!', '?')) t else "$t."
    }

    private fun buildLead(domain: String): String {
        val leads = when (domain) {
            "academic" -> listOf(
                "During routine academic compliance rounds,",
                "Upon spot classroom monitoring,",
                "During scheduled instructional inspection,",
                "While conducting quality assurance walkthroughs,",
                "During active period supervision,",
                ""
            )
            "minders" -> listOf(
                "During campus sanitation and housekeeping inspection,",
                "Upon routine cleanliness monitoring,",
                "During facility hygiene walkthroughs,",
                "While inspecting assigned cleaning zones,",
                "During morning sanitation checks,",
                ""
            )
            "transport" -> listOf(
                "During routine fleet readiness inspection,",
                "Upon pre-departure transport compliance check,",
                "During school bus monitoring rounds,",
                "While reviewing transport safety standards,",
                ""
            )
            "hostel" -> listOf(
                "During boarding house compliance inspection,",
                "Upon routine hostel and dining monitoring,",
                "During pastoral and boarding facility rounds,",
                "While checking hostel welfare standards,",
                ""
            )
            "security" -> listOf(
                "During campus security compliance checks,",
                "Upon unannounced guard post inspection,",
                "During routine access-control monitoring,",
                "While verifying campus security coverage,",
                ""
            )
            "cds" -> listOf(
                "During digital infrastructure compliance checks,",
                "Upon routine CDS systems audit,",
                "During technical operations inspection,",
                "While verifying campus ICT readiness,",
                ""
            )
            "discipline" -> listOf(
                "During student decorum monitoring,",
                "Upon routine campus discipline rounds,",
                "During active behavioural oversight,",
                "While observing student conduct on campus,",
                ""
            )
            else -> listOf(
                "During routine campus operational inspection,",
                "Upon physical facility walkthrough,",
                "During scheduled operational quality checks,",
                "While inspecting campus support services,",
                ""
            )
        }
        return pickFresh("lead:$domain", leads)
    }

    private val commonLeadWords = setOf(
        "The", "A", "An", "This", "These", "Multiple", "Several", "Students", "Staff",
        "Poor", "Weak", "Low", "High", "Delayed", "Excessive", "Physical", "Possession",
        "Damage", "Missing", "Faulty", "Damaged", "Broken", "Cracked", "Leaking",
        "Flickering", "Unkempt", "Litter", "Lax", "Interrupted", "Non-compliant",
        "Accumulation", "Incomplete", "Ineffective", "Corporal", "Workstation",
        "Classroom", "Biometric", "Result", "Outdated", "Routine", "Visitor",
        "Mechanical", "Minor", "Body", "Worn", "Untidy", "Security", "Hostel",
        "Driver", "Invigilator", "Air", "Water", "No", "Combined", "Violation",
        "Insufficient", "Neglected", "Sluggish", "Avoidable", "Suboptimal",
        "Unexplained", "Unrepaired", "Unresolved", "Unverified", "Unapproved",
        "Unacceptable", "Non-functional", "Pre-trip", "Exterior", "Interior",
        "Electrical", "Safety", "Emergency", "Essential", "Smart", "Boarding",
        "Slow", "Afternoon", "Disrupted", "Scattered", "General", "Uncollected",
        "Visible", "Persistent", "Chipped", "Deteriorated", "Walkway", "Overgrown",
        "Landscaping", "Active", "Although", "Noticeable", "Prompt", "Random",
        "Substandard", "Review", "Static", "Flexible", "Board", "Whiteboard",
        "Lesson", "Notebook", "Spot", "Syllabus", "Scheme-of-work", "Instructional",
        "Accelerated", "Learners", "Completed", "Behaviour", "Deliberate", "Confiscation",
        "Unauthorized", "Uncontrolled", "Prohibited", "Improper", "Late", "Truancy",
        "Breach", "An", "Inadequate", "Disruptive", "Assessment", "Quality", "Failure"
    )

    private fun compose(lead: String, body: String): String {
        val b = clean(body)
        if (b.isEmpty()) return ""
        if (lead.isEmpty()) return ensurePeriod(capFirst(b))
        val firstWord = b.split(Regex("\\s+")).firstOrNull().orEmpty()
        val preserveCase =
            Regex("^[A-Z0-9]{2,}").containsMatchIn(firstWord) ||
            Regex("^(Mr\\.?|Mrs\\.?|Ms\\.?|Dr\\.?|Miss|Basic|JSS|SSS|SS|KG|Nursery|Bus|CBT|CCTV|ICT|AC)", RegexOption.IGNORE_CASE).containsMatchIn(firstWord) ||
            (Regex("^[A-Z][a-z]+$").matches(firstWord) && firstWord !in commonLeadWords)
        val adjusted = if (preserveCase) b else b[0].lowercaseChar() + b.substring(1)
        return ensurePeriod("$lead $adjusted")
    }

    private fun resolvePair(key: String, domain: String, exs: List<String>, efs: List<String>): AutoFillResult {
        val ex = pickFresh("ex:$key", exs)
        val ef = pickFresh("ef:$key", efs)
        return AutoFillResult(
            exceptionText = compose(buildLead(domain), ex),
            effectText = ensurePeriod(capFirst(ef))
        )
    }

    fun generate(
        division: ComplianceDivision,
        targetType: String = "staff",
        checkId: String = "",
        checkName: String = "",
        staffName: String = "",
        className: String = "",
        subjectName: String = "",
        driverName: String = "",
        selectedBus: String = "",
        minderName: String = "",
        minderLocation: String = "",
        securityName: String = "",
        maintenanceLocation: String = "",
        studentNamesArm: String = "",
        operationScope: String = ""
    ): AutoFillResult {
        if (checkId.equals("none-listed", ignoreCase = true)) {
            return AutoFillResult("", "")
        }

        val normId = clean(checkId).uppercase()
        val qCheck = clean(checkName.ifBlank { checkId }).lowercase()

        val rawTeacher = clean(staffName)
        val teacher = rawTeacher.ifBlank { "the assigned teacher" }
        val hasClass = className.trim().isNotBlank() && !className.trim().equals("none", ignoreCase = true)
        val cls = if (hasClass) clean(className) else ""
        val inCls = if (hasClass) " in $cls" else ""
        val ofCls = if (hasClass) " of $cls" else ""
        val clsOrRoom = if (hasClass) cls else "the assigned classroom"

        val rawSubj = clean(subjectName)
        val hasSubj = rawSubj.isNotBlank() && !rawSubj.equals("general", ignoreCase = true)
        val subj = if (hasSubj) rawSubj else "the scheduled subject"
        val subjPeriod = if (hasSubj) "$rawSubj lesson" else "scheduled lesson"
        val forSubj = if (hasSubj) " for $rawSubj" else ""

        val rawDriver = clean(driverName)
        val driver = rawDriver.ifBlank { "the assigned bus driver" }
        val rawBus = clean(selectedBus)
        val bus = rawBus.ifBlank { "the assigned school bus" }
        val busWithDriver = if (rawDriver.isNotBlank()) "$bus (operated by $driver)" else bus

        val rawMinder = clean(minderName)
        val minder = rawMinder.ifBlank { "the assigned minder" }
        val rawMinderLoc = clean(minderLocation)
        val minderLoc = rawMinderLoc.ifBlank { "the assigned school wing" }

        val guard = clean(securityName).ifBlank { "the duty security officer" }
        val maintLoc = clean(maintenanceLocation).ifBlank { "the inspected campus facility" }

        val studentParts = studentNamesArm.split(Regex("[,;\\n]+")).map { it.trim() }.filter { it.isNotEmpty() }
        val students = formatList(studentParts)
        val verbWas = if (studentParts.size == 1) "was" else "were"

        return when (division) {
            ComplianceDivision.DISCIPLINE -> {
                if (targetType == "staff") {
                    resolvePair(
                        "DIS_STAFF", "discipline",
                        listOf(
                            "$teacher was not actively stationed to oversee student decorum during the designated monitoring window",
                            "$teacher did not carry out scheduled student conduct supervision duties as assigned",
                            "student behavioural monitoring assigned to $teacher was left unattended during peak movement hours",
                            "$teacher failed to enforce campus conduct standards while on assigned discipline duty"
                        ),
                        listOf(
                            "Leaves student movement and conduct unmonitored, increasing the likelihood of corridor disorder and safety lapses.",
                            "Weakens institutional discipline enforcement during high-traffic school transitions.",
                            "Creates supervisory blind spots where student misconduct can escalate unnoticed.",
                            "Undermines the school-wide behavioural accountability framework expected of duty officers."
                        )
                    )
                } else {
                    val whoSubj = if (students.isNotBlank()) "$students $verbWas" else "a group of students were"
                    val whoInvolving = if (students.isNotBlank()) "involving $students" else "involving students on campus"
                    when {
                        normId == "DIS11" || qCheck.contains("lateness to school") -> resolvePair(
                            "DIS11", "discipline",
                            listOf(
                                "$whoSubj recorded arriving at the school premises well after official resumption and assembly cut-off time",
                                "late arrival to campus beyond the approved reporting time was logged for ${students.ifBlank { "multiple students" }}",
                                "$whoSubj found entering the school premises after morning assembly and first-period commencement"
                            ),
                            listOf(
                                "Causes missed morning assembly briefings and disrupts the smooth start of first-period lessons.",
                                "Erodes punctuality habits and forces teachers to pause ongoing instruction for late entrants.",
                                "Results in lost instructional minutes at the start of the academic day and weakens school routine discipline."
                            )
                        )
                        normId == "DIS2" || normId == "DIS14" || qCheck.contains("assembly") -> resolvePair(
                            "DIS2", "discipline",
                            listOf(
                                "$whoSubj observed arriving late and disrupting orderly procession during morning assembly",
                                "$whoSubj caught strolling onto the assembly ground after official announcements had already begun",
                                "delayed turnout for morning assembly was recorded $whoInvolving"
                            ),
                            listOf(
                                "Causes students to miss key institutional directives, announcements, and morning character formation.",
                                "Disrupts the solemnity and orderly coordination of the school morning assembly.",
                                "Delays transition from assembly to first-period classrooms across the wing."
                            )
                        )
                        normId == "DIS3" || normId == "DIS15" || qCheck.contains("loiter") || qCheck.contains("truancy") -> resolvePair(
                            "DIS3", "discipline",
                            listOf(
                                "$whoSubj found loitering along the corridors during active teaching hours without an approved exit pass",
                                "truancy and unexcused roaming outside classrooms were observed $whoInvolving while lessons were underway",
                                "$whoSubj intercepted outside the learning wing during regular timetable hours without teacher clearance"
                            ),
                            listOf(
                                "Leads to direct loss of instructional time and creates distractions for nearby classes in session.",
                                "Raises student safety and accountability concerns when learners are unaccounted for during class periods.",
                                "Contributes to academic gaps for the affected students and encourages corridor noise."
                            )
                        )
                        normId == "DIS4" || qCheck.contains("bully") -> resolvePair(
                            "DIS4", "discipline",
                            listOf(
                                "an incident of peer intimidation and verbal harassment was documented $whoInvolving",
                                "$whoSubj reported for engaging in bullying behaviour toward fellow learners on campus",
                                "unacceptable harassment and aggressive peer conduct were observed $whoInvolving"
                            ),
                            listOf(
                                "Severely compromises student emotional safety, confidence, and sense of belonging on campus.",
                                "Creates a hostile learning climate that can trigger anxiety, absenteeism, and declining academic focus.",
                                "Breaches the school safeguarding commitments requiring immediate pastoral intervention."
                            )
                        )
                        normId == "DIS5" || normId == "DIS13" || qCheck.contains("dressing") || qCheck.contains("grooming") -> resolvePair(
                            "DIS5", "discipline",
                            listOf(
                                "$whoSubj found out of compliance with approved school uniform and hair grooming guidelines",
                                "improper uniform presentation and unapproved grooming standards were recorded for ${students.ifBlank { "multiple students" }}",
                                "non-conforming footwear, attire, or hair styling was observed $whoInvolving"
                            ),
                            listOf(
                                "Dilutes the school institutional identity and weakens uniform consistency across the student body.",
                                "Signals lax adherence to personal discipline and everyday campus standards.",
                                "Encourages similar dress-code disregard among peers if left uncorrected."
                            )
                        )
                        normId == "DIS6" || qCheck.contains("unauthorized exit") -> resolvePair(
                            "DIS6", "discipline",
                            listOf(
                                "$whoSubj caught attempting an unauthorized exit from the school premises without official clearance",
                                "an unapproved departure past campus security boundaries was recorded $whoInvolving",
                                "$whoSubj found leaving the school compound during active school hours without an exit pass"
                            ),
                            listOf(
                                "Poses an immediate, high-priority child safety and safeguarding hazard outside school supervision.",
                                "Exposes the school to serious custodial accountability risks and parental concern.",
                                "Represents a severe breach of campus boundary security and student movement controls."
                            )
                        )
                        normId == "DIS7" || qCheck.contains("fight") || qCheck.contains("altercation") -> resolvePair(
                            "DIS7", "discipline",
                            listOf(
                                "$whoSubj involved in a physical altercation and fighting incident on school grounds",
                                "a violent peer confrontation broke out $whoInvolving, requiring immediate staff intervention",
                                "$whoSubj engaged in physical fighting in clear breach of campus peace and safety rules"
                            ),
                            listOf(
                                "Creates an immediate risk of physical injury to involved students and nearby bystanders.",
                                "Severely disrupts campus calm, classroom focus, and the safe school environment.",
                                "Breaches zero-tolerance anti-violence rules and requires urgent disciplinary panel review."
                            )
                        )
                        normId == "DIS8" || qCheck.contains("noise") || qCheck.contains("disturbance") -> resolvePair(
                            "DIS8", "discipline",
                            listOf(
                                "excessive noise making and unruly classroom disturbance were caused ${if (students.isNotBlank()) "by $students" else "by students"} during study hours",
                                "$whoSubj observed shouting and causing persistent disruption along the learning corridor",
                                "$whoSubj flagged for disruptive behaviour that interrupted concentration in neighboring classrooms"
                            ),
                            listOf(
                                "Interrupts active teaching delivery and reduces concentration across adjacent classrooms.",
                                "Wastes valuable learning time as teachers pause instruction to restore order.",
                                "Undermines a calm, focused academic atmosphere required for deep comprehension."
                            )
                        )
                        normId == "DIS9" || normId == "DIS16" || qCheck.contains("contraband") -> resolvePair(
                            "DIS9", "discipline",
                            listOf(
                                "prohibited contraband items were discovered in the possession of ${students.ifBlank { "inspected students" }} during routine checks",
                                "$whoSubj found carrying unauthorized items barred under campus safety regulations",
                                "confiscation of restricted contraband was logged $whoInvolving during a compliance inspection"
                            ),
                            listOf(
                                "Compromises campus safety standards and introduces avoidable disciplinary hazards.",
                                "Distracts learners from academic duties and encourages covert rule-breaking among peers.",
                                "Violates institutional safeguarding protocols and requires formal confiscation and parent engagement."
                            )
                        )
                        normId == "DIS10" || qCheck.contains("defacing") || qCheck.contains("vandal") -> resolvePair(
                            "DIS10", "discipline",
                            listOf(
                                "deliberate defacing and damage to school furniture or walls were traced to ${students.ifBlank { "students in the wing" }}",
                                "$whoSubj caught vandalizing institutional property in violation of campus care rules",
                                "wilful defacement of school fixtures was observed $whoInvolving"
                            ),
                            listOf(
                                "Incurs avoidable maintenance and replacement costs for the institution.",
                                "Degrades the visual cleanliness and pride of the learning environment.",
                                "Reduces usability of classrooms and shared student facilities for other learners."
                            )
                        )
                        else -> resolvePair(
                            "DIS_GEN", "discipline",
                            listOf(
                                "$whoSubj cited for breaching the school student code of conduct during active campus hours",
                                "behavioural misconduct inconsistent with institutional decorum was documented $whoInvolving",
                                "a violation of established student conduct guidelines was recorded $whoInvolving"
                            ),
                            listOf(
                                "Undermines campus behavioural standards and orderly school culture.",
                                "Disrupts the respectful atmosphere needed for teaching and pastoral care.",
                                "Sets a negative behavioural precedent for peers if left unaddressed."
                            )
                        )
                    }
                }
            }

            // =========================================================================
            // ACADEMIC DIVISION — 100% TEACHER-CENTRIC ACA1–ACA30
            // =========================================================================
            ComplianceDivision.ACADEMIC -> {
                val acaKey = when {
                    normId in setOf(
                        "ACA1","ACA2","ACA3","ACA4","ACA5","ACA6","ACA7","ACA8","ACA9","ACA10",
                        "ACA11","ACA12","ACA13","ACA14","ACA15","ACA16","ACA17","ACA18","ACA19","ACA20",
                        "ACA21","ACA22","ACA23","ACA24","ACA25","ACA26","ACA27","ACA28","ACA29","ACA30"
                    ) -> normId
                    qCheck.contains("unprofessional misconduct") -> "ACA1"
                    qCheck.contains("behind in the scheme") -> "ACA2"
                    qCheck.contains("ahead in the scheme") -> "ACA3"
                    qCheck.contains("no scheme given") -> "ACA4"
                    qCheck.contains("unmarked assignment") -> "ACA5"
                    qCheck.contains("dirty") || qCheck.contains("disorganised") -> "ACA6"
                    qCheck.contains("faint maker") || qCheck.contains("faint marker") -> "ACA7"
                    qCheck.contains("poorly written") || qCheck.contains("quality note") -> "ACA8"
                    qCheck.contains("lateness to classroom") -> "ACA9"
                    qCheck.contains("lateness in teaching") -> "ACA10"
                    qCheck.contains("locked classroom door") -> "ACA11"
                    qCheck.contains("specific objectives") && !qCheck.contains("no topic") -> "ACA12"
                    qCheck.contains("flexible grouping") -> "ACA13"
                    qCheck.contains("incomplete note") -> "ACA14"
                    qCheck.contains("directly to academics") -> "ACA15"
                    qCheck.contains("pending disciplinary") -> "ACA16"
                    qCheck.contains("improper dressing") || qCheck.contains("dress code") || qCheck.contains("grooming") -> "ACA17"
                    qCheck.contains("poor class control") -> "ACA18"
                    qCheck.contains("marking of notes in class") -> "ACA19"
                    qCheck.contains("sitting down") -> "ACA20"
                    qCheck.contains("absence from class") -> "ACA21"
                    qCheck.contains("unmarked notes") -> "ACA22"
                    qCheck.contains("sleeping") -> "ACA23"
                    qCheck.contains("distracted during tutorial") || qCheck.contains("distracted") -> "ACA24"
                    qCheck.contains("no topic") -> "ACA25"
                    qCheck.contains("invigilation") -> "ACA26"
                    qCheck.contains("exam") && qCheck.contains("distract") -> "ACA27"
                    qCheck.contains("beating") -> "ACA28"
                    qCheck.contains("unstandardised") || qCheck.contains("unstandardized") -> "ACA29"
                    qCheck.contains("regimented plan") -> "ACA30"
                    else -> "ACA_GEN"
                }

                when (acaKey) {
                    "ACA1" -> resolvePair(
                        "ACA1", "academic",
                        listOf(
                            "$teacher exhibited unprofessional conduct unbefitting of an educator during the $subjPeriod$inCls",
                            "behaviour below expected professional teaching ethics was observed from $teacher$inCls ($subj)",
                            "$teacher acted in an unprofessional manner while interacting with learners during $subj$inCls",
                            "$teacher demonstrated poor professional decorum while on instructional duty$inCls for $subj"
                        ),
                        listOf(
                            "Erodes student respect, weakens classroom trust, and tarnishes institutional professionalism.",
                            "Sets an unsuitable behavioural example for learners and undermines school staff ethics.",
                            "Creates tension in the classroom atmosphere and impairs healthy teacher-student engagement.",
                            "Damages institutional academic reputation and calls for prompt leadership review."
                        )
                    )
                    "ACA2" -> resolvePair(
                        "ACA2", "academic",
                        listOf(
                            "$teacher is noticeably behind the approved termly scheme of work$forSubj$inCls",
                            "syllabus delivery by $teacher$inCls ($subj) is lagging behind the scheduled weekly pacing benchmark",
                            "$teacher has fallen behind the approved curriculum timeline for $subj$inCls",
                            "scheme verification showed $teacher has yet to cover scheduled $subj topics$inCls"
                        ),
                        listOf(
                            "Risks rushing critical topics later in the term and weakens student preparedness for assessments.",
                            "Leaves learners behind peers in parallel arms ahead of continuous assessments and exams.",
                            "Compresses revision time at term end and reduces depth of conceptual mastery.",
                            "Threatens complete curriculum coverage unless a structured catch-up plan is activated."
                        )
                    )
                    "ACA3" -> resolvePair(
                        "ACA3", "academic",
                        listOf(
                            "$teacher is progressing well ahead of the approved scheme of work$forSubj$inCls without adequate consolidation",
                            "$teacher was found rushing through upcoming $subj topics$inCls faster than the approved pacing plan",
                            "scheme audit indicated $teacher jumped ahead of scheduled $subj milestones$inCls",
                            "instructional pacing by $teacher in $clsOrRoom ($subj) moved ahead of the termly syllabus schedule"
                        ),
                        listOf(
                            "Leaves slower learners behind before foundational concepts are properly understood and practised.",
                            "Misaligns class content with upcoming standardized assessments and departmental trackers.",
                            "Sacrifices deep mastery and classroom exercises in favour of hurried syllabus coverage.",
                            "Creates inconsistency across parallel arms studying the same subject."
                        )
                    )
                    "ACA4" -> resolvePair(
                        "ACA4", "academic",
                        listOf(
                            "$teacher has not provided students$inCls with the termly scheme of work$forSubj",
                            "notebook checks revealed $teacher failed to issue the approved $subj topic outline to students$inCls",
                            "$teacher omitted issuing the term curriculum roadmap to students$inCls taking $subj",
                            "$teacher had not distributed the approved $subj scheme of work to learners$inCls"
                        ),
                        listOf(
                            "Leaves students and parents without clear visibility into termly topics and study expectations.",
                            "Prevents learners from reading ahead or tracking missed lessons independently.",
                            "Weakens academic transparency and complicates departmental curriculum audits.",
                            "Reduces structured self-study habits and exam preparation planning."
                        )
                    )
                    "ACA5" -> resolvePair(
                        "ACA5", "academic",
                        listOf(
                            "$teacher has a backlog of unmarked student assignments$forSubj$inCls",
                            "spot review of exercise books showed $teacher had not marked recent $subj homework$inCls",
                            "$teacher left multiple submitted $subj assignments ungraded$inCls",
                            "delayed assignment grading by $teacher was identified in $subj$inCls"
                        ),
                        listOf(
                            "Deprives students of timely corrective feedback needed before advancing to new topics.",
                            "Allows conceptual mistakes to persist uncorrected into continuous assessments.",
                            "Discourages diligent homework submission when learners see their work left unreviewed.",
                            "Delays accurate continuous assessment recording and early academic intervention."
                        )
                    )
                    "ACA6" -> resolvePair(
                        "ACA6", "academic",
                        listOf(
                            "$teacher commenced and conducted the $subjPeriod$inCls without first ensuring the classroom was tidy and properly arranged",
                            "$teacher failed to enforce basic classroom order, teaching $subj$inCls amid visible litter and disorganised desks",
                            "$teacher overlooked classroom cleanliness standards and proceeded with $subj$inCls in an untidy, cluttered room",
                            "$teacher did not instruct students to clear scattered materials or align desks before starting $subj$inCls"
                        ),
                        listOf(
                            "Reflects weak classroom stewardship by the teacher and leaves learners in an unhygienic, distracting space.",
                            "Signals lax classroom management standards and undermines the school cleanliness culture.",
                            "Hampers free teacher circulation between rows and reduces overall instructional focus.",
                            "Encourages carelessness toward shared learning spaces when left uncorrected by the teacher."
                        )
                    )
                    "ACA7" -> resolvePair(
                        "ACA7", "academic",
                        listOf(
                            "$teacher was teaching with a faint, barely legible whiteboard marker during $subj$inCls",
                            "$teacher failed to replace a depleted dry-erase marker before commencing $subj instruction$inCls",
                            "whiteboard writing by $teacher$inCls ($subj) was dim and hard to read due to a worn-out marker",
                            "poor board visibility persisted as $teacher continued using a faded marker throughout $subj$inCls"
                        ),
                        listOf(
                            "Makes board notes difficult to decipher, especially for students seated toward the rear.",
                            "Causes note-copying errors and slows down lesson pacing as learners strain to read.",
                            "Leads to eye fatigue, disengagement, and incomplete student notebooks.",
                            "Reflects avoidable lack of pre-lesson preparation for basic teaching aids."
                        )
                    )
                    "ACA8" -> resolvePair(
                        "ACA8", "academic",
                        listOf(
                            "$teacher provided poorly written $subj lesson notes$inCls that fall short of institutional content standards",
                            "review of $subj notes prepared by $teacher$inCls revealed inadequate explanations and messy structure",
                            "$teacher issued sketchy, error-prone $subj notes$inCls lacking clear worked examples",
                            "substandard note quality delivered by $teacher$forSubj$inCls requires immediate academic improvement"
                        ),
                        listOf(
                            "Leaves learners with weak study material that undermines independent revision and exam readiness.",
                            "Introduces conceptual gaps or inaccuracies into students' permanent reference notes.",
                            "Lowers overall academic rigour and weakens departmental quality benchmarks.",
                            "Directly impairs student performance during tests and summative examinations."
                        )
                    )
                    "ACA9" -> resolvePair(
                        "ACA9", "academic",
                        listOf(
                            "$teacher arrived noticeably late to $clsOrRoom for the scheduled $subjPeriod",
                            "$teacher entered $clsOrRoom several minutes after the period bell for $subj had sounded",
                            "delayed teacher entry was recorded as $teacher reported behind timetable for $subj$inCls",
                            "lateness to class by $teacher left students$inCls waiting idly at the start of $subj"
                        ),
                        listOf(
                            "Cuts into allocated instructional minutes and reduces time for guided practice and Q&A.",
                            "Leaves students unattended at period change, inviting noise and corridor disruption.",
                            "Models poor time-management habits to learners and disrupts seamless timetable flow.",
                            "Contributes to cumulative syllabus lag over the course of the term."
                        )
                    )
                    "ACA10" -> resolvePair(
                        "ACA10", "academic",
                        listOf(
                            "although present$inCls, $teacher delayed commencing active $subj teaching well into the period",
                            "$teacher spent an extended portion of the $subjPeriod$inCls settling in rather than delivering instruction",
                            "noticeable lag before actual teaching delivery was observed from $teacher during $subj$inCls",
                            "active $subj teaching by $teacher$inCls began significantly behind the scheduled start of the period"
                        ),
                        listOf(
                            "Wastes prime classroom instructional minutes and erodes time for worked examples.",
                            "Encourages student restlessness and loss of academic momentum early in the period.",
                            "Forces rushed coverage of key objectives near the closing bell.",
                            "Reduces daily instructional effectiveness and student engagement."
                        )
                    )
                    "ACA11" -> resolvePair(
                        "ACA11", "academic",
                        listOf(
                            "$teacher locked the door to $clsOrRoom from the inside while conducting $subj",
                            "$teacher kept the classroom entrance$ofCls bolted during active timetable hours ($subj)",
                            "$teacher restricted open walkthrough access by locking the classroom door during $subj$inCls",
                            "$teacher failed to keep the classroom door unlocked during scheduled $subj instruction$inCls"
                        ),
                        listOf(
                            "Obstructs routine supervisory walkthroughs and delays quick emergency response if needed.",
                            "Prevents authorised late-arriving students or officers from entering without disrupting class.",
                            "Violates institutional open-door safeguarding and transparency guidelines.",
                            "Hinders seamless quality assurance monitoring across the academic wing."
                        )
                    )
                    "ACA12" -> resolvePair(
                        "ACA12", "academic",
                        listOf(
                            "$teacher did not state or write clear, measurable specific objectives on the board for $subj$inCls",
                            "$teacher proceeded with $subj delivery$inCls without displaying specific learning objectives",
                            "board inspection showed $teacher omitted the day's specific objectives$forSubj$inCls",
                            "$teacher skipped writing clear instructional objectives before teaching $subj$inCls"
                        ),
                        listOf(
                            "Leaves students uncertain about the exact skills or outcomes expected by the end of the lesson.",
                            "Weakens lesson structure and makes end-of-period mastery evaluation less focused.",
                            "Reduces alignment between classroom delivery and approved lesson-plan targets.",
                            "Makes it harder for supervisors to gauge whether lesson goals were achieved."
                        )
                    )
                    "ACA13" -> resolvePair(
                        "ACA13", "academic",
                        listOf(
                            "$teacher did not implement flexible student grouping during the $subjPeriod$inCls",
                            "$teacher maintained static whole-class seating without differentiated grouping during $subj$inCls",
                            "$teacher failed to organize learners$inCls into collaborative or ability-responsive groups for $subj",
                            "non-compliance with flexible grouping methodology was noted in $teacher's $subj lesson$inCls"
                        ),
                        listOf(
                            "Limits peer-assisted learning and leaves struggling learners without targeted classroom support.",
                            "Reduces interactive participation and keeps quieter students passive during instruction.",
                            "Misses opportunities to stretch high-ability students while remediating slower learners.",
                            "Weakens differentiated instruction standards expected across classrooms."
                        )
                    )
                    "ACA14" -> resolvePair(
                        "ACA14", "academic",
                        listOf(
                            "$teacher failed to monitor and enforce student note completion, leaving learners$inCls with incomplete $subj notes",
                            "$teacher did not follow up on missing lesson entries across student $subj notebooks$inCls",
                            "insufficient note supervision by $teacher resulted in widespread incomplete $subj notes$inCls",
                            "weak note-checking accountability by $teacher left several students$inCls behind on required $subj notes"
                        ),
                        listOf(
                            "Reflects inadequate teacher follow-through on student note accountability and leaves learners unprepared for exams.",
                            "Widens learning disparities between diligent note-takers and learners falling behind unchecked.",
                            "Complicates parental home revision support when notebooks lack complete topic coverage.",
                            "Directly risks poor continuous assessment outcomes on topics missing from student books."
                        )
                    )
                    "ACA15" -> resolvePair(
                        "ACA15", "academic",
                        listOf(
                            "$teacher recorded a direct academic governance breach during $subj duties$inCls",
                            "$teacher failed to comply with core academic operational directives while handling $subj$inCls",
                            "$teacher breached established academic delivery standards during the $subjPeriod$inCls",
                            "a direct academic compliance gap requiring departmental review was logged against $teacher$inCls ($subj)"
                        ),
                        listOf(
                            "Directly affects instructional quality and departmental compliance standing.",
                            "Weakens institutional academic standards and requires prompt Head of Department intervention.",
                            "Risks inconsistent learning delivery if corrective steps are not taken promptly.",
                            "Requires documented remedial action to maintain school academic benchmarks."
                        )
                    )
                    "ACA16" -> resolvePair(
                        "ACA16", "academic",
                        listOf(
                            "$teacher failed to follow up on and close pending classroom disciplinary cases$inCls",
                            "$teacher left previously reported student behavioural referrals unresolved without documentation$inCls",
                            "delayed administrative follow-through by $teacher left disciplinary issues in $clsOrRoom pending closure",
                            "$teacher neglected to escalate or conclude open classroom disciplinary matters$inCls on schedule"
                        ),
                        listOf(
                            "Signals weak teacher follow-through on classroom behaviour and emboldens repeat misconduct.",
                            "Delays timely pastoral intervention and parent communication on behavioural trends.",
                            "Allows minor classroom friction to fester into bigger disruptions.",
                            "Creates gaps in institutional disciplinary logs and accountability trails."
                        )
                    )
                    "ACA17" -> resolvePair(
                        "ACA17", "academic",
                        listOf(
                            "$teacher reported for duty in attire that did not meet the school professional staff dress code",
                            "non-compliant staff dressing was observed for $teacher during active instructional hours$inCls",
                            "$teacher wore casual or unapproved attire contrary to institutional grooming guidelines",
                            "professional appearance standards were breached by $teacher while handling $subj duties$inCls"
                        ),
                        listOf(
                            "Undercuts institutional professionalism and the executive image projected to students and visitors.",
                            "Weakens staff authority when enforcing uniform and grooming rules among learners.",
                            "Dilutes adherence to the workplace dress standard expected across all teaching personnel.",
                            "Requires reminder of staff handbook grooming expectations."
                        )
                    )
                    "ACA18" -> resolvePair(
                        "ACA18", "academic",
                        listOf(
                            "$teacher struggled to maintain orderly class control and quiet focus during $subj$inCls",
                            "$teacher failed to curb rowdy student chatter and side conversations during the $subjPeriod$inCls",
                            "weak classroom management was evident as $teacher taught $subj$inCls amid persistent noise",
                            "$teacher was unable to keep students attentive and settled throughout the $subj class$inCls"
                        ),
                        listOf(
                            "Severely limits student concentration and disrupts teaching in adjoining classrooms.",
                            "Reduces actual learning absorbed during the period as noise drowns out key explanations.",
                            "Undermines teacher authority and makes subsequent lessons harder to settle.",
                            "Signals an urgent need for classroom management coaching and support."
                        )
                    )
                    "ACA19" -> resolvePair(
                        "ACA19", "academic",
                        listOf(
                            "$teacher spent active $subj instructional time seated and marking notebooks instead of teaching$inCls",
                            "rather than delivering active instruction$inCls, $teacher was occupied grading student books during $subj",
                            "$teacher diverted classroom teaching minutes to mark notes during the scheduled $subjPeriod$inCls",
                            "$teacher left students$inCls idle while using the $subj period for routine notebook marking"
                        ),
                        listOf(
                            "Wastes paid instructional minutes on administrative work meant for non-contact periods.",
                            "Leaves learners unengaged and increases idle noise or off-task behaviour in class.",
                            "Slows syllabus pacing and reduces guided interactive teaching.",
                            "Deprives students of structured explanation, questioning, and board demonstrations."
                        )
                    )
                    "ACA20" -> resolvePair(
                        "ACA20", "academic",
                        listOf(
                            "$teacher remained seated at the desk throughout active $subj lesson delivery$inCls",
                            "passive seated teaching without circulating around the room was observed from $teacher during $subj$inCls",
                            "$teacher delivered the $subjPeriod$inCls continuously sitting down instead of actively engaging the room",
                            "$teacher failed to move among students and stayed seated during active $subj instruction$inCls"
                        ),
                        listOf(
                            "Lowers classroom energy and allows students seated at the back to lose focus unnoticed.",
                            "Prevents real-time checking of student notebooks, posture, and classwork progress.",
                            "Reduces visual command of the room and weakens interactive engagement.",
                            "Falls short of active, high-presence instructional standards."
                        )
                    )
                    "ACA21" -> resolvePair(
                        "ACA21", "academic",
                        listOf(
                            "$teacher was absent from $clsOrRoom during the scheduled $subjPeriod without approved cover",
                            "$teacher did not report for the timetabled $subj lesson$inCls, leaving the class unattended",
                            "an unexcused classroom absence was logged when $teacher missed the scheduled $subj class$inCls",
                            "$teacher failed to attend the timetabled $subjPeriod$inCls, leaving learners idle"
                        ),
                        listOf(
                            "Halts curriculum progression and directly deprives students of scheduled teaching hours.",
                            "Leaves learners unsupervised, elevating noise, loitering, and safety risks.",
                            "Creates syllabus backlog and disrupts neighboring classes due to unsupervised chatter.",
                            "Breaches core instructional duty commitments and requires immediate cover verification."
                        )
                    )
                    "ACA22" -> resolvePair(
                        "ACA22", "academic",
                        listOf(
                            "$teacher accumulated an unacceptable backlog of unmarked $subj notebooks$inCls",
                            "$teacher failed to review, mark, and sign student $subj notebooks$inCls on schedule",
                            "routine notebook sampling showed $teacher left multiple weeks of $subj notes unchecked$inCls",
                            "$teacher fell noticeably behind on regular notebook marking duties for $subj$inCls"
                        ),
                        listOf(
                            "Allows copying, spelling, and formula errors in student notes to go uncorrected by the teacher.",
                            "Reduces student motivation to keep neat, complete, and accurate notebooks.",
                            "Delays early detection of learners who are skipping notes or falling behind.",
                            "Compromises the reliability of notebooks as primary exam revision tools."
                        )
                    )
                    "ACA23" -> resolvePair(
                        "ACA23", "academic",
                        listOf(
                            "$teacher failed to keep learners alert and actively engaged during $subj$inCls, allowing students to sleep unchecked",
                            "$teacher continued lecturing$inCls ($subj) without rousing or re-engaging sleeping students in class",
                            "low instructional energy and weak room scanning by $teacher left students dozing off during $subj$inCls",
                            "$teacher did not intervene or adjust delivery while learners slept through the $subjPeriod$inCls"
                        ),
                        listOf(
                            "Reflects low lesson interactivity and poor teacher vigilance over classroom engagement.",
                            "Leaves disengaged learners missing core explanations and note-taking.",
                            "Normalizes passive behaviour during tutorials and lowers overall classroom momentum.",
                            "Undermines active pedagogical standards expected of academic staff."
                        )
                    )
                    "ACA24" -> resolvePair(
                        "ACA24", "academic",
                        listOf(
                            "$teacher failed to command focused student attention during $subj$inCls, permitting widespread off-task distractions",
                            "$teacher did not redirect distracted learners back to active participation throughout the $subjPeriod$inCls",
                            "weak instructional presence by $teacher allowed students$inCls to remain visibly distracted during $subj",
                            "$teacher continued teaching $subj$inCls without curbing ongoing student side activities and inattention"
                        ),
                        listOf(
                            "Reflects weak classroom engagement and reduces student retention of core explanations.",
                            "Allows off-task behaviour to spread across rows and lowers overall lesson productivity.",
                            "Results in incomplete classwork and weaker performance in follow-up assessments.",
                            "Indicates need for stronger interactive questioning and classroom circulation by the teacher."
                        )
                    )
                    "ACA25" -> resolvePair(
                        "ACA25", "academic",
                        listOf(
                            "$teacher did not write the lesson topic or specific objectives on the board during $subj$inCls",
                            "$teacher taught $subj$inCls with a blank board header showing neither lesson topic nor objectives",
                            "whiteboard inspection revealed $teacher omitted both the $subj topic and specific objectives$inCls",
                            "$teacher conducted the $subjPeriod$inCls without displaying the topic or learning goals on the board"
                        ),
                        listOf(
                            "Disorients students regarding the exact topic being taught and how it links to prior lessons.",
                            "Leads to untitled, poorly organized student notes that are difficult to revise later.",
                            "Violates foundational lesson-presentation standards expected in every classroom.",
                            "Makes quality assurance verification of scheme alignment difficult during walkthroughs."
                        )
                    )
                    "ACA26" -> resolvePair(
                        "ACA26", "academic",
                        listOf(
                            "$teacher reported late for scheduled examination invigilation duty$inCls",
                            "delayed arrival by $teacher held up exam hall supervision readiness$inCls",
                            "$teacher failed to arrive before exam start time for assigned invigilation$inCls",
                            "lateness to exam invigilation by $teacher caused a supervision gap prior to script distribution"
                        ),
                        listOf(
                            "Delays exam commencement and elevates avoidable anxiety among candidates.",
                            "Creates early seating and question-paper distribution bottlenecks across the exam hall.",
                            "Weakens examination security during the critical pre-start settling window.",
                            "Places unfair coverage strain on punctual co-invigilators and exam officers."
                        )
                    )
                    "ACA27" -> resolvePair(
                        "ACA27", "academic",
                        listOf(
                            "$teacher was observed distracted during active examination invigilation$inCls",
                            "lapses in focused vigilance were noted as $teacher engaged in distractions during ongoing exams$inCls",
                            "$teacher failed to maintain undivided attention while invigilating active assessment papers$inCls",
                            "diverted attention by $teacher during exam invigilation$inCls compromised hall monitoring"
                        ),
                        listOf(
                            "Directly jeopardizes examination integrity and creates opportunities for malpractice.",
                            "Weakens candidate confidence in fair, strictly supervised assessment conditions.",
                            "Breaches mandatory examination invigilation conduct standards.",
                            "Undermines institutional credibility in internal and external exam management."
                        )
                    )
                    "ACA28" -> resolvePair(
                        "ACA28", "academic",
                        listOf(
                            "$teacher administered unauthorized corporal punishment (beating) to a learner$inCls during $subj",
                            "$teacher inflicted physical punishment on a student$inCls in direct violation of safeguarding rules",
                            "$teacher used physical beating against a pupil$inCls, breaching the school zero-tolerance policy",
                            "corporal punishment was carried out by $teacher$inCls instead of approved non-violent channels"
                        ),
                        listOf(
                            "Severely breaches child protection laws, student safety policies, and institutional ethics.",
                            "Causes physical harm and emotional trauma that damages student trust and well-being.",
                            "Exposes the school to serious legal, regulatory, and reputational liability.",
                            "Violates non-negotiable safeguarding standards requiring immediate executive escalation."
                        )
                    )
                    "ACA29" -> resolvePair(
                        "ACA29", "academic",
                        listOf(
                            "$teacher submitted examination reference questions$forSubj$inCls that failed approved standardization criteria",
                            "$teacher provided flawed, ambiguous, or unstandardised $subj exam questions$inCls",
                            "$teacher submitted poorly vetted $subj exam items lacking balanced difficulty or clear marking guides",
                            "quality audit found unstandardised formatting and scope errors in $teacher's $subj assessment paper"
                        ),
                        listOf(
                            "Compromises assessment fairness, validity, and accurate measurement of student mastery.",
                            "Delays exam vetting, typesetting, and printing schedules for the examination committee.",
                            "Confuses candidates during testing and can lead to disputed marks or grade distortions.",
                            "Adds avoidable rework for Heads of Department and exam officers."
                        )
                    )
                    "ACA30" -> resolvePair(
                        "ACA30", "academic",
                        listOf(
                            "$teacher deviated noticeably from the approved regimented lesson plan structure during $subj$inCls",
                            "$teacher bypassed required stages of the approved regimented teaching plan while conducting $subj$inCls",
                            "instructional delivery by $teacher$inCls ($subj) departed from the school standardized lesson workflow",
                            "non-adherence to the prescribed regimented plan template was observed for $teacher$inCls ($subj)"
                        ),
                        listOf(
                            "Weakens instructional consistency and quality predictability across parallel classes.",
                            "Omits structured checks for understanding, guided practice, or recap segments.",
                            "Reduces effectiveness of standardized pedagogical methods adopted by the school.",
                            "Can leave key syllabus sub-skills inadequately reinforced."
                        )
                    )
                    else -> {
                        val lbl = clean(checkName).ifBlank { "academic compliance standard" }
                        resolvePair(
                            "ACA_DYN_$qCheck", "academic",
                            listOf(
                                "$teacher failed to meet the required standard for ${lbl.lowercase()}$forSubj$inCls",
                                "non-compliance relating to \"$lbl\" was recorded for $teacher during the $subjPeriod$inCls",
                                "spot inspection identified a ${lbl.lowercase()} lapse by $teacher in $subj$inCls"
                            ),
                            listOf(
                                "Impacts classroom instructional quality and weakens adherence to school academic standards.",
                                "Reduces learning effectiveness for students and calls for timely supervisory follow-up.",
                                "Requires prompt corrective action by the teacher to uphold academic excellence."
                            )
                        )
                    }
                }
            }

            // =========================================================================
            // OPERATIONS DIVISION (Minders = Cleaners/Operational Workers, Transport,
            // Facilities/Maintenance, Hostel/Kitchen, Security, Dressing, Effectiveness)
            // =========================================================================
            ComplianceDivision.OPERATIONS -> {
                val scope = operationScope.lowercase()
                when {
                    scope.contains("minder") || normId == "OPR31" || qCheck.contains("minder") -> resolvePair(
                        "OPR31_MINDERS", "minders",
                        listOf(
                            "$minder failed to thoroughly sweep and mop $minderLoc, leaving visible dust, footprints, and litter behind",
                            "sanitation standards at $minderLoc were below expectation as $minder left floors, desks, and walkways improperly cleaned",
                            "$minder left overflowing waste bins and uncleaned restroom/corridor surfaces unattended at $minderLoc",
                            "incomplete housekeeping duty was recorded for $minder at $minderLoc, with cobwebs, stains, and uncleared debris still visible",
                            "$minder was delayed in completing scheduled cleaning rounds across $minderLoc before school peak hours",
                            "routine cleaning inspection at $minderLoc showed $minder did not sanitize surfaces and arrange cleaning tools properly after duty"
                        ),
                        listOf(
                            "Leaves learning and working spaces unhygienic, creating odour, dust, and health discomfort for students and staff.",
                            "Undermines campus cleanliness standards and projects a poor visual impression to parents and visitors.",
                            "Increases risk of pest attraction, slippery spots, or hygiene-related discomfort across the affected wing.",
                            "Disrupts smooth morning settling-in for classrooms and offices relying on timely sanitation support.",
                            "Reflects inadequate housekeeping accountability and requires prompt re-cleaning and verification."
                        )
                    )

                    scope.contains("transport") || (scope.isBlank() && Regex("^OPR([1-9]|1[0-2])$").matches(normId)) -> when {
                        normId == "OPR1" || qCheck.contains("tyre") -> resolvePair(
                            "OPR1", "transport",
                            listOf(
                                "worn treads or under-inflated tyres were detected on $busWithDriver",
                                "tyre safety inspection flagged balding or unevenly worn tyres on $busWithDriver",
                                "$busWithDriver was operating with tyres below safe roadworthiness tread depth"
                            ),
                            listOf(
                                "Poses a serious blowout, skidding, and braking hazard during student transit.",
                                "Compromises road safety for pupils and increases risk of mid-route breakdown.",
                                "Reduces vehicle grip and stopping control, especially on wet or uneven roads."
                            )
                        )
                        normId == "OPR2" || qCheck.contains("window") -> resolvePair(
                            "OPR2", "transport",
                            listOf(
                                "faulty window latches or cracked window panes were observed on $busWithDriver",
                                "several passenger windows on $busWithDriver were jammed, loose, or unable to shut securely",
                                "damaged glass or defective window rails were spotted during inspection of $busWithDriver"
                            ),
                            listOf(
                                "Exposes transit students to rain, dust, and potential pinch or glass injury risks.",
                                "Compromises cabin security and comfort during daily pick-up and drop-off runs.",
                                "Creates an avoidable passenger safety hazard requiring prompt fleet repair."
                            )
                        )
                        normId == "OPR3" || qCheck.contains("body") -> resolvePair(
                            "OPR3", "transport",
                            listOf(
                                "visible dents, scraped panels, or rust patches were documented on the exterior body of $busWithDriver",
                                "unrepaired body work damage and peeling paint were noted on $busWithDriver",
                                "the outer body condition of $busWithDriver fell below fleet presentation standards"
                            ),
                            listOf(
                                "Detracts from the school public brand image while the vehicle operates across town.",
                                "Risks rust progression and loose exterior trim if repairs are postponed.",
                                "Lowers overall fleet asset value and institutional presentation quality."
                            )
                        )
                        normId == "OPR4" || qCheck.contains("light") -> resolvePair(
                            "OPR4", "transport",
                            listOf(
                                "non-functional headlamps, brake lights, or turn indicators were found on $busWithDriver",
                                "electrical lighting inspection showed burnt-out signal or tail lamps on $busWithDriver",
                                "$busWithDriver was operating with defective exterior lighting components"
                            ),
                            listOf(
                                "Severely reduces visibility during early-morning or rainy transit runs.",
                                "Prevents surrounding motorists from reading braking and turning signals accurately.",
                                "Creates an immediate road-safety and traffic-enforcement compliance risk."
                            )
                        )
                        normId == "OPR5" || qCheck.contains("interior") -> resolvePair(
                            "OPR5", "transport",
                            listOf(
                                "the passenger cabin of $busWithDriver was found littered, dusty, and with stained or torn seat covers",
                                "poor interior hygiene and accumulated wrappers were observed inside $busWithDriver",
                                "seats and aisle surfaces inside $busWithDriver were not cleaned to acceptable passenger standards"
                            ),
                            listOf(
                                "Compromises student hygiene, respiratory comfort, and daily commuting experience.",
                                "Projects a careless transport standard to parents observing boarding and drop-off.",
                                "Falls short of institutional sanitation expectations for student transit vehicles."
                            )
                        )
                        normId == "OPR6" || qCheck.contains("lateness") || qCheck.contains("pick-up") -> resolvePair(
                            "OPR6", "transport",
                            listOf(
                                "$busWithDriver ran significantly behind schedule during morning pick-up or afternoon drop-off",
                                "unexplained route delay was recorded for $busWithDriver, causing late arrival on campus",
                                "$driver arrived late along the designated route for $bus, disrupting scheduled student transit"
                            ),
                            listOf(
                                "Causes transit students to miss morning assembly and initial minutes of first-period classes.",
                                "Triggers parent frustration and anxious calls to the school transport desk.",
                                "Erodes parent trust in the punctuality and reliability of school bus services."
                            )
                        )
                        normId == "OPR7" || qCheck.contains("breakdown") -> resolvePair(
                            "OPR7", "transport",
                            listOf(
                                "$busWithDriver suffered a mechanical breakdown while executing its assigned school route",
                                "an unexpected engine or mechanical failure stalled $busWithDriver during student transit",
                                "mechanical fault rendered $busWithDriver unable to complete its scheduled pick-up/drop-off run"
                            ),
                            listOf(
                                "Strands pupils along the route and demands urgent backup bus deployment.",
                                "Creates significant arrival delays and heightens parental safety concern.",
                                "Exposes gaps in preventive fleet servicing and increases emergency repair costs."
                            )
                        )
                        normId == "OPR8" || qCheck.contains("accident") -> resolvePair(
                            "OPR8", "transport",
                            listOf(
                                "a transit collision or minor road scrape was reported involving $busWithDriver",
                                "$busWithDriver was involved in a road traffic incident requiring formal safety documentation",
                                "vehicle impact incident involving $busWithDriver was flagged for immediate transport review"
                            ),
                            listOf(
                                "Poses direct passenger safety risks and requires urgent welfare confirmation for all riders.",
                                "Necessitates immediate roadworthiness inspection before the vehicle returns to service.",
                                "Triggers insurance, repair, and driver defensive-driving review requirements."
                            )
                        )
                        normId == "OPR9" || qCheck.contains("extinguisher") -> resolvePair(
                            "OPR9", "transport",
                            listOf(
                                "the onboard fire extinguisher on $busWithDriver was missing, unmounted, or past its expiry date",
                                "safety equipment audit found $busWithDriver without a valid, pressure-checked fire extinguisher",
                                "$busWithDriver failed mandatory fire-safety readiness checks due to a missing or expired extinguisher"
                            ),
                            listOf(
                                "Leaves the bus unprepared to contain an electrical or engine-bay fire emergency.",
                                "Directly breaches statutory transport safety and emergency-readiness standards.",
                                "Exposes the school fleet to traffic-authority citations during roadside checks."
                            )
                        )
                        normId == "OPR10" || qCheck.contains("jack") -> resolvePair(
                            "OPR10", "transport",
                            listOf(
                                "$busWithDriver was dispatched without a functional hydraulic jack or complete spare-wheel tool kit",
                                "emergency roadside equipment check found the jack/wheel spanner missing from $busWithDriver",
                                "$busWithDriver lacked mandatory roadside wheel-recovery tools during fleet verification"
                            ),
                            listOf(
                                "Prolongs roadside delays if a puncture occurs during student pick-up or drop-off.",
                                "Leaves the driver unable to resolve routine tyre emergencies independently.",
                                "Increases student exposure along busy roads while awaiting external rescue."
                            )
                        )
                        normId == "OPR11" || qCheck.contains("licence") || qCheck.contains("license") -> resolvePair(
                            "OPR11", "transport",
                            listOf(
                                "$driver was operating $bus without presenting a current, valid driver's licence",
                                "compliance verification found $driver's driving licence expired or unavailable on file for $bus",
                                "$driver could not produce a valid statutory driving permit during transport audit for $bus"
                            ),
                            listOf(
                                "Constitutes a serious breach of road traffic laws and school transport compliance policy.",
                                "Exposes the institution to legal, insurance, and regulatory sanctions.",
                                "Requires suspending driving duty until valid licensing is verified and archived."
                            )
                        )
                        normId == "OPR12" || qCheck.contains("dressing") -> resolvePair(
                            "OPR12", "transport",
                            listOf(
                                "$driver reported for transit duty on $bus out of compliance with the official transport uniform",
                                "improper or untidy work attire was observed on $driver while operating $bus",
                                "$driver failed to wear approved school transport uniform and identification on $bus"
                            ),
                            listOf(
                                "Weakens easy visual identification of authorized school drivers by parents and students.",
                                "Diminishes the smart, trustworthy public representation of school transport staff.",
                                "Undermines uniform discipline across the wider operational workforce."
                            )
                        )
                        else -> resolvePair(
                            "OPR_TR_GEN", "transport",
                            listOf(
                                "a fleet readiness compliance gap was noted on $busWithDriver",
                                "transport audit flagged operational non-compliance involving $busWithDriver"
                            ),
                            listOf(
                                "Affects student transit safety, schedule reliability, and fleet maintenance standards.",
                                "Requires prompt transport office follow-up to keep daily school runs dependable."
                            )
                        )
                    }

                    scope.contains("maint") || scope.contains("facilit") || Regex("^OPR(1[3-9]|2[0-4]|32)$").matches(normId) -> when {
                        normId == "OPR13" || qCheck.contains("door") -> resolvePair(
                            "OPR13", "operations",
                            listOf(
                                "a damaged door lock, loose handle, or misaligned hinge was found at $maintLoc",
                                "the entrance door at $maintLoc failed to latch properly due to faulty hardware",
                                "broken door fittings and worn hinges requiring carpentry repair were inspected at $maintLoc"
                            ),
                            listOf(
                                "Compromises room security, controlled access, and safe protection of equipment inside.",
                                "Creates pinch or impact hazards for students and staff entering or exiting.",
                                "Causes slamming noise that disrupts nearby classrooms and accelerates frame damage."
                            )
                        )
                        normId == "OPR14" || qCheck.contains("window") -> resolvePair(
                            "OPR14", "operations",
                            listOf(
                                "broken window panes, loose louvres, or a damaged frame were inspected at $maintLoc",
                                "faulty window latches at $maintLoc prevented proper opening or weather-tight closure",
                                "cracked glazing and bent window fittings were documented at $maintLoc"
                            ),
                            listOf(
                                "Exposes occupants and furniture to rain splash, drafts, and external noise.",
                                "Creates a sharp-glass injury hazard if broken louvres or panes are not promptly replaced.",
                                "Reduces ventilation control and compromises room security overnight."
                            )
                        )
                        normId == "OPR15" || qCheck.contains("table") -> resolvePair(
                            "OPR15", "operations",
                            listOf(
                                "wobbly, splintered, or broken tables/desks were observed at $maintLoc",
                                "several student or work tables at $maintLoc had loose joints and uneven writing surfaces",
                                "damaged desk frames requiring carpentry reinforcement were logged at $maintLoc"
                            ),
                            listOf(
                                "Hinders neat student handwriting, ergonomic posture, and focused desk work.",
                                "Creates risk of sudden collapse or splinters injuring learners.",
                                "Increases replacement costs if minor loose joints are left unrepaired."
                            )
                        )
                        normId == "OPR16" || qCheck.contains("chair") -> resolvePair(
                            "OPR16", "operations",
                            listOf(
                                "broken, wobbly, or missing-backrest chairs were identified at $maintLoc",
                                "defective seating units with cracked legs or loose screws were found at $maintLoc",
                                "multiple damaged chairs unsuitable for safe student use were inspected at $maintLoc"
                            ),
                            listOf(
                                "Poses an immediate fall and physical injury hazard for students and staff.",
                                "Causes classroom discomfort and distracts learners from sustained concentration.",
                                "Reduces usable seating count and forces awkward desk sharing."
                            )
                        )
                        normId == "OPR17" || qCheck.contains("tile") -> resolvePair(
                            "OPR17", "operations",
                            listOf(
                                "cracked, chipped, or lifted floor tiles were observed at $maintLoc",
                                "uneven broken tiling creating rough floor edges was documented at $maintLoc",
                                "damaged floor tiles requiring grouting and replacement were found at $maintLoc"
                            ),
                            listOf(
                                "Creates an active trip hazard along high-footfall walkways and classroom floors.",
                                "Traps dirt and moisture beneath loose tiles, complicating daily cleaning.",
                                "Spreads damage to adjoining tiles quickly if not patched promptly."
                            )
                        )
                        normId == "OPR18" || qCheck.contains("light") -> resolvePair(
                            "OPR18", "operations",
                            listOf(
                                "burnt-out, dim, or persistently flickering light fittings were observed at $maintLoc",
                                "inadequate room lighting caused by dead bulbs or faulty switches was logged at $maintLoc",
                                "non-functional electrical light points requiring replacement were inspected at $maintLoc"
                            ),
                            listOf(
                                "Strains student and staff eyesight during reading, writing, and board viewing.",
                                "Creates dim corners that lower alertness and classroom productivity.",
                                "Flickering fixtures cause visual discomfort and signal possible electrical wear."
                            )
                        )
                        normId == "OPR19" || qCheck.contains("fan") -> resolvePair(
                            "OPR19", "operations",
                            listOf(
                                "non-functional, wobbling, or excessively noisy ceiling fans were inspected at $maintLoc",
                                "faulty fan regulators or dead cooling fans were recorded at $maintLoc",
                                "poor air circulation caused by malfunctioning fans was observed at $maintLoc"
                            ),
                            listOf(
                                "Causes heat discomfort and drowsiness during warm afternoon instructional hours.",
                                "Wobbling or loud fans pose a mechanical distraction and potential overhead safety risk.",
                                "Lowers student focus and overall comfort across occupied classrooms or offices."
                            )
                        )
                        normId == "OPR20" || qCheck.contains("flower") -> resolvePair(
                            "OPR20", "operations",
                            listOf(
                                "overgrown, dry, or unkempt flowerbeds and shrubs were noted around $maintLoc",
                                "landscaping hedges and ornamental plants near $maintLoc were left untrimmed and weed-choked",
                                "flower borders at $maintLoc lacked watering, weeding, and neat edging"
                            ),
                            listOf(
                                "Diminishes the welcoming green aesthetics and visual pride of the school grounds.",
                                "Overgrown foliage can harbour insects, litter, or pests near pedestrian paths.",
                                "Projects neglected groundskeeping to visiting parents and stakeholders."
                            )
                        )
                        normId == "OPR21" || qCheck.contains("tidiness") -> resolvePair(
                            "OPR21", "operations",
                            listOf(
                                "scattered litter, dusty corners, and unorganized clutter were observed at $maintLoc",
                                "general tidiness at $maintLoc fell below institutional cleanliness benchmarks",
                                "visible untidiness requiring immediate housekeeping attention was noted at $maintLoc"
                            ),
                            listOf(
                                "Undermines school sanitation standards and degrades the daily learning environment.",
                                "Encourages careless littering habits among students when areas appear neglected.",
                                "Creates an unhygienic and cluttered impression for visitors and staff."
                            )
                        )
                        normId == "OPR22" || qCheck.contains("pipe") -> resolvePair(
                            "OPR22", "operations",
                            listOf(
                                "a leaking water pipe, dripping tap, or plumbing joint fault was detected at $maintLoc",
                                "persistent water seepage from damaged piping was observed at $maintLoc",
                                "faulty plumbing fixtures causing pooling water were logged during inspection at $maintLoc"
                            ),
                            listOf(
                                "Causes continuous water wastage and inflates campus utility expenses.",
                                "Creates slippery wet floors that pose an immediate slip-and-fall hazard.",
                                "Promotes wall dampness, algae growth, and long-term structural deterioration."
                            )
                        )
                        normId == "OPR23" || qCheck.contains("kerb") -> resolvePair(
                            "OPR23", "operations",
                            listOf(
                                "chipped, faded, or worn walkway kerbs were observed along $maintLoc",
                                "deteriorated kerb concrete and peeling safety paint were noted around $maintLoc",
                                "unkempt and broken kerb stones requiring masonry touch-up were logged at $maintLoc"
                            ),
                            listOf(
                                "Reduces crisp walkway demarcation and campus perimeter visual appeal.",
                                "Broken concrete edges create minor tripping hazards along pedestrian paths.",
                                "Signals delayed preventive grounds and masonry upkeep."
                            )
                        )
                        normId == "OPR24" || qCheck.contains("ac") -> resolvePair(
                            "OPR24", "operations",
                            listOf(
                                "the air conditioning unit at $maintLoc was malfunctioning, blowing warm air, or leaking condensate water",
                                "a faulty AC system requiring HVAC servicing was detected at $maintLoc",
                                "water dripping from an indoor AC unit and weak cooling performance were observed at $maintLoc"
                            ),
                            listOf(
                                "Impairs indoor climate comfort in offices, labs, or air-conditioned spaces.",
                                "Condensate water leaks can stain walls, damage electronics, and create wet floor hazards.",
                                "Increases power consumption and risks compressor burnout if operated while faulty."
                            )
                        )
                        else -> resolvePair(
                            "OPR32", "operations",
                            listOf(
                                "an unresolved general facility maintenance defect was observed at $maintLoc",
                                "wear and structural disrepair requiring prompt technical dispatch were documented at $maintLoc",
                                "routine inspection at $maintLoc uncovered neglected maintenance issues needing repair"
                            ),
                            listOf(
                                "Allows minor facility wear to escalate into costlier structural repairs.",
                                "Compromises daily safety, comfort, and smooth campus operations.",
                                "Detracts from the polished physical standards expected across the school."
                            )
                        )
                    }

                    scope.contains("hostel") || scope.contains("kitchen") || Regex("^OPR(2[5-9]|30)$").matches(normId) -> when {
                        normId == "OPR25" || qCheck.contains("promptness") -> resolvePair(
                            "OPR25", "hostel",
                            listOf(
                                "boarding students exited the hostel behind schedule, delaying arrival for morning assembly and first-period classes",
                                "slow morning turnout from hostel quarters was observed, with boarders trailing the official movement bell",
                                "insufficient morning push by hostel supervisors resulted in boarders leaving dormitories late for class"
                            ),
                            listOf(
                                "Causes preventable lateness to morning assembly and first-period lessons for boarding students.",
                                "Disrupts morning settling-in across classes and weakens boarding time-management habits.",
                                "Undercuts the structured daily routine expected of the boarding house."
                            )
                        )
                        normId == "OPR26" || qCheck.contains("etiquette") -> resolvePair(
                            "OPR26", "hostel",
                            listOf(
                                "poor dining hall table etiquette, disorderly serving lines, and avoidable food spillage were observed during meal service",
                                "boarders displayed noisy, unrefined table manners during dining hours with minimal hall supervision",
                                "substandard mealtime decorum and scattered food crumbs were logged in the dining hall"
                            ),
                            listOf(
                                "Leads to unnecessary food wastage and untidy dining hall surfaces.",
                                "Weakens social refinement, courtesy, and character training expected of boarding students.",
                                "Creates extra cleaning workload and attracts pests if spills are not contained promptly."
                            )
                        )
                        normId == "OPR27" || qCheck.contains("hot water") -> resolvePair(
                            "OPR27", "hostel",
                            listOf(
                                "hot water supply was unavailable or inconsistent in hostel bathing cubicles during morning preparation",
                                "boarding students faced cold bathing water due to a heater fault or unscheduled hot-water delay",
                                "interrupted hot water availability in hostel bathrooms was documented during inspection"
                            ),
                            listOf(
                                "Causes discomfort for young boarders during cool mornings and slows bathing turnout.",
                                "Delays hostel morning readiness and can contribute to late arrival for breakfast and classes.",
                                "Requires prompt maintenance check on boilers, heaters, or supply timing."
                            )
                        )
                        normId == "OPR28" || qCheck.contains("drinking") || qCheck.contains("water") -> resolvePair(
                            "OPR28", "hostel",
                            listOf(
                                "disrupted potable drinking water or low tap water flow was recorded in the hostel/kitchen area",
                                "boarders experienced shortages or poor clarity in drinking and domestic-use water supply",
                                "interrupted utility water supply affected hostel sanitation and kitchen preparation readiness"
                            ),
                            listOf(
                                "Directly compromises boarder hydration, personal hygiene, and kitchen sanitation.",
                                "Raises immediate health and welfare concerns across the boarding facility.",
                                "Slows meal preparation, dishwashing, and restroom flushing routines."
                            )
                        )
                        normId == "OPR29" || qCheck.contains("cleanliness") -> resolvePair(
                            "OPR29", "hostel",
                            listOf(
                                "hostel dormitories, bathrooms, or kitchen preparation surfaces did not meet required hygiene standards",
                                "unmade beds, cluttered locker corners, and unwashed kitchen surfaces were observed during inspection",
                                "substandard cleanliness and lingering odour were documented across the hostel and kitchen wing"
                            ),
                            listOf(
                                "Exposes boarding students to preventable hygiene and food-safety health risks.",
                                "Attracts pests and degrades overall boarding living comfort.",
                                "Breaches institutional pastoral care and kitchen sanitation protocols."
                            )
                        )
                        normId == "OPR30" || qCheck.contains("siesta") -> resolvePair(
                            "OPR30", "hostel",
                            listOf(
                                "lax siesta enforcement was observed in the hostel, with boarders noisy or roaming during mandatory rest hours",
                                "afternoon siesta quiet time was poorly supervised, allowing chatter and movement across dormitories",
                                "inconsistent hostel supervision during scheduled siesta hours led to widespread restlessness"
                            ),
                            listOf(
                                "Deprives growing boarders of essential afternoon rest needed for evening prep concentration.",
                                "Leads to student fatigue, irritability, and drowsiness during evening study and next-day lessons.",
                                "Weakens structured boarding discipline and quiet-hour accountability."
                            )
                        )
                        else -> resolvePair(
                            "OPR_HOSTEL_GEN", "hostel",
                            listOf("an operational welfare or sanitation gap was observed in the hostel/kitchen wing during routine rounds"),
                            listOf("Impacts boarder daily welfare, comfort, and institutional boarding standards.")
                        )
                    }

                    scope.contains("secur") || normId.startsWith("SEC") -> when {
                        normId == "SEC1" || qCheck.contains("post desertion") || qCheck.contains("absent") -> resolvePair(
                            "SEC1", "security",
                            listOf(
                                "$guard deserted the assigned security duty post without authorized relief cover",
                                "the designated access point was found unmanned after $guard left post without handover",
                                "$guard was absent from the assigned guard station during active monitoring hours"
                            ),
                            listOf(
                                "Leaves a critical campus entry/exit point completely unmonitored and exposed.",
                                "Creates an immediate safeguarding and unauthorized-intrusion vulnerability.",
                                "Breaches strict security-post handover protocols requiring urgent supervisor intervention."
                            )
                        )
                        normId == "SEC2" || qCheck.contains("gate") || qCheck.contains("logbook") -> resolvePair(
                            "SEC2", "security",
                            listOf(
                                "$guard failed to log incoming visitors properly or left the campus gate unbolted and unscreened",
                                "incomplete visitor register entries and lax gate screening were observed under $guard",
                                "unverified guests were allowed past the gate by $guard without recording full sign-in details"
                            ),
                            listOf(
                                "Prevents accurate tracking of non-staff individuals present on campus at any time.",
                                "Elevates risk of unauthorized visitors entering student zones unescorted.",
                                "Compromises emergency evacuation headcounts and campus access audit trails."
                            )
                        )
                        normId == "SEC3" || qCheck.contains("patrol") -> resolvePair(
                            "SEC3", "security",
                            listOf(
                                "$guard missed scheduled perimeter patrol rounds along the campus boundary during shift",
                                "routine security patrol checkpoints were left unverified by $guard",
                                "perimeter boundary inspection was skipped during $guard's assigned watch"
                            ),
                            listOf(
                                "Creates unmonitored blind spots along rear fences, hostels, and isolated blocks.",
                                "Delays early detection of perimeter tampering, loitering, or safety hazards.",
                                "Weakens proactive deterrence across the wider school compound."
                            )
                        )
                        normId == "SEC4" || qCheck.contains("sleeping") -> resolvePair(
                            "SEC4", "security",
                            listOf(
                                "$guard was discovered sleeping while actively stationed on security shift",
                                "severe lapse in vigilance occurred as $guard fell asleep at the assigned duty post",
                                "unannounced check caught $guard dozing off instead of monitoring campus access"
                            ),
                            listOf(
                                "Severely compromises campus safety, perimeter deterrence, and emergency response.",
                                "Exposes school assets and boarding students to preventable security threats.",
                                "Constitutes a critical breach of guard duty standards requiring urgent review."
                            )
                        )
                        else -> resolvePair(
                            "SEC_GEN", "security",
                            listOf("a security protocol non-compliance was noted at the guard post manned by $guard"),
                            listOf("Weakens the school overall security posture and safeguarding assurance.")
                        )
                    }

                    scope.contains("dressing") || normId == "OPR33" || qCheck.contains("dressing") -> {
                        val target = rawTeacher.ifBlank { rawMinder.ifBlank { rawDriver.ifBlank { "the operational staff member" } } }
                        resolvePair(
                            "OPR33", "operations",
                            listOf(
                                "$target reported for operational duty out of compliance with approved staff uniform and grooming rules",
                                "non-compliant work attire lacking required neatness or official uniform was observed for $target",
                                "operational dress-code standards were not observed by $target while on school premises"
                            ),
                            listOf(
                                "Reduces clear visual identification of operational staff across campus zones.",
                                "Detracts from the smart, disciplined institutional image expected by parents and visitors.",
                                "Weakens uniform consistency across support departments."
                            )
                        )
                    }

                    scope.contains("effectiveness") || normId == "OPR34" || qCheck.contains("effectiveness") -> {
                        val target = rawTeacher.ifBlank { rawMinder.ifBlank { rawDriver.ifBlank { "the assigned operational personnel" } } }
                        resolvePair(
                            "OPR34", "operations",
                            listOf(
                                "sluggish turnaround and low task effectiveness were observed in $target's execution of assigned operational duties",
                                "$target failed to complete scheduled operational deliverables within the approved response window",
                                "avoidable delays and incomplete follow-through on routine operational tasks were logged for $target"
                            ),
                            listOf(
                                "Slows down essential campus support workflows and inconveniences academic and administrative teams.",
                                "Creates backlogs that compound operational bottlenecks across the week.",
                                "Reduces overall institutional efficiency and service reliability."
                            )
                        )
                    }

                    else -> resolvePair(
                        "OPR_GEN_$qCheck", "operations",
                        listOf(
                            "an operational compliance exception under \"${clean(checkName).ifBlank { "operational standard" }}\" was observed at $maintLoc",
                            "routine inspection flagged non-compliance with ${clean(checkName).ifBlank { "operational" }.lowercase()} standards during campus operations"
                        ),
                        listOf(
                            "Disrupts smooth day-to-day campus operations and weakens facility readiness.",
                            "Requires timely follow-up from the operations unit to restore full compliance."
                        )
                    )
                }
            }

            // =========================================================================
            // CDS DIVISION (CDS1–CDS11 + Projector)
            // =========================================================================
            ComplianceDivision.CDS -> when {
                normId == "CDS1" || qCheck.contains("cbt") -> resolvePair(
                    "CDS1", "cds",
                    listOf(
                        "CBT lab terminals experienced network drops or login freezes during an active student testing session",
                        "multiple Computer-Based Test workstations were unresponsive or misconfigured ahead of scheduled CBT exams",
                        "connectivity instability in the CBT centre disrupted smooth exam delivery and timer synchronization"
                    ),
                    listOf(
                        "Interrupts candidate concentration, causes exam delays, and heightens student test anxiety.",
                        "Compromises testing schedule timelines and risks incomplete digital score submissions.",
                        "Undermines institutional confidence in computer-based assessment reliability."
                    )
                )
                normId == "CDS2" || qCheck.contains("hardware") -> resolvePair(
                    "CDS2", "cds",
                    listOf(
                        "faulty institutional ICT hardware components (peripherals, UPS, or system units) were found unserviced",
                        "damaged cables, failing power units, or unresponsive hardware peripherals were noted during CDS audit"
                    ),
                    listOf(
                        "Slows down administrative and academic workflows reliant on functional digital equipment.",
                        "Risks sudden data loss or further hardware damage if power/component issues persist."
                    )
                )
                normId == "CDS3" || qCheck.contains("website") -> resolvePair(
                    "CDS3", "cds",
                    listOf(
                        "the school website displayed outdated announcements, broken links, or slow/unavailable page loading",
                        "routine web audit identified unupdated term information or layout glitches on the institutional website"
                    ),
                    listOf(
                        "Presents an outdated or unprofessional digital first impression to prospective parents and visitors.",
                        "Causes confusion when parents rely on the website for current term dates and admissions details."
                    )
                )
                normId == "CDS4" || qCheck.contains("marketing") -> resolvePair(
                    "CDS4", "cds",
                    listOf(
                        "scheduled digital marketing campaigns, social media updates, or admissions outreach content fell behind calendar",
                        "inconsistent brand messaging or delayed publication of school highlights was noted across digital channels"
                    ),
                    listOf(
                        "Reduces institutional visibility and slows prospective parent admissions enquiries.",
                        "Misses timely opportunities to showcase school achievements and student milestones."
                    )
                )
                normId == "CDS5" || qCheck.contains("exam record") -> resolvePair(
                    "CDS5", "cds",
                    listOf(
                        "incomplete digital score backups, missing CA entries, or unverified exam records were detected in the CDS repository",
                        "discrepancies in uploaded examination records awaiting reconciliation were flagged during data audit"
                    ),
                    listOf(
                        "Threatens grade accuracy, transcript reliability, and timely report-card compilation.",
                        "Delays academic performance reviews by Heads of Department and Directorate."
                    )
                )
                normId == "CDS6" || qCheck.contains("staff record") -> resolvePair(
                    "CDS6", "cds",
                    listOf(
                        "staff personnel records in the central digital register were found outdated, incomplete, or missing role updates",
                        "discrepancies between active campus staff and digital CDS staff records were logged during audit"
                    ),
                    listOf(
                        "Impairs accurate workforce reporting, appraisal allocation, and compliance tracking.",
                        "Causes administrative friction when HR or assessment rosters pull stale staff data."
                    )
                )
                normId == "CDS7" || qCheck.contains("camera") || qCheck.contains("cctv") -> resolvePair(
                    "CDS7", "cds",
                    listOf(
                        "campus CCTV surveillance camera feeds were offline, blurred, or obstructed during monitoring checks",
                        "gaps in live CCTV recording coverage or misaligned camera angles were identified in key campus zones"
                    ),
                    listOf(
                        "Creates critical security and safeguarding blind spots across monitored campus zones.",
                        "Prevents reliable video playback during incident investigations or compliance audits."
                    )
                )
                normId == "CDS8" || qCheck.contains("printer") || qCheck.contains("computer") -> resolvePair(
                    "CDS8", "cds",
                    listOf(
                        "office printers or workstations experienced persistent paper jams, low toner, or unaddressed software malfunctions",
                        "unserviced printing devices and malfunctioning office computers were delaying daily document production"
                    ),
                    listOf(
                        "Delays printing of exam papers, lesson notes, circulars, and administrative records.",
                        "Reduces staff daily productivity and creates avoidable bottlenecks at shared printers."
                    )
                )
                normId == "CDS9" || qCheck.contains("result portal") -> resolvePair(
                    "CDS9", "cds",
                    listOf(
                        "the online result portal experienced sync errors, slow response times, or inaccessible student report views",
                        "technical glitches on the result portal prevented smooth score uploads or parent report-card access"
                    ),
                    listOf(
                        "Delays timely release of termly student results to parents and guardians.",
                        "Undercuts confidence in the school digital academic reporting infrastructure."
                    )
                )
                normId == "CDS10" || qCheck.contains("documentation") -> resolvePair(
                    "CDS10", "cds",
                    listOf(
                        "required institutional digital documentation, SOP logs, or event archives were incomplete or poorly indexed",
                        "routine audit uncovered missing backup records and unfiled digital documentation across CDS folders"
                    ),
                    listOf(
                        "Slows down retrieval of official records during management reviews or accreditation checks.",
                        "Increases risk of losing institutional knowledge or vital compliance history."
                    )
                )
                normId == "CDS11" || qCheck.contains("biometric") -> resolvePair(
                    "CDS11", "cds",
                    listOf(
                        "the biometric attendance scanner was unresponsive, offline, or displaying unsynchronized clock times",
                        "biometric attendance device glitches caused failed fingerprint/face reads and morning sign-in queues"
                    ),
                    listOf(
                        "Produces incomplete or inaccurate staff punctuality and attendance logs.",
                        "Creates morning congestion at sign-in points and forces fallback to manual sheets."
                    )
                )
                normId == "CDS_PROJ" || qCheck.contains("projector") -> resolvePair(
                    "CDS_PROJ", "cds",
                    listOf(
                        "the classroom projector had a dim/faulty lamp, loose HDMI/VGA connection, or display sync failure",
                        "audiovisual projection failed during scheduled multimedia instruction due to an unserviced projector"
                    ),
                    listOf(
                        "Disrupts multimedia-assisted teaching and lowers visual engagement during lessons.",
                        "Forces teachers to abandon prepared slides and improvise on the whiteboard mid-period."
                    )
                )
                else -> resolvePair(
                    "CDS_GEN_$qCheck", "cds",
                    listOf(
                        "a CDS technical compliance issue relating to \"${clean(checkName).ifBlank { "digital systems" }}\" was identified during systems audit",
                        "routine ICT inspection flagged an unresolved fault under ${clean(checkName).ifBlank { "digital infrastructure" }.lowercase()}"
                    ),
                    listOf(
                        "Affects institutional digital reliability, workflow continuity, and data accuracy.",
                        "Requires prompt CDS technical intervention to prevent wider service disruption."
                    )
                )
            }
        }
    }

    private fun formatList(parts: List<String>): String = when (parts.size) {
        0 -> ""
        1 -> parts[0]
        2 -> "${parts[0]} and ${parts[1]}"
        else -> "${parts.dropLast(1).joinToString(", ")}, and ${parts.last()}"
    }
}
