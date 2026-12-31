package com.multiai.browser.scraper

import com.multiai.browser.data.settings.ExtractionMode

/**
 * r315: which route a save takes, decided in one place.
 *
 * The setting used to be descriptive rather than decisive. Both modes tried the page's data layer first, so
 * a mode that says "manual scrolling" still read the provider's own data, and ENDPOINT_ONLY stopped with a
 * refusal when no provider read answered, so a mode that says "instant provider endpoint" saved nothing on a
 * provider without one. Either way the mode could not be checked from the file it produced.
 *
 * - **ENDPOINT_ONLY** reads the provider's own data first and, when nothing answers, continues with the
 *   scroll capture. A provider with no endpoint path still saves a conversation, by scrolling.
 * - **MANUAL_SCROLL** never touches the endpoint tier. The page's data layer is not read at all, so the file
 *   cannot have come from a route the setting says is off.
 *
 * [Plan.captureMode] is written into the saved file's header, so which route produced an artefact is a fact
 * about the artefact rather than something the user has to remember.
 */
object CaptureRoute {

    /** The four strings that reach a saved file's header. Public so tests assert the file, not a literal. */
    const val MODE_PAGE_DATA = "endpoint_only (page data layer)"
    const val MODE_SESSION_API = "endpoint_only (session api)"
    const val MODE_ENDPOINT_FELL_BACK = "endpoint_only (fell back to scroll)"
    const val MODE_MANUAL_SCROLL = "manual_scroll"

    data class Plan(
        /** Whether the endpoint tiers (the page data layer, then the provider's own API) are attempted. */
        val endpointFirst: Boolean,
        /** What the scroll capture writes into its file when this mode is the one that runs it. */
        val captureMode: String
    )

    /**
     * r384: the setting's own name, apart from the route.
     *
     * [Plan.captureMode] describes the *route* - it says "fell back to scroll" even on a press that never fell back
     * anywhere, because it is what the scroll capture would write into a file's header. The ledger needs the other
     * fact: which mode the app was in when the person pressed. Folding the two together would make the record of a
     * successful endpoint read claim a fallback.
     */
    fun modeName(mode: ExtractionMode): String = when (mode) {
        ExtractionMode.ENDPOINT_ONLY -> "endpoint_only"
        ExtractionMode.MANUAL_SCROLL -> "manual_scroll"
    }

    fun plan(mode: ExtractionMode): Plan = when (mode) {
        ExtractionMode.ENDPOINT_ONLY ->
            Plan(endpointFirst = true, captureMode = MODE_ENDPOINT_FELL_BACK)
        ExtractionMode.MANUAL_SCROLL ->
            Plan(endpointFirst = false, captureMode = MODE_MANUAL_SCROLL)
    }
}
