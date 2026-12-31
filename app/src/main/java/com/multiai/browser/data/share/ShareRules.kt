package com.multiai.browser.data.share

import java.security.MessageDigest

/**
 * r355: sharing one conversation as a public link - prepared, and deliberately not sent anywhere.
 *
 * The shape follows ChatHub's share flow (commit `852efba00ca7f2888093510b3add33f3ee01dc9b`, GPL-3.0):
 * `src/app/components/Share/ShareGPTView.tsx:34-40` prints, before anything happens, a sentence naming the host
 * and that the result is **public** - "This will upload this conversation to sharegpt.com and generate a link to
 * share publicly" - and the upload runs only when the person presses Share (`:24-32`); the request itself is one
 * POST to one endpoint (`src/app/components/Share/sharegpt.ts:66-73`) and the link is built from the id it
 * returns. **Pattern and shape adopted, no code copied.** What ChatHub has and this app does not: a destination.
 *
 * That is this round's real question, and it is not mine to answer. **This app has no upload destination today** -
 * `grep -rn setRequestMethod app/src/main/java` returns only the remote-catalogue fetcher added in r352, and there
 * is no POST anywhere else. So everything up to the network call is here, the destination is [ShareDestination.NONE],
 * and the gate refuses to send with a sentence that says exactly that. Choosing the host is the user's decision.
 *
 * What a host must be able to promise, because the person is told it before they tap: a link that can be **revoked**
 * or that **expires**. ChatHub's own flow has neither - nothing in `sharegpt.ts` deletes or expires anything - so
 * a link made there is permanent and public. This build says the same thing about its own state rather than
 * implying otherwise: with no host, there is nothing to revoke because nothing left the device.
 */
data class ShareDestination(
    val name: String,
    /** The shape of the link the host returns, or null when the host returns nothing (no host chosen). */
    val linkTemplate: String?
) {
    val configured: Boolean get() = linkTemplate != null

    companion object {
        /** No host has been chosen. The gate refuses, and the sentence says why. */
        val NONE = ShareDestination(name = "no host chosen", linkTemplate = null)
    }
}

/**
 * Exactly what would leave the device, and nothing else: one conversation's text, where it came from, and how
 * much of it there is. The counts are computed from the text itself, so the confirm cannot drift from the payload.
 */
data class ShareDocument(
    val title: String,
    val providerLabel: String,
    val sourceUrl: String,
    val text: String,
    val characters: Int,
    val bytes: Int,
    /** SHA-256 of [text], the identity a second upload is refused by. */
    val fingerprint: String
) {
    companion object {
        fun of(title: String, providerLabel: String, sourceUrl: String, text: String): ShareDocument =
            ShareDocument(
                title = title,
                providerLabel = providerLabel,
                sourceUrl = sourceUrl,
                text = text,
                characters = text.length,
                bytes = text.toByteArray(Charsets.UTF_8).size,
                fingerprint = sha256(text)
            )

        fun sha256(text: String): String {
            val digest = MessageDigest.getInstance("SHA-256")
            val hash = digest.digest(text.toByteArray(Charsets.UTF_8))
            // `%02x` on a Byte prints the signed value ("ffffff80"), so the byte is widened and masked first:
            // a SHA-256 hex digest is 64 characters and every test of it assumes that.
            return hash.joinToString("") { byte -> "%02x".format(byte.toInt() and 0xff) }
        }
    }
}

sealed interface ShareGateResult {
    object Allowed : ShareGateResult
    data class Refused(val reason: String) : ShareGateResult
}

object ShareRules {

    /** What the confirm says when there is no host: the truth, in one sentence. */
    const val NO_HOST_SENTENCE =
        "This build has no share host, so nothing will be uploaded and no link can be made."

    /**
     * The confirm, in plain words: which conversation, how much of it, and where it goes.
     *
     * The title is quoted, the provider and the counts are stated, and the destination is named with the word
     * public - because that is the fact a person has to understand before they tap.
     */
    fun confirmSentence(document: ShareDocument, destination: ShareDestination): String {
        val where = if (destination.configured) {
            "It will be uploaded to " + destination.name + " and the link will be public: anyone who has it can " +
                "read the whole conversation."
        } else {
            NO_HOST_SENTENCE
        }
        return "Share \"" + document.title + "\" from " + document.providerLabel + "? " +
            "This sends the conversation's text as it stands: " + document.characters + " characters, " +
            document.bytes + " bytes. " + where
    }

    /**
     * Whether an upload may happen now.
     *
     * Four refusals, in this order, because each one is a different promise: sharing is off by default; there is
     * nowhere to send it; the confirm has not been answered yes; and the same conversation has already been shared.
     * A refused gate never uploads anything.
     */
    fun gate(
        shareEnabled: Boolean,
        confirmed: Boolean,
        document: ShareDocument,
        destination: ShareDestination,
        alreadySharedAtMs: Long?
    ): ShareGateResult {
        if (!shareEnabled) {
            return ShareGateResult.Refused("Sharing is off. Turn it on in Settings before sharing a conversation.")
        }
        if (!destination.configured) {
            return ShareGateResult.Refused(NO_HOST_SENTENCE)
        }
        if (!confirmed) {
            return ShareGateResult.Refused("Nothing is uploaded until you answer the confirm with yes.")
        }
        if (alreadySharedAtMs != null) {
            return ShareGateResult.Refused(
                "This conversation was already shared on " + dateLabel(alreadySharedAtMs) +
                    ", and sharing it again would make a second public copy."
            )
        }
        return ShareGateResult.Allowed
    }

    /** The link the person is shown, from the host's own template. Never invented: no host, no link. */
    fun linkFor(destination: ShareDestination, id: String): String? =
        destination.linkTemplate?.replace("{id}", id)

    fun dateLabel(epochMs: Long): String =
        java.text.SimpleDateFormat("d MMM yyyy", java.util.Locale.US).format(java.util.Date(epochMs))
}

/**
 * The upload, as one call. There is exactly one implementation in this build - [NoShareHost] - and it refuses,
 * because no host has been chosen. When one is chosen, this is the interface it implements and nothing else in
 * the feature changes.
 */
interface ShareUploader {
    suspend fun upload(document: ShareDocument, destination: ShareDestination): Result<String>
}

object NoShareHost : ShareUploader {
    override suspend fun upload(document: ShareDocument, destination: ShareDestination): Result<String> =
        Result.failure(IllegalStateException(ShareRules.NO_HOST_SENTENCE))
}
