package com.multiai.browser.webview

/**
 * r394: what "desktop site" actually needs on a phone.
 *
 * The toggle used to change the user agent and stop there. That is half the job: almost every site this app
 * opens is responsive, and a responsive page lays itself out from the layout viewport, not from the user agent.
 * A page with `<meta name="viewport" content="width=device-width">` lays out at the phone's width whatever the
 * agent string says, so the desktop user agent produced a mobile page with a desktop agent - which is exactly
 * what he saw: "it does not turn into a real desktop page, it stays as it is".
 *
 * Chrome's own "Desktop site" does two things: it changes the agent and it forces a wide layout viewport. This
 * is the second half. The script runs at document start (see [DocumentStartInjection]), before the page's own
 * scripts have measured anything, sets a viewport of [WIDTH] CSS pixels, and keeps it set - a single-page app
 * that rewrites its viewport meta on a route change would otherwise put the phone layout back mid-session.
 *
 * Deliberately pure Kotlin with no Android imports: the script, the probe and the verdict are the parts worth
 * testing, and they can be tested here without a device.
 */
object DesktopViewport {

    /** The layout width a desktop page is laid out at. Chrome's own desktop emulation uses 980 by default; a
     *  modern desktop window is wider, and every provider page this app opens is built for one. */
    const val WIDTH = 1280

    /** Under this width the page is laid out for a phone, whatever the agent string says. */
    const val DESKTOP_MIN_WIDTH = 900

    /** The global the script leaves behind, so the probe can tell "ran" from "did not run". */
    const val MARKER = "__multiaiDesktopViewport"

    /**
     * The override. Runs at document start on every navigation of an allowed origin.
     *
     * The observer watches child additions only, never attributes, so the rewrite cannot re-trigger itself: the
     * only mutation it causes is an attribute change, which it does not observe.
     */
    fun script(width: Int = WIDTH): String = """
        (function () {
          try {
            if (window.$MARKER) { return; }
            var W = $width;
            function force() {
              try {
                var root = document.head || document.documentElement;
                if (!root) { return; }
                var metas = document.querySelectorAll('meta[name="viewport"]');
                if (!metas.length) {
                  var meta = document.createElement('meta');
                  meta.setAttribute('name', 'viewport');
                  meta.setAttribute('content', 'width=' + W);
                  root.appendChild(meta);
                  return;
                }
                for (var i = 0; i < metas.length; i++) {
                  if (metas[i].getAttribute('content') !== 'width=' + W) {
                    metas[i].setAttribute('content', 'width=' + W);
                  }
                }
              } catch (e) { }
            }
            force();
            window.$MARKER = true;
            try {
              new MutationObserver(force).observe(document.documentElement, { childList: true, subtree: true });
            } catch (e) { }
          } catch (e) { }
        })();
    """.trimIndent()

    /**
     * Reads back what actually happened: did the script run, and how wide did the page lay out.
     *
     * `innerWidth` is the layout viewport in CSS pixels, which is the thing the complaint was about. It is the
     * page's own answer, not ours, so a page that refuses the override cannot be reported as desktop.
     */
    fun probeScript(): String = """
        (function () {
          try {
            var meta = document.querySelector('meta[name="viewport"]');
            return JSON.stringify({
              forced: !!window.$MARKER,
              width: Math.round(window.innerWidth || 0),
              meta: meta ? String(meta.getAttribute('content') || '') : ''
            });
          } catch (e) {
            return JSON.stringify({ forced: false, width: 0, meta: '' });
          }
        })();
    """.trimIndent()

    /** What the page says about itself after the override had its chance. */
    sealed class Verdict {
        /** The override ran and the page is laid out at a desktop width. */
        data class Desktop(val width: Int) : Verdict()

        /** The override ran, or did not, and the page is still a phone layout. */
        data class StillMobile(val width: Int, val overrideRan: Boolean) : Verdict()

        /** The page could not be asked: it was gone, or the answer was not readable. */
        data class Unknown(val reason: String) : Verdict()
    }

    /**
     * Parses the probe's JSON without pulling Android's JSONObject into a pure object.
     *
     * The payload is three fixed fields written by [probeScript], so two anchored reads are enough, and a
     * payload that does not match is [Verdict.Unknown] rather than a guess.
     */
    fun verdictFrom(raw: String?): Verdict {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return Verdict.Unknown("the page gave no answer")
        val width = Regex("\"width\"\\s*:\\s*(\\d+)").find(text)?.groupValues?.get(1)?.toIntOrNull()
            ?: return Verdict.Unknown("the answer had no width")
        val forced = Regex("\"forced\"\\s*:\\s*(true|false)").find(text)?.groupValues?.get(1) == "true"
        return if (width >= DESKTOP_MIN_WIDTH) {
            Verdict.Desktop(width)
        } else {
            Verdict.StillMobile(width, overrideRan = forced)
        }
    }

    /**
     * The sentence the person sees when the toggle could not do what it says.
     *
     * Desktop mode that leaves a phone layout is not desktop mode, and saying "Desktop enabled" over it is the
     * kind of claim this app has spent several rounds removing.
     */
    fun honestNote(verdict: Verdict): String? = when (verdict) {
        is Verdict.Desktop -> null
        is Verdict.StillMobile -> if (verdict.overrideRan) {
            "this page kept its own phone layout (" + verdict.width + "px), so it still looks mobile"
        } else {
            "this page could not be given a desktop layout, so it still looks mobile"
        }
        is Verdict.Unknown -> "the page could not be checked, so it may still look mobile"
    }
}
