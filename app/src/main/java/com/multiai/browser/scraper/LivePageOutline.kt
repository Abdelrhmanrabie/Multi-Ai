package com.multiai.browser.scraper

import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

data class LiveOutlineItem(
    val index: Int,
    val kind: String,
    val label: String
)

/**
 * Ophel-style live in-page conversation outline: extracts visible user turns and headings
 * from the active WebView and scrolls directly to any selected item.
 */
object LivePageOutline {

    fun extractScript(profile: ScraperProfile): String {
        val userSel = JSONObject.quote(profile.userMessageSelector)
        val turnSel = JSONObject.quote(profile.messageTurnSelector)
        return """
            (function() {
              try {
                var items = [];
                var seen = [];
                var uSel = $userSel;
                var tSel = $turnSel;
                var nodes = [];
                if (uSel) {
                  try { nodes = Array.prototype.slice.call(document.querySelectorAll(uSel)); } catch (_) {}
                }
                if (!nodes.length && tSel) {
                  try { nodes = Array.prototype.slice.call(document.querySelectorAll(tSel)); } catch (_) {}
                }
                if (!nodes.length) {
                  nodes = Array.prototype.slice.call(document.querySelectorAll('[data-message-author-role="user"], [data-testid="user-message"], user-query, h1, h2, h3'));
                }
                window.__multiaiOutlineNodes = [];
                for (var i = 0; i < nodes.length && items.length < 80; i++) {
                  var el = nodes[i];
                  var txt = String(el.innerText || el.textContent || '').replace(/\s+/g, ' ').trim();
                  if (!txt || txt.length < 2) continue;
                  var key = txt.slice(0, 60);
                  if (seen.indexOf(key) !== -1) continue;
                  seen.push(key);
                  var tag = (el.tagName || '').toLowerCase();
                  var kind = /^h[1-3]$/.test(tag) ? 'heading' : 'turn';
                  var idx = window.__multiaiOutlineNodes.length;
                  window.__multiaiOutlineNodes.push(el);
                  items.push({ index: idx, kind: kind, label: txt.slice(0, 90) });
                }
                return JSON.stringify(items);
              } catch (e) {
                return '[]';
              }
            })();
        """.trimIndent()
    }

    fun jumpScript(index: Int): String = """
        (function() {
          try {
            var list = window.__multiaiOutlineNodes || [];
            var target = list[$index];
            if (!target) return false;
            target.scrollIntoView({ behavior: 'smooth', block: 'start' });
            return true;
          } catch (_) {
            return false;
          }
        })();
    """.trimIndent()

    fun parseItems(raw: String?): List<LiveOutlineItem> {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty() || trimmed == "null") return emptyList()
        val unwrapped = if (trimmed.startsWith("\"") && trimmed.endsWith("\"")) {
            runCatching { JSONTokener(trimmed).nextValue()?.toString() }.getOrNull().orEmpty()
        } else {
            trimmed
        }
        val array = runCatching { JSONArray(unwrapped) }.getOrNull() ?: return emptyList()
        val out = ArrayList<LiveOutlineItem>(array.length())
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val label = obj.optString("label").trim()
            if (label.isEmpty()) continue
            out.add(
                LiveOutlineItem(
                    index = obj.optInt("index", i),
                    kind = obj.optString("kind", "turn"),
                    label = label
                )
            )
        }
        return out
    }
}
