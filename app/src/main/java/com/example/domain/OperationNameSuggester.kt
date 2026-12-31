package com.example.domain

import com.example.data.model.ComplianceReport
import kotlin.math.max
import kotlin.math.min

data class NameSuggestion(
    val name: String,
    val count: Int,
    val lastDate: String
)

/**
 * Smart fuzzy name-suggestion engine for Operation subdivisions
 * (Transport / Minders / Security / Hostel / Maintenance).
 *
 * Mirrors Compliance Web's `operationNameSuggestions.js`:
 * - Strictly isolates history to the selected subdivision.
 * - Shows top frequent/recent names immediately on focus (even when query is empty).
 * - Ranks partial and serious typos via exact/prefix/token match,
 *   Damerau-Levenshtein distance, character bigram Dice coefficient,
 *   and vowel-collapsed consonant skeleton.
 */
object OperationNameSuggester {

    private val INVALID_NAMES = setOf(
        "",
        "operation",
        "operations",
        "transport",
        "minders",
        "minder",
        "security",
        "maintenance",
        "hostel",
        "kitchen",
        "hostel/kitchen",
        "hostel / kitchen",
        "campus security",
        "n/a",
        "na",
        "none",
        "unknown",
        "unassigned",
        "null",
        "undefined"
    )

    private val BUS_REGEX = Regex("^bus\\s*\\d+", RegexOption.IGNORE_CASE)

    private fun normalize(value: String): String =
        value.lowercase()
            .replace(Regex("[^a-z0-9\\s]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()

    private fun consonantSkeleton(value: String): String =
        normalize(value)
            .replace(" ", "")
            .replace(Regex("[aeiouyw]"), "")
            .replace(Regex("(.)\\1+"), "$1")

    private fun levenshtein(a: String, b: String): Int {
        val m = a.length
        val n = b.length
        if (m == 0) return n
        if (n == 0) return m
        var prev = IntArray(n + 1) { it }
        var curr = IntArray(n + 1)
        for (i in 1..m) {
            curr[0] = i
            val ca = a[i - 1]
            for (j in 1..n) {
                val cost = if (ca == b[j - 1]) 0 else 1
                var best = min(min(curr[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost)
                if (i > 1 && j > 1 && ca == b[j - 2] && a[i - 2] == b[j - 1]) {
                    best = min(best, prev[j - 1])
                }
                curr[j] = best
            }
            val tmp = prev
            prev = curr
            curr = tmp
        }
        return prev[n]
    }

    private fun bigramDice(a: String, b: String): Double {
        val sa = a.replace(" ", "")
        val sb = b.replace(" ", "")
        if (sa.length < 2 || sb.length < 2) return if (sa == sb) 1.0 else 0.0
        val counts = HashMap<String, Int>()
        for (i in 0 until sa.length - 1) {
            val bg = sa.substring(i, i + 2)
            counts[bg] = (counts[bg] ?: 0) + 1
        }
        var hits = 0
        for (i in 0 until sb.length - 1) {
            val bg = sb.substring(i, i + 2)
            val c = counts[bg] ?: 0
            if (c > 0) {
                hits++
                counts[bg] = c - 1
            }
        }
        return (2.0 * hits) / ((sa.length - 1) + (sb.length - 1))
    }

    private fun similarityScore(query: String, candidate: String): Double {
        val q = normalize(query)
        val c = normalize(candidate)
        if (q.isEmpty() || c.isEmpty()) return 0.0
        if (c == q) return 1.0

        var best = 0.0
        if (c.startsWith(q)) best = max(best, 0.96)
        else if (c.contains(q)) best = max(best, 0.88)

        val qTokens = q.split(" ").filter { it.isNotBlank() }
        val cTokens = c.split(" ").filter { it.isNotBlank() }
        if (qTokens.isNotEmpty() && cTokens.isNotEmpty()) {
            var tokenSum = 0.0
            for (qt in qTokens) {
                var bestTok = 0.0
                for (ct in cTokens) {
                    if (ct == qt) {
                        bestTok = 1.0
                        break
                    }
                    if (ct.startsWith(qt)) {
                        bestTok = max(bestTok, 0.93)
                        continue
                    }
                    if (ct.contains(qt) && qt.length >= 2) {
                        bestTok = max(bestTok, 0.82)
                        continue
                    }
                    val dist = levenshtein(qt, ct)
                    val maxLen = max(qt.length, ct.length)
                    val levSim = if (maxLen > 0) 1.0 - dist.toDouble() / maxLen else 0.0
                    val dice = bigramDice(qt, ct)
                    val qSkel = consonantSkeleton(qt)
                    val cSkel = consonantSkeleton(ct)
                    var skelSim = 0.0
                    if (qSkel.length >= 2 && cSkel.length >= 2) {
                        val sd = levenshtein(qSkel, cSkel)
                        skelSim = 1.0 - sd.toDouble() / max(qSkel.length, cSkel.length)
                    }
                    bestTok = max(bestTok, max(levSim, max(dice * 0.92, skelSim * 0.86)))
                }
                tokenSum += bestTok
            }
            best = max(best, (tokenSum / qTokens.size) * 0.95)
        }

        val qFlat = q.replace(" ", "")
        val cFlat = c.replace(" ", "")
        val fullMax = max(qFlat.length, cFlat.length)
        if (fullMax > 0) {
            best = max(best, 1.0 - levenshtein(qFlat, cFlat).toDouble() / fullMax)
        }
        best = max(best, bigramDice(q, c) * 0.9)

        val qFullSkel = consonantSkeleton(q)
        val cFullSkel = consonantSkeleton(c)
        if (qFullSkel.length >= 2 && cFullSkel.length >= 2) {
            val sd = levenshtein(qFullSkel, cFullSkel)
            best = max(best, (1.0 - sd.toDouble() / max(qFullSkel.length, cFullSkel.length)) * 0.82)
        }
        return best
    }

    private fun detectSubdivision(report: ComplianceReport): String {
        val combined = listOfNotNull(
            report.staffGroup,
            report.subject,
            report.category,
            report.complianceCheck,
            report.assignedLocation
        ).joinToString(" ").lowercase()

        return when {
            combined.contains("transport") || combined.contains("driver") || combined.contains("bus ") -> "Transport"
            combined.contains("minder") || combined.contains("creche") || combined.contains("nanny") -> "Minders"
            combined.contains("security") || combined.contains("gate") || combined.contains("guard") || combined.contains("patrol") -> "Security"
            combined.contains("hostel") || combined.contains("kitchen") -> "Hostel / Kitchen"
            combined.contains("maintenance") || combined.contains("facility") -> "Maintenance"
            else -> ""
        }
    }

    private fun isValidCandidate(raw: String?): Boolean {
        val clean = raw?.replace(Regex("\\s+"), " ")?.trim().orEmpty()
        if (clean.length < 2) return false
        if (clean.lowercase() in INVALID_NAMES) return false
        if (BUS_REGEX.containsMatchIn(clean)) return false
        return true
    }

    fun buildHistory(
        reports: List<ComplianceReport>,
        operationScope: String
    ): List<NameSuggestion> {
        val scope = operationScope.trim().lowercase()
        if (scope.isEmpty() || reports.isEmpty()) return emptyList()

        val buckets = LinkedHashMap<String, NameSuggestion>()
        for (r in reports) {
            if (!r.division.lowercase().startsWith("operat")) continue
            val detected = detectSubdivision(r).lowercase()
            val matches = if (scope == "hostel/kitchen" || scope == "hostel / kitchen") {
                detected == "hostel / kitchen"
            } else {
                detected == scope
            }
            if (!matches) continue

            val rawName = if (scope == "transport") {
                r.staffName?.takeIf { isValidCandidate(it) } ?: r.assignedLocation
            } else {
                r.staffName?.takeIf { isValidCandidate(it) } ?: r.assignedLocation
            }
            if (!isValidCandidate(rawName)) continue

            val display = rawName!!.replace(Regex("\\s+"), " ").trim()
            val key = display.lowercase()
            val dt = r.incidentDate.ifBlank { "" }

            val existing = buckets[key]
            if (existing != null) {
                val newer = dt > existing.lastDate
                buckets[key] = NameSuggestion(
                    name = if (newer) display else existing.name,
                    count = existing.count + 1,
                    lastDate = if (newer) dt else existing.lastDate
                )
            } else {
                buckets[key] = NameSuggestion(name = display, count = 1, lastDate = dt)
            }
        }

        return buckets.values.sortedWith(
            compareByDescending<NameSuggestion> { it.count }
                .thenByDescending { it.lastDate }
        )
    }

    fun suggest(
        history: List<NameSuggestion>,
        query: String,
        limit: Int = 6
    ): List<NameSuggestion> {
        if (history.isEmpty()) return emptyList()
        val q = normalize(query)
        if (q.isEmpty()) return history.take(limit)

        val maxCount = history.maxOfOrNull { it.count }?.coerceAtLeast(1) ?: 1
        val threshold = if (q.length <= 2) 0.30 else 0.34

        return history
            .map { item ->
                val sim = similarityScore(q, item.name)
                val freqBoost = (item.count.toDouble() / maxCount) * 0.06
                Triple(item, sim, sim + freqBoost)
            }
            .filter { it.second >= threshold }
            .sortedWith(
                compareByDescending<Triple<NameSuggestion, Double, Double>> { it.third }
                    .thenByDescending { it.first.count }
            )
            .take(limit)
            .map { it.first }
    }
}
