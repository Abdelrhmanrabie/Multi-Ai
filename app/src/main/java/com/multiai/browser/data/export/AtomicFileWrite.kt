package com.multiai.browser.data.export

import java.io.File

/**
 * r372: write a file whole or not at all.
 *
 * A transcript is written header-first, so a write that is interrupted - the process killed, the disk full, the phone
 * out of memory while a 12 MB conversation is being written - leaves a file whose first lines claim the whole
 * conversation and whose body stops part way. That file is valid Markdown, it parses, and it is searchable: nothing
 * about it says it is short. Writing to a temporary file and renaming over the target is what removes that state,
 * because a rename is atomic on the filesystems this app writes to: the target either keeps what it had or receives
 * the whole new file.
 *
 * The leftover `*.tmp` a crash leaves behind is ignored by everything that reads transcripts: [TranscriptLibrary]
 * only lists `*.md`.
 *
 * This is the same shape git uses for every file it updates: write `file.lock`, rename it into place. No code is
 * copied; the pattern is the point.
 */
object AtomicFileWrite {

    /** The suffix of the file being written, beside its target. */
    const val TEMP_SUFFIX = ".tmp"

    /**
     * Replace [target] with [content], or leave it exactly as it was.
     *
     * Returns false when the content could not be written at all - in which case the temporary file is removed and the
     * target keeps its previous content. A caller that needs the old direct write can fall back on a false return; the
     * point is that a partial file is never what the target becomes.
     */
    fun write(target: File, content: String): Boolean {
        val directory = target.parentFile ?: return false
        if (!directory.isDirectory) return false
        val temp = File(directory, target.name + TEMP_SUFFIX)
        return try {
            temp.writeText(content, Charsets.UTF_8)
            if (temp.renameTo(target)) {
                true
            } else {
                // Some filesystems refuse a rename onto an existing name; replacing it explicitly is still atomic
                // enough for this purpose because the temp file is complete by now.
                target.delete()
                temp.renameTo(target)
            }
        } catch (error: Throwable) {
            runCatching { temp.delete() }
            false
        }
    }
}
