package com.multiai.browser.data.settings

import java.io.File

/**
 * What the app has learned about each provider by being refused by it.
 *
 * r158: r157 made a request walk a chain of providers, and threw away the one thing the walk learned — that this
 * provider is out of quota, or asked to slow down, and until when. That knowledge is what a user needs before
 * choosing a provider, and it is the difference between "it failed" and "Groq's free quota resets in 40 minutes".
 *
 * Stored as one tab-separated line per provider in a small file next to the settings, so it survives the process
 * being killed. A null file keeps it in memory, which is what the tests use.
 */
class ProviderCooldowns(private val file: File? = null) {

    data class Cooldown(
        /** The base URL, trimmed and without a trailing slash: the identity a chain entry and a refusal share. */
        val baseUrl: String,
        /** The status that caused it: 402 or 403 for an exhausted quota, 429 for "slow down". */
        val status: Int,
        val atEpochMs: Long,
        /** How long the provider said to wait, when it said. */
        val retryAfterMs: Long?
    ) {
        /** When this cooldown stops mattering, or null when the provider gave no end. */
        val untilEpochMs: Long?
            get() = retryAfterMs?.let { atEpochMs + it }
    }

    private val lock = Any()

    /** The last provider that answered, normalized. Cached; read from the sidecar file on first use. */
    private var lastGood: String? = null

    /**
     * r184: when that answer happened, or null when the file predates this round.
     *
     * Without it the screen said "answered last" for a success from three weeks ago, which reads as a provider
     * that is working now. On a free tier the difference matters: a success from yesterday says the quota has
     * probably reset since, and a success from a minute ago says do not touch anything.
     */
    private var lastGoodAt: Long? = null

    /** Whether the sidecar has been read yet: null key is a real answer ("nothing has succeeded"), not "unread". */
    private var lastGoodRead = false

    fun record(baseUrl: String, status: Int, retryAfterMs: Long?, atEpochMs: Long = System.currentTimeMillis()) {
        val key = normalize(baseUrl)
        if (key.isBlank()) return
        synchronized(lock) {
            val current = read()
            val updated = current.filterNot { it.baseUrl == key } +
                Cooldown(key, status, atEpochMs, retryAfterMs)
            write(updated)
        }
    }

    /**
     * A provider that answered is not resting, so its record goes.
     *
     * r159: a 402 with no Retry-After is kept until it is replaced — the honest reading of "finished" — but that
     * made the status screen permanent: once a provider reported an exhausted quota it said "out of quota" for
     * ever, even after the same provider had answered a request. The record has two sources of truth and only one
     * of them was being written.
     */
    fun recordSuccess(baseUrl: String, atEpochMs: Long = System.currentTimeMillis()) {
        val key = normalize(baseUrl)
        if (key.isBlank()) return
        synchronized(lock) {
            val current = read()
            val remaining = current.filterNot { it.baseUrl == key }
            if (remaining.size != current.size) write(remaining)
            // r182: remember who answered, so the next request starts there. r184: and when, so the status screen
            // can say how fresh that is.
            lastGoodRead = true
            lastGood = key
            lastGoodAt = atEpochMs
            persistLastGood()
        }
    }

    /**
     * r182: the provider that answered the last request, if any.
     *
     * `order` already demotes a provider that refused; without this the walk still started at the top of the
     * configuration every time, so a user whose second provider is the one that works paid for the first one's
     * refusal on every single request. On a free tier that refusal is a wasted round trip at best and a quota
     * spent learning nothing at worst.
     */
    fun lastGoodKey(): String? = synchronized(lock) {
        ensureLastGoodRead()
        lastGood
    }

    /** r184: when the provider in [lastGoodKey] answered, when the record says. */
    fun lastGoodAtEpochMs(): Long? = synchronized(lock) {
        ensureLastGoodRead()
        lastGoodAt
    }

    private fun ensureLastGoodRead() {
        if (lastGoodRead) return
        lastGoodRead = true
        val record = readLastGood() ?: return
        lastGood = record.first
        lastGoodAt = record.second
    }

    private fun lastGoodFile(): File? = file?.let { File(it.parentFile, it.name + ".lastgood") }

    /** The sidecar as (key, when). A file written before r184 holds only the key, so the time comes back null. */
    private fun readLastGood(): Pair<String, Long?>? {
        val target = lastGoodFile() ?: return null
        val text = runCatching {
            target.takeIf { it.exists() }?.readText()?.trim()?.ifBlank { null }
        }.getOrNull() ?: return null
        val fields = text.split('\t')
        val key = fields.firstOrNull()?.trim()?.ifBlank { null } ?: return null
        return key to fields.getOrNull(1)?.trim()?.toLongOrNull()
    }

    private fun persistLastGood() {
        val target = lastGoodFile() ?: return
        runCatching {
            target.parentFile?.mkdirs()
            target.writeText(listOfNotNull(lastGood, lastGoodAt?.toString()).joinToString("\t"))
        }
    }

    /** Everything known, newest first, with the entries that have expired dropped. */
    fun snapshot(nowEpochMs: Long = System.currentTimeMillis()): List<Cooldown> {
        synchronized(lock) {
            val live = read().filter { entry ->
                val until = entry.untilEpochMs ?: return@filter true
                until > nowEpochMs
            }
            // Expired entries are removed rather than merely hidden, so the file does not grow with history
            // nobody asked for.
            if (live.size != read().size) write(live)
            return live.sortedByDescending { it.atEpochMs }
        }
    }

    fun stateOf(baseUrl: String, nowEpochMs: Long = System.currentTimeMillis()): Cooldown? {
        val key = normalize(baseUrl)
        return snapshot(nowEpochMs).firstOrNull { it.baseUrl == key }
    }

    fun clear() {
        synchronized(lock) { write(emptyList()) }
    }

    /**
     * r186: forget one provider's refusal, because the user says it is back.
     *
     * A 402 with no `Retry-After` is kept until something replaces it (r159), which is the honest reading of "the
     * quota is finished" — but the user often knows more than the status does: a free tier that resets at a fixed
     * hour, a key that was just topped up, a rate limit that was about the last minute and not this one. Until now
     * the only way to clear a record was to delete every provider's, which throws away knowledge to fix one row.
     *
     * Returns whether anything was removed, so the caller can tell a no-op from a change.
     */
    fun clearFor(baseUrl: String): Boolean {
        val key = normalize(baseUrl)
        if (key.isBlank()) return false
        synchronized(lock) {
            val current = read()
            val remaining = current.filterNot { it.baseUrl == key }
            if (remaining.size == current.size) return false
            write(remaining)
            return true
        }
    }

    /** What to show a person: nothing when the provider is fine, otherwise what happened and until when. */
    fun describe(cooldown: Cooldown?, nowEpochMs: Long = System.currentTimeMillis()): String? {
        if (cooldown == null) return null
        val until = cooldown.untilEpochMs
        val reason = when (cooldown.status) {
            402, 403 -> "out of quota"
            429 -> "rate limited"
            else -> "refused (HTTP ${cooldown.status})"
        }
        if (until == null) return reason
        val minutes = ((until - nowEpochMs) / 60_000L).coerceAtLeast(0L)
        return if (minutes >= 1) "$reason · again in about $minutes min" else "$reason · again in under a minute"
    }

    /** One line of the provider status list: who it is, whether it is resting, and where it sits in the walk. */
    data class StatusRow(
        val position: Int,
        val label: String,
        val baseUrl: String,
        val state: String?,
        /**
         * r183: this is the provider that answered the last request, which is why it is first in the walk.
         *
         * The list has been numbered in walk order since r163 and reordered by r182's sticky success, so the top
         * row was the one that worked without the screen ever saying so — the order looked arbitrary. A reason
         * beside the fact is the difference between "why is this one first" and knowing.
         */
        val lastGood: Boolean = false,
        /** r184: when that success happened, when the record says. Null on an older sidecar. */
        val lastGoodAtEpochMs: Long? = null
    ) {
        val ready: Boolean get() = state == null

        /**
         * r184: what the state column says for a provider that answered last, with how long ago.
         *
         * Null when this is not that provider, so the caller falls back to its own "ready".
         */
        fun lastGoodLabel(nowEpochMs: Long): String? {
            if (!lastGood) return null
            val at = lastGoodAtEpochMs ?: return "answered last"
            val minutes = ((nowEpochMs - at) / 60_000L).coerceAtLeast(0L)
            return when {
                minutes < 1 -> "answered last · just now"
                minutes < 60 -> "answered last · $minutes min ago"
                else -> "answered last · ${minutes / 60} h ago"
            }
        }
    }

    /**
     * The list the settings screen shows: the chain in the order it will actually be walked, numbered, with each
     * provider's state beside it.
     *
     * r163: r160 made the walk respect the record and r158-r162 made the record honest, but the screen still
     * showed the providers in configuration order with no numbers — so a user could not see which one would be
     * tried first, which is the question the screen exists to answer.
     */
    fun statusRows(chain: List<ProviderEndpoint>, nowEpochMs: Long = System.currentTimeMillis()): List<StatusRow> {
        // Read once, not once per row: the walk order and the marker must come from the same answer, or a row
        // could be first for one reason and labelled with another.
        val good = lastGoodKey()
        val goodAt = lastGoodAtEpochMs()
        return order(chain, nowEpochMs).mapIndexed { index, endpoint ->
            StatusRow(
                position = index + 1,
                label = endpoint.label,
                baseUrl = endpoint.baseUrl,
                state = describe(stateOf(endpoint.baseUrl, nowEpochMs), nowEpochMs),
                lastGood = good != null && normalize(endpoint.baseUrl) == good,
                lastGoodAtEpochMs = goodAt
            )
        }
    }

    /**
     * The chain with the providers that are resting moved to the end.
     *
     * r160: r158 recorded refusals and r159 cleared them, and nothing read the record — a provider known to be
     * out of quota was still the first one tried on every request, paying a round trip (and, on a provider that
     * reports 429 without a park, another request) to learn what the file already said.
     *
     * Moved, not dropped: if every provider is resting the order is unchanged and the request is still tried,
     * because a record is evidence about the last attempt, not a promise about the next one. A chain that
     * refused to try anything because of a stale line in a file would be worse than a wasted round trip.
     */
    fun order(chain: List<ProviderEndpoint>, nowEpochMs: Long = System.currentTimeMillis()): List<ProviderEndpoint> {
        if (chain.size < 2) return chain
        val resting = snapshot(nowEpochMs).map { it.baseUrl }.toSet()
        val (ready, later) = if (resting.isEmpty()) {
            chain to emptyList<ProviderEndpoint>()
        } else {
            chain.partition { normalize(it.baseUrl) !in resting }
        }
        // r182: the provider that answered last goes first among the ready ones. A resting provider is never
        // promoted, however recently it worked: the cooldown is the newer fact.
        val good = lastGoodKey()
        val promoted = if (good == null) ready else {
            val hit = ready.firstOrNull { normalize(it.baseUrl) == good }
            if (hit == null) ready else listOf(hit) + ready.filterNot { it === hit }
        }
        return promoted + later
    }

    private fun normalize(baseUrl: String) = baseUrl.trim().trimEnd('/')

    private fun read(): List<Cooldown> {
        val target = file ?: return memory.toList()
        if (!target.exists()) return emptyList()
        return runCatching {
            target.readLines().mapNotNull { line ->
                val parts = line.split('\t')
                if (parts.size < 4) return@mapNotNull null
                val status = parts[1].toIntOrNull() ?: return@mapNotNull null
                val at = parts[2].toLongOrNull() ?: return@mapNotNull null
                Cooldown(parts[0], status, at, parts[3].toLongOrNull())
            }
        }.getOrDefault(emptyList())
    }

    private fun write(entries: List<Cooldown>) {
        val target = file
        if (target == null) {
            memory = entries
            return
        }
        runCatching {
            target.parentFile?.mkdirs()
            target.writeText(
                entries.joinToString("\n") { entry ->
                    listOf(
                        entry.baseUrl,
                        entry.status.toString(),
                        entry.atEpochMs.toString(),
                        entry.retryAfterMs?.toString() ?: ""
                    ).joinToString("\t")
                }
            )
        }
    }

    private var memory: List<Cooldown> = emptyList()
}
