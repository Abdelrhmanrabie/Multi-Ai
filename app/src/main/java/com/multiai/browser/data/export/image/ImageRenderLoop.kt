package com.multiai.browser.data.export.image

/**
 * r348: draw one part, write it, free it, and only then draw the next.
 *
 * r347 held every part's bitmap in a list until the export finished. At 1080 px wide and the 14 814 px cap a
 * part is about 16 million pixels of ARGB_8888 - about 64 MB - so a conversation that became five images needed
 * five of those at once, and on a phone that is the difference between an export and an out-of-memory crash.
 *
 * This is the order the export now runs in, kept here rather than inlined in the view model so the order is a
 * thing that can be read and tested: draw, hand over, release, and only then the next draw. [release] runs even
 * when [emit] throws, because a half-written part must not cost the next one its memory.
 *
 * It is generic on purpose: the rule is about the order of three steps, not about Android, so a test can pass
 * plain objects and watch the sequence.
 */
object ImageRenderLoop {

    /**
     * Run [draw] and [emit] once per part, releasing each part before the next one is drawn.
     *
     * @param count how many parts the plan holds.
     * @param draw builds one part; called with the index it will be emitted under.
     * @param emit writes or shares one part; called after it is drawn and before it is released.
     * @param release frees the part; always called, including when [emit] throws.
     */
    fun <T> run(
        count: Int,
        draw: (Int) -> T,
        emit: (Int, T) -> Unit,
        release: (T) -> Unit
    ) {
        for (index in 0 until count) {
            val part = draw(index)
            try {
                emit(index, part)
            } finally {
                release(part)
            }
        }
    }
}
