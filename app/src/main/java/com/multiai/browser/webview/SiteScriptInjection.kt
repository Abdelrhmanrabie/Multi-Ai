package com.multiai.browser.webview

import com.multiai.browser.data.settings.SiteScript
import org.json.JSONObject

/**
 * r350: the script that puts one site's stylesheet and script into the page.
 *
 * Two things have to survive on a page that redraws itself. The stylesheet is kept by id and re-added by a
 * MutationObserver when a re-render drops the `<style>` element, so a site that rebuilds its DOM does not lose
 * the styles halfway through a conversation. The script runs once per URL, and the URL is remembered on the
 * window, so an in-page navigation (a new chat, a different conversation) runs it again while a re-render of the
 * same page does not run it twice.
 *
 * The values are embedded with [JSONObject.quote], so a quote, a backslash or a newline in the CSS or the JS is
 * a character in a string rather than the end of one. The script itself runs in the page's own context - that is
 * the point of the feature and the reason the settings screen says so in a sentence rather than a tooltip.
 */
object SiteScriptInjection {

    const val STYLE_ID = "multiai-site-css"

    /** True when there is something to inject at all: an empty entry must not touch the page. */
    fun hasAnything(entry: SiteScript): Boolean = entry.css.isNotBlank() || entry.js.isNotBlank()

    fun buildScript(entry: SiteScript): String {
        val css = JSONObject.quote(entry.css)
        val js = JSONObject.quote(entry.js)
        return """
            (function () {
              try {
                var css = $css;
                var js = $js;
                var STYLE_ID = "$STYLE_ID";
                function applyCss() {
                  var el = document.getElementById(STYLE_ID);
                  if (!css) {
                    if (el && el.parentNode) el.parentNode.removeChild(el);
                    return;
                  }
                  if (!el) {
                    el = document.createElement('style');
                    el.id = STYLE_ID;
                    (document.head || document.documentElement).appendChild(el);
                  }
                  if (el.textContent !== css) el.textContent = css;
                }
                applyCss();
                if (!window.__multiaiSiteCssObserver) {
                  window.__multiaiSiteCssObserver = new MutationObserver(function () { applyCss(); });
                  window.__multiaiSiteCssObserver.observe(document.documentElement, {
                    childList: true, subtree: true
                  });
                }
                if (js) {
                  var state = window.__multiaiSiteJs;
                  if (!state) { state = window.__multiaiSiteJs = { url: '', ran: false }; }
                  if (state.url !== location.href) { state.url = location.href; state.ran = false; }
                  if (!state.ran) {
                    state.ran = true;
                    (new Function(js))();
                  }
                }
              } catch (e) {
                console.error('multiai site script:', e);
              }
            })();
        """.trimIndent()
    }
}
