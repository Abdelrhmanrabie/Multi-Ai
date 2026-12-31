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
    val fasterMarginMs: Long
)

object CompareMetrics {

    private val FENCE_OPEN = Regex("(?m)^```")
    private val LIST_LINE = Regex("(?m)^\\s*(?:[-*+]|\\d+[.)])\\s+")
    private val WORD_REGEX = Regex("[\\p{L}\\p{N}_]{2,}")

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
        return CompareDiffSummary(
            left = leftStats,
            right = rightStats,
            overlapPercent = overlapPercent,
            fasterSide = fasterSide,
            fasterMarginMs = margin
        )
    }
}
