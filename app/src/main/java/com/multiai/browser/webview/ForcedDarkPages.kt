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
 *  - **Only pages that are actually light.** A site that already supports dark has a dark background, and
 *    inverting it turns the one correct page in the app into a white one. The background is measured first and
 *    a dark page is left alone — and if ours was applied before and the site has since gone dark, ours comes off.
 *  - **Pictures are inverted back.** `filter: invert()` on the root turns every photo into a negative. Images,
 *    video, canvas, svg and frames get the same filter applied again, which cancels it.
 *  - **`!important`, or the site wins.** These rules are a stylesheet in a page whose own stylesheet is more
 *    specific than anything a bookmarklet can be; without `!important` most of them do nothing.
 *  - **Nothing throws into the page.** Every step is wrapped: a cross-origin frame or a detached document must
 *    leave the page exactly as it was, not half-styled with a broken script behind it.
 */
object ForcedDarkPages {

    /** The class that switches the filter on. One name, used by the stylesheet and the script alike. */
    const val CLASS = "__multiai_forced_dark"

    /** r190: the window property that holds the one observer for a document. */
    const val OBSERVER_NAME = "__multiAiDarkObserver"

    const val STYLE_ID = "__multiai_forced_dark_style"

    /**
     * Relative luminance under which a page counts as already dark. `#121212` is about 0.07 and plain white is
     * 1.0, so 0.4 keeps every real dark theme (including the grey ones) and still catches the near-white page
     * that a "subtle" light theme uses.
     */
    const val DARK_LUMINANCE_THRESHOLD = 0.4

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
     * Measures the page and applies or removes the filter.
     *
     * Runs on every page finish and is safe to run repeatedly: the class check makes the second run a no-op,
     * and the style element is created once by id. That matters because this is injected on `onPageFinished`,
     * on history changes and on a tab being restored — three paths that all end here.
     */
    fun applyScript(): String = """
        (function() {
          var root = document.documentElement;
          if (!root) return;
          var apply = function() {
            try {
              if (document.head && !document.getElementById('$STYLE_ID')) {
                var style = document.createElement('style');
                style.id = '$STYLE_ID';
                style.textContent = ${jsString(stylesheet())};
                document.head.appendChild(style);
              }
              var probe = document.body || root;
              var bg = '';
              try { bg = getComputedStyle(probe).backgroundColor || ''; } catch (_) {}
              if (!bg || bg === 'transparent' || bg === 'rgba(0, 0, 0, 0)') {
                try { bg = getComputedStyle(root).backgroundColor || ''; } catch (_) {}
              }
              var luminance = 1.0;
              var match = /rgba?\(([^)]+)\)/.exec(bg || '');
              if (match) {
                var parts = match[1].split(',');
                var r = parseFloat(parts[0]), g = parseFloat(parts[1]), b = parseFloat(parts[2]);
                var a = parts.length > 3 ? parseFloat(parts[3]) : 1;
                if (!isNaN(r) && !isNaN(g) && !isNaN(b) && (isNaN(a) || a > 0.05)) {
                  luminance = (0.2126 * r + 0.7152 * g + 0.0722 * b) / 255;
                }
              }
              // r176: a page whose own background is an image is left alone. Inverting a photograph or a hero
              // banner is the single most common way this filter makes a page look broken, and a page built around
              // a full-bleed image is usually designed to be seen as it is. Doing nothing is the safer answer.
              var bgImage = 'none';
              try { bgImage = getComputedStyle(probe).backgroundImage || 'none'; } catch (_) {}
              if (!bgImage || bgImage === 'none') {
                try { bgImage = getComputedStyle(root).backgroundImage || 'none'; } catch (_) {}
              }
              if (bgImage && bgImage !== 'none') {
                if (root.classList.contains('$CLASS')) root.classList.remove('$CLASS');
                return;
              }
              if (luminance < $DARK_LUMINANCE_THRESHOLD) {
                if (root.classList.contains('$CLASS')) root.classList.remove('$CLASS');
                return;
              }
              if (!root.classList.contains('$CLASS')) root.classList.add('$CLASS');
            } catch (_) {}
          };
          apply();
          // r190: measure again when the page changes. The first measurement happens on page finish, and a page
          // that paints its content after that — every single-page app, every lazily loaded article — was judged
          // on an empty body and then never looked at again. One observer per document, debounced, because a
          // mutation observer on a live page fires hundreds of times while a list renders.
          if (!window.$OBSERVER_NAME && typeof MutationObserver !== 'undefined') {
            var pending = null;
            window.$OBSERVER_NAME = new MutationObserver(function() {
              if (pending) return;
              pending = setTimeout(function() { pending = null; apply(); }, 250);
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
