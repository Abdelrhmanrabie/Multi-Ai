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
    fun recordSuccess(baseUrl: String) {
        val key = normalize(baseUrl)
        if (key.isBlank()) return
        synchronized(lock) {
            val current = read()
            val remaining = current.filterNot { it.baseUrl == key }
            if (remaining.size != current.size) write(remaining)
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
        val state: String?
    ) {
        val ready: Boolean get() = state == null
    }

    /**
     * The list the settings screen shows: the chain in the order it will actually be walked, numbered, with each
     * provider's state beside it.
     *
     * r163: r160 made the walk respect the record and r158-r162 made the record honest, but the screen still
     * showed the providers in configuration order with no numbers — so a user could not see which one would be
     * tried first, which is the question the screen exists to answer.
     */
    fun statusRows(chain: List<ProviderEndpoint>, nowEpochMs: Long = System.currentTimeMillis()): List<StatusRow> =
        order(chain, nowEpochMs).mapIndexed { index, endpoint ->
            StatusRow(
                position = index + 1,
                label = endpoint.label,
                baseUrl = endpoint.baseUrl,
                state = describe(stateOf(endpoint.baseUrl, nowEpochMs), nowEpochMs)
            )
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
        if (resting.isEmpty()) return chain
        val (ready, later) = chain.partition { normalize(it.baseUrl) !in resting }
        return ready + later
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
