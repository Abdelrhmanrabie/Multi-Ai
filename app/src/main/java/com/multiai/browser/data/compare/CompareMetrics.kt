package com.multiai.browser.data.compare

/**
 * Pure Kotlin response metrics & diff summary between two compared model answers (ChatHub / Arena style).
 */
data class SideStats(
    val chars: Int,
    val words: Int,
    val lines: Int,
    val codeBlocks: Int,
    val listItems: Int
)

data class CompareDiffSummary(
    val left: SideStats,
    val right: SideStats,
    val overlapPercent: Int,
    val fasterSide: String?,
    val fasterMarginMs: Long,
    val leftUniqueTerms: List<String> = emptyList(),
    val rightUniqueTerms: List<String> = emptyList()
)

object CompareMetrics {

    private val FENCE_OPEN = Regex("(?m)^```")
    private val LIST_LINE = Regex("(?m)^\\s*(?:[-*+]|\\d+[.)])\\s+")
    private val WORD_REGEX = Regex("[\\p{L}\\p{N}_]{2,}")
    private val STOP_WORDS = setOf(
        "the", "and", "for", "that", "this", "with", "from", "are", "was", "have", "not",
        "but", "you", "your", "can", "use", "into", "when", "more", "will", "about", "they",
        "which", "their", "then", "than", "also", "been", "such", "only", "most", "some",
        "من", "في", "على", "إلى", "عن", "مع", "هذا", "هذه", "التي", "الذي", "كان", "يكون",
        "أن", "إن", "لا", "ما", "أو", "ثم", "قد", "كما", "هو", "هي"
    )

    fun statsFor(text: String): SideStats {
        val clean = text.trim()
        if (clean.isEmpty()) return SideStats(0, 0, 0, 0, 0)
        val words = clean.split(Regex("\\s+")).count { it.isNotBlank() }
        val lines = clean.lines().size
        val fenceCount = FENCE_OPEN.findAll(clean).count() / 2
        val listItems = LIST_LINE.findAll(clean).count()
        return SideStats(
            chars = clean.length,
            words = words,
            lines = lines,
            codeBlocks = fenceCount,
            listItems = listItems
        )
    }

    fun wordSet(text: String): Set<String> =
        WORD_REGEX.findAll(text.lowercase()).map { it.value }.toSet()

    fun summarize(session: CompareSession): CompareDiffSummary? {
        if (session.left.status != CompareSideStatus.ANSWERED ||
            session.right.status != CompareSideStatus.ANSWERED
        ) {
            return null
        }
        val leftStats = statsFor(session.left.answer)
        val rightStats = statsFor(session.right.answer)
        val leftWords = wordSet(session.left.answer)
        val rightWords = wordSet(session.right.answer)
        val union = (leftWords + rightWords).size
        val overlapPercent = if (union == 0) {
            0
        } else {
            ((leftWords intersect rightWords).size * 100) / union
        }
        val lMs = session.left.latencyMs
        val rMs = session.right.latencyMs
        val (fasterSide, margin) = when {
            lMs > 0 && rMs > 0 && lMs < rMs -> session.left.providerLabel to (rMs - lMs)
            lMs > 0 && rMs > 0 && rMs < lMs -> session.right.providerLabel to (lMs - rMs)
            else -> null to 0L
        }
        val leftUnique = extractTopUniqueTerms(session.left.answer, rightWords)
        val rightUnique = extractTopUniqueTerms(session.right.answer, leftWords)
        return CompareDiffSummary(
            left = leftStats,
            right = rightStats,
            overlapPercent = overlapPercent,
            fasterSide = fasterSide,
            fasterMarginMs = margin,
            leftUniqueTerms = leftUnique,
            rightUniqueTerms = rightUnique
        )
    }

    private fun extractTopUniqueTerms(text: String, otherWords: Set<String>, limit: Int = 5): List<String> {
        val counts = LinkedHashMap<String, Int>()
        for (match in WORD_REGEX.findAll(text.lowercase())) {
            val word = match.value
            if (word.length < 3 || word in STOP_WORDS || word in otherWords) continue
            counts[word] = (counts[word] ?: 0) + 1
        }
        return counts.entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenByDescending { it.key.length })
            .take(limit)
            .map { it.key }
    }
}
