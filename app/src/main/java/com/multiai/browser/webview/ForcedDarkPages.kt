package com.multiai.browser.webview

/**
 * Dark Reader's core idea, at the size a phone can carry: if a page is still light after the app has asked
 * for dark, invert it — and invert the pictures back.
 *
 * What the app already did was ask. It sets `color-scheme`, adds a `dark` class and a `data-theme` attribute,
 * which is enough for any site that reads those and almost nothing for a site that hardcodes a white
 * background and a black text colour. Those are the majority of the pages a user actually opens, and they were
 * the ones still showing a white sheet in dark mode.
 *
 * Four rules, each of them a failure this would otherwise ship:
 *
 *  - **Only pages the app can prove are light.** The background is measured first and a dark page is left
 *    alone — and if ours was applied before and the site has since gone dark, ours comes off.
 *  - **Pictures are inverted back.** `filter: invert()` on the root turns every photo into a negative. Images,
 *    video, canvas, svg and frames get the same filter applied again, which cancels it.
 *  - **`!important`, or the site wins.** These rules are a stylesheet in a page whose own stylesheet is more
 *    specific than anything a bookmarklet can be; without `!important` most of them do nothing.
 *  - **Nothing throws into the page.** Every step is wrapped: a cross-origin frame or a detached document must
 *    leave the page exactly as it was, not half-styled with a broken script behind it.
 *
 * r390: the first rule used to be weaker than it reads, and it is where the white screen came from. Only
 * `document.body` and `documentElement` were measured, and a page that paints its background on a wrapper
 * element - which is most single-page apps - leaves both of them transparent. "Transparent" was then treated
 * as white (the luminance started at 1.0 and only a parsed colour could lower it), so a page that was actually
 * dark was judged light and inverted, and inverting a dark page is a white one. That is the Duck.ai report.
 *
 * Three things changed, and the third is the one that makes the first two safe:
 *
 *  1. A background that cannot be read is **unknown, not white**. Unknown means the filter does not invert.
 *  2. When html and body are both transparent, the largest visible element that declares a background of its
 *     own is measured instead, so a wrapper-painted page is still decided on evidence.
 *  3. The verdict is **reported to Kotlin** ([BRIDGE_NAME]), and a page the filter cannot prove light is handed
 *     to the WebView's own darkening instead of being left white. So there are two mechanisms, never none, and
 *     neither of them is the user's problem to fix from a menu. [DarkModeStrategy.forPage] is the rule.
 */
object ForcedDarkPages {

    /** The class that switches the filter on. One name, used by the stylesheet and the script alike. */
    const val CLASS = "__multiai_forced_dark"

    /** r190: the window property that holds the one observer for a document. */
    const val OBSERVER_NAME = "__multiAiDarkObserver"

    const val STYLE_ID = "__multiai_forced_dark_style"

    /**
     * r390: the JavaScript interface the verdict travels on.
     *
     * The name is a constant because it is written in two languages: [WebViewPool] registers it on the WebView
     * and the injected script calls it. A rename in one place and not the other would be silent.
     */
    const val BRIDGE_NAME = "__multiaiDarkBridge"

    /**
     * Relative luminance under which a page counts as already dark. `#121212` is about 0.07 and plain white is
     * 1.0, so 0.4 keeps every real dark theme (including the grey ones) and still catches the near-white page
     * that a "subtle" light theme uses.
     */
    const val DARK_LUMINANCE_THRESHOLD = 0.4

    /** How many elements the fallback sample walks before giving up and calling the page unknown. */
    const val SAMPLE_LIMIT = 1500

    /**
     * What the script decided about one page.
     *
     * The first two are pages the filter handled itself; the last two are pages it stepped away from, and they
     * are the ones that need the second mechanism. The strings are what crosses the bridge, so they are the
     * vocabulary [DarkPageVerdict] reads back.
     */
    const val VERDICT_INVERTED = "inverted"
    const val VERDICT_ALREADY_DARK = "already_dark"
    const val VERDICT_UNPROVEN = "unproven"

    /**
     * The stylesheet.
     *
     * `background-color` is set as well as the filter, because a transparent root would otherwise let the
     * WebView's own white through at the edges of a page shorter than the screen.
     */
    fun stylesheet(): String = """
        html.$CLASS { background-color: #121212 !important; filter: invert(1) hue-rotate(180deg) !important; }
        html.$CLASS img, html.$CLASS video, html.$CLASS picture, html.$CLASS canvas,
        html.$CLASS svg, html.$CLASS iframe, html.$CLASS embed, html.$CLASS object,
        html.$CLASS [style*='background-image'] { filter: invert(1) hue-rotate(180deg) !important; }
    """.trimIndent()

    /**
     * Measures the page, applies or removes the filter, and reports the verdict.
     *
     * Runs on every page finish and is safe to run repeatedly: the class check makes the second run a no-op,
     * and the style element is created once by id. That matters because this is injected on `onPageFinished`,
     * on history changes and on a tab being restored — three paths that all end here.
     */
    fun applyScript(): String = """
        (function() {
          var root = document.documentElement;
          if (!root) return;

          // r390: null means "no readable background", which is not the same answer as white.
          function luminanceOf(value) {
            if (!value) return null;
            var match = /rgba?\(([^)]+)\)/.exec(value);
            if (!match) return null;
            var parts = match[1].split(',');
            var r = parseFloat(parts[0]), g = parseFloat(parts[1]), b = parseFloat(parts[2]);
            var a = parts.length > 3 ? parseFloat(parts[3]) : 1;
            if (isNaN(r) || isNaN(g) || isNaN(b)) return null;
            if (!isNaN(a) && a <= 0.05) return null;
            return (0.2126 * r + 0.7152 * g + 0.0722 * b) / 255;
          }
          function backgroundOf(el) {
            try { return getComputedStyle(el).backgroundColor || ''; } catch (_) { return ''; }
          }
          function backgroundImageOf(el) {
            try {
              var value = getComputedStyle(el).backgroundImage || '';
              return (value && value !== 'none') ? value : '';
            } catch (_) { return ''; }
          }

          // The largest visible element that declares a background of its own. This is what a page painted on a
          // wrapper looks like from the outside: html and body are transparent, the wrapper is the page.
          function sample() {
            var body = document.body || root;
            var measured = luminanceOf(backgroundOf(body));
            if (measured !== null) return { luminance: measured, image: backgroundImageOf(body) };
            measured = luminanceOf(backgroundOf(root));
            if (measured !== null) return { luminance: measured, image: backgroundImageOf(root) };
            var best = null;
            var bestArea = 0;
            var all;
            try { all = document.querySelectorAll('body *'); } catch (_) { return null; }
            var limit = Math.min(all.length, $SAMPLE_LIMIT);
            for (var i = 0; i < limit; i++) {
              var el = all[i];
              var value = luminanceOf(backgroundOf(el));
              if (value === null) continue;
              var rect = el.getBoundingClientRect ? el.getBoundingClientRect() : null;
              if (!rect || rect.width < 4 || rect.height < 4) continue;
              var area = rect.width * rect.height;
              if (area > bestArea) { bestArea = area; best = { luminance: value, image: backgroundImageOf(el) }; }
            }
            return best;
          }

          function decide() {
            try {
              if (document.head && !document.getElementById('$STYLE_ID')) {
                var style = document.createElement('style');
                style.id = '$STYLE_ID';
                style.textContent = ${jsString(stylesheet())};
                document.head.appendChild(style);
              }
            } catch (_) {}
            var applied = root.classList.contains('$CLASS');
            var measured = sample();
            if (!measured) {
              // Nothing on the page declares a background this can read. That is not evidence of a light page,
              // so ours comes off and the WebView's own darkening takes the page instead.
              if (applied) root.classList.remove('$CLASS');
              return { verdict: '$VERDICT_UNPROVEN', reason: 'no background could be measured' };
            }
            if (measured.image) {
              // r176: a page whose background is an image is left alone. Inverting a photograph or a hero banner
              // is the most common way this filter makes a page look broken.
              if (applied) root.classList.remove('$CLASS');
              return { verdict: '$VERDICT_UNPROVEN', reason: 'the background is an image' };
            }
            var luminance = measured.luminance;
            if (luminance < $DARK_LUMINANCE_THRESHOLD) {
              if (applied) root.classList.remove('$CLASS');
              return { verdict: '$VERDICT_ALREADY_DARK', reason: 'measured ' + luminance.toFixed(2) };
            }
            if (!root.classList.contains('$CLASS')) root.classList.add('$CLASS');
            return { verdict: '$VERDICT_INVERTED', reason: 'measured ' + luminance.toFixed(2) };
          }

          function report(decision) {
            try {
              var bridge = window.$BRIDGE_NAME;
              if (bridge && bridge.onDarkVerdict) bridge.onDarkVerdict(decision.verdict, decision.reason);
            } catch (_) {}
          }

          function run() {
            try { report(decide()); } catch (_) {}
          }

          run();
          // r190: measure again when the page changes. The first measurement happens on page finish, and a page
          // that paints its content after that — every single-page app, every lazily loaded article — was judged
          // on an empty body and then never looked at again. One observer per document, debounced, because a
          // mutation observer on a live page fires hundreds of times while a list renders.
          if (!window.$OBSERVER_NAME && typeof MutationObserver !== 'undefined') {
            var pending = null;
            window.$OBSERVER_NAME = new MutationObserver(function() {
              if (pending) return;
              pending = setTimeout(function() { pending = null; run(); }, 250);
            });
            try {
              window.$OBSERVER_NAME.observe(root, { childList: true, subtree: true });
            } catch (_) {}
          }
        })();
    """.trimIndent()

    /** Undoes both halves — the class and the stylesheet — when dark mode is switched off. */
    fun teardownScript(): String = """
        (function() {
          try {
            var root = document.documentElement;
            if (root && root.classList.contains('$CLASS')) root.classList.remove('$CLASS');
            var style = document.getElementById('$STYLE_ID');
            if (style && style.remove) style.remove();
            // r190: the observer goes with the filter. One left running after dark mode is off would keep
            // measuring a page nobody asked it to measure, for the life of the document.
            if (window.$OBSERVER_NAME) {
              try { window.$OBSERVER_NAME.disconnect(); } catch (_) {}
              window.$OBSERVER_NAME = null;
            }
          } catch (_) {}
        })();
    """.trimIndent()

    /** A JavaScript string literal for [text], quoted with JSON rules so newlines and quotes survive. */
    fun jsString(text: String): String {
        val out = StringBuilder(text.length + 16)
        out.append('"')
        for (ch in text) {
            when (ch) {
                '"' -> out.append("\\\"")
                '\\' -> out.append("\\\\")
                '\n' -> out.append("\\n")
                '\r' -> out.append("\\r")
                '\t' -> out.append("\\t")
                else -> if (ch < ' ') out.append("\\u%04x".format(ch.code)) else out.append(ch)
            }
        }
        out.append('"')
        return out.toString()
    }
}
