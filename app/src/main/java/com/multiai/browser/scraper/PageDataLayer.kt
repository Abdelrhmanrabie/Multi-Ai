package com.multiai.browser.scraper

import org.json.JSONArray
import org.json.JSONObject

/**
 * r278: the page's own data layer, read before the DOM is asked anything.
 *
 * For Gemini, DeepSeek, Perplexity, Claude and ChatGPT the DOM is a rendering of state the page already
 * holds. Reading
 * that state is both more complete (nothing is virtualised away, nothing is scrolled past) and less
 * fragile (a class rename does not touch it). The DOM path is not replaced: every provider here keeps
 * its selectors, its versions, its healed selector and its structural fallback exactly where they were,
 * and this is one more tier that runs first and stands aside the moment it cannot answer.
 *
 * The mechanisms, and where each one comes from, are on [DataLayerMechanism]. Everything is read
 * from inside the page, with the page's own credentials, so nothing here needs a token the app stores.
 *
 * Why the payload is parsed in Kotlin and not in the page: the shapes are positional or uncertain
 * (Gemini's is index-addressed with no field names), and a parser in Kotlin can be tested against a
 * recorded payload without a device. The page script only finds the tokens, makes the one request, and
 * hands the raw body back.
 */
enum class DataLayerMechanism(
    val providerId: String,
    /** What the transcript header says read the page, e.g. "gemini batchexecute hNvQHb". */
    val label: String,
    /** The source the mechanism was taken from: repo@commit, path, licence. */
    val takenFrom: String,
    /**
     * How long this read is given before the DOM path runs instead. A reader that needs two round trips
     * gets more room than one that needs a single call, because the second call carries the whole
     * conversation.
     */
) {
    GEMINI(
        providerId = "gemini",
        label = "gemini batchexecute hNvQHb",
        takenFrom = "promptfold@b3a5b949a9d00d56740cea61e8527bed17f4355e " +
            "packages/core/src/capture/platforms/gemini/gemini-api.ts (MIT)"
    ),
    DEEPSEEK(
        providerId = "deepseek",
        label = "deepseek history_messages",
        takenFrom = "promptfold@b3a5b949a9d00d56740cea61e8527bed17f4355e " +
            "packages/core/src/capture/platforms/deepseek/deepseek-api.ts (MIT); token key " +
            "corroborated in ace@d1ff138c9ab7061462e2178753e0177e422454df " +
            "packages/decant-core/ai/deepseek.js (AGPL-3.0, fact only, no code taken)"
    ),
    PERPLEXITY(
        providerId = "perplexity",
        label = "perplexity rest/thread",
        takenFrom = "promptfold@b3a5b949a9d00d56740cea61e8527bed17f4355e " +
            "packages/core/src/capture/platforms/perplexity/perplexity-api.ts (MIT)"
    ),
    /**
     * Kimi: a paginated proto3-JSON POST, newest page first, authenticated with a bearer token the page keeps
     * in its own storage. Several requests, so it gets the two-round-trip budget and more.
     */
    KIMI(
        providerId = "kimi",
        label = "kimi ListMessages",
        takenFrom = "ophel@cc7decd3 (GPL-3.0, facts only, no code taken): src/adapters/kimi.ts:64-67 (the " +
            "ListMessages path, page size 100, 50-page ceiling), :69-92 (the token keys: kimi-auth cookie, " +
            "access_token/accessToken/kimi_auth/token/auth/authorization in storage, the __tea_cache_tokens_ " +
            "prefix and the token/auth/jwt/tea keyword scan), :1440-1470 (the request headers), :2276-2320 " +
            "(the page loop and next_page_token) and src/adapters/kimi-history-export.ts:503-615 (which block " +
            "is text, which is a thinking step, and the parentId branch walk)",
    ),
    /**
     * Grok: one cookie-authenticated REST read, no token step. promptfold records that the anti-bot signing
     * on grok.com gates the send path, not the read.
     */
    GROK(
        providerId = "grok",
        label = "grok app-chat responses",
        takenFrom = "promptfold@b3a5b949a9d00d56740cea61e8527bed17f4355e " +
            "packages/core/src/capture/platforms/grok/grok-api.ts:32-35 (the id from /c/ or /chat/), " +
            ":37-70 (which response is a turn and which is control or partial, and the sender values) and " +
            ":85-103 (the read itself) (MIT)",
    ),
    /**
     * ChatGPT: a short-lived bearer token from the page's own session endpoint, then the conversation by
     * id. Two requests, and the second one carries the whole message tree, so the read is given more than
     * one call's time.
     */
    CHATGPT(
        providerId = "chatgpt",
        label = "chatgpt backend-api conversation",
        takenFrom = "promptfold@b3a5b949a9d00d56740cea61e8527bed17f4355e " +
            "packages/core/src/capture/platforms/chatgpt/chatgpt-api.ts:62-78 (the session token and what " +
            "a missing one means), :84-105 (the conversation read and its bearer header), :110-113 (the id " +
            "from /c/, including project and GPT urls) and :122-150,241-270 (the branch walk and which node " +
            "is a message) (MIT)",
    ),
    /**
     * HuggingFace Chat (chat-ui): one cookie-authenticated read, no token step. The id is the 24-character
     * Mongo ObjectId in `/chat/conversation/<id>`; the newer route answers with superjson
     * (`{"json":{messages}}`) and the older one with the object itself, so both shapes are read.
     *
     * r326: the reader is promptfold's; this app had the DOM profile and no data layer for it, so the work
     * never ran. The host comes from that project's manifest content script, not from the provider's name.
     */
    HUGGINGCHAT(
        providerId = "huggingchat",
        label = "huggingface chat-ui conversation",
        takenFrom = "promptfold@b3a5b949a9d00d56740cea61e8527bed17f4355e " +
            "packages/core/src/capture/platforms/huggingface/hf-chat-api.ts:7-12 (route and payload shape), " +
            ":24-28 (the 24-char ObjectId from the URL), :30-32 (from -> role), :34-62 (superjson unwrap " +
            ":40, system turn skipped :44, blank content dropped :45-46, title :50), :73-95 (the two routes " +
            ":78-81, credentials include :84-87, last status kept :88-90, a route that answers with no " +
            "messages does not settle the read :93) (MIT); the adapter and the /chat prefix from the same " +
            "project's apps/extension/src/content/capture.ts:203-215; the host from " +
            "apps/extension/manifest.json:42 (https://huggingface.co/chat/*) and :23",
    ),
    /**
     * Qwen Studio (chat.qwen.ai): the conversation is read from the site's own history route, one page at a
     * time, then the active branch is resolved by walking `parentId` from `currentId` to the root.
     *
     * r330: the evidence is ophel's adapter, which reads the same route and falls back to the DOM only when the
     * history cannot be proved complete. The route, the headers, the token location and the branch rule are
     * quoted from it; the Kotlin here is written against them.
     */
    QWEN(
        providerId = "qwen",
        label = "qwen chat v2 history",
        takenFrom = "ophel@cc7decd3 " +
            "src/adapters/qwen-studio.ts:1667-1685 (GET /api/v2/chats/<id>?direction=up&limit=100[&cursor=], " +
            "credentials include, Authorization, X-Request-Id, source: web), :3762-3782 (token from " +
            "localStorage qwen_access_token_state.token then token, sent as Bearer), :1694-1708 (response " +
            "shape and pagination.oldest_id / has_more_older), :1615-1651 (pages merged, active branch " +
            "resolved, only user/assistant kept), :1750-1815 (assistant text: content_list phases without " +
            "thinking_summary, image_gen, image_gen_tool, code_interpreter, then content when not already " +
            "there), :158-167 (message fields) (GPL-3.0); the branch rule from the same project's " +
            "src/adapters/qwen-studio-history-outline.ts:75-95 (walk parentId to a null root, refuse on a " +
            "cycle or a missing parent) and :101-120 (the assistant markdown rule); the host from " +
            "src/constants/defaults.ts:302 (https://chat.qwen.ai/*)",
    ),
    /**
     * Claude: the organization is resolved first, then the conversation is read by id. Two requests, and
     * the second one carries every message and tool block, so the read is given more than one call's time.
     */
    CLAUDE(
        providerId = "claude",
        label = "claude chat_conversations",
        takenFrom = "promptfold@b3a5b949a9d00d56740cea61e8527bed17f4355e " +
            "packages/core/src/capture/platforms/claude/claude-api.ts:53-81 (organization resolve by the " +
            "chat capability, conversation read by id, chat-url id) (MIT); block classification rule from " +
            "the same project, packages/core/src/capture/platforms/claude/artifact-parser.ts:236-279 and " +
            "normalize.ts:69-104 (active branch walk)",
    ),
    /**
     * ChatHub (app.chathub.gg): there is no endpoint to read. The app keeps a conversation in the browser's
     * own storage - a history record in an IndexedDB store that names each bot's conversation id, and each
     * bot's messages under idb-keyval keys - so this reader walks IndexedDB instead of making a request. No
     * account is needed for the local copy and nothing leaves the device.
     */
    CHATHUB(
        providerId = "chathub",
        label = "chathub local conversation",
        takenFrom = "app.chathub.gg, read live on 2026-12-23 (closed-source app, facts only, no code taken): " +
            "assets/manifest-c8e651e2.js (the route table - multi-chat-history -> c/:historyId, " +
            "routes/chat/single-chat -> chat/:botId, routes/chat/group-chat/chat -> group-chat/:groupChatId - " +
            "and no api route that returns a conversation); assets/chat-history-GGKryRjp.js (database " +
            "chathub-db-<scope>, object store chat-history, keyPath id, record " +
            "{id,title,createdAt,updatedAt,pinned,bots:[{botId,conversationId}]}); " +
            "assets/conversation-Cjzoj4LK.js (idb-keyval database keyval-store, store keyval, keys " +
            "conversations:<botId> and conversation:<botId>:<cid>:messages; a stored message is " +
            "{schemaVersion:2, payload:{id, role, metadata:{botId,files,sources}, parts:[{type:text,text}]}} " +
            "and an older one is {id, author, text}); r341: a single chat's URL carries its conversation id in " +
            "the query - assets/single-chat-main-B0LkXDF_.js offset 1792 reads it from the search params' " +
            "get('cid'), and assets/use-chat-D75_uEpU.js offset 135470 links the next chat as " +
            "/chat/<botId>?cid=<cid>",
    );

    companion object {
        fun forProvider(providerId: String): DataLayerMechanism? =
            DataLayerMechanism.entries.firstOrNull { it.providerId == providerId.trim().lowercase() }
    }
}

object PageDataLayer {

    /** Where the page script keeps its state, one object, mutated in place so a poll sees progress. */
    const val STATE_KEY = "__multiAiPageData"

    /** The tier name that reaches the transcript header and the diagnostic log. */
    const val TIER = "page_data"

    /**
     * A payload can be a long conversation. This is the ceiling for one status read: past it the read is
     * reported as too large and the DOM path runs, rather than handing a truncated body to a parser that
     * would then produce a plausible, short transcript. `evaluateJavascript` has no documented size limit
     * I could check here, which is exactly why the ceiling is explicit rather than assumed.
     */
    // r344: 8,000,000 was below the conversation he reported - roughly two million words is about twelve
    // million characters - so the deadline fix alone would still have refused that read as payload_too_large.
    // 24,000,000 is twice the reported case: enough room for the chat that failed, still a ceiling rather than
    // no limit. If a device ever struggles to hand a payload this size across the bridge, the next step is a
    // chunked read, not a bigger number.
    /**
     * The largest payload this build will parse, in characters. A payload over it is **refused whole** rather than
     * half-parsed, because a truncated JSON is not a transcript.
     *
     * r386 raised this from 24,000,000 to 32,000,000, and the reason it is safe to raise now is the thing to keep
     * straight: **the ceiling protects against one enormous payload held in memory at once, and paging changes what
     * "one payload" means.** Before r386 a Gemini conversation arrived as a single body, so this number was a size
     * limit on the conversation. Since r386 each page is fetched, parsed and spooled on its own, so the peak is one
     * page - and a page is 100 turns. Raising the ceiling therefore does not raise the memory peak of a Gemini
     * capture; it only moves the point at which a pathological response is refused.
     *
     * What it costs, stated rather than implied: for the providers that still deliver a whole conversation in one
     * payload - ChatGPT, Claude, DeepSeek, Perplexity, Kimi, Qwen, HuggingChat, ChatHub - this *is* the size limit,
     * and raising it raises their peak by the same third. The peak is roughly three copies of the text alive at once
     * (the page's own string, the string crossing the JS bridge, and the parsed JSONObject) at two bytes a character,
     * so 32,000,000 characters is on the order of 190 MB and 24,000,000 was on the order of 145 MB. That is why the
     * number stops here and does not double: 48,000,000 would put the peak past the heap a mid-range phone gives an
     * app, which would turn a refusal into an out-of-memory kill - a worse failure, and a silent one.
     *
     * What it would take to reach it: one page of 100 turns averaging 320,000 characters a turn, or a conversation
     * of 32 million characters read in one payload (roughly eight million words). Neither is a conversation.
     */
    const val MAX_PAYLOAD_CHARS = 32_000_000

    fun mechanismFor(providerId: String): DataLayerMechanism? =
        DataLayerMechanism.forProvider(providerId)

    /** True when this provider has a data-layer reader at all; the caller skips the round trip otherwise. */
    fun supports(providerId: String): Boolean = mechanismFor(providerId) != null

    /**
     * The script that starts the read. It never blocks: it returns `{supported, started, reason}` and
     * leaves progress in [STATE_KEY], which [buildStatusScript] polls. Unsupported providers get a script
     * that touches nothing, so a ChatGPT or Claude tab is not even looked at.
     */
    fun buildReadScript(
        providerId: String,
        kimiToken: String? = null,
        geminiCursor: String? = null
    ): String {
        val safeProvider = JSONObject.quote(providerId.trim().lowercase())
        // r338: Kimi's token is chosen in Kotlin (see [KimiAuth]) and handed in on the second start. Empty on the
        // first start, where the script only collects the candidates the page holds.
        val safeKimiToken = JSONObject.quote(kimiToken?.trim().orEmpty())
        // r386: the continuation cursor Gemini hands back in every history page. `null` on the first page, which is
        // exactly what this build sent before paging existed, so the first request is unchanged.
        val safeGeminiCursor = if (geminiCursor.isNullOrBlank()) "null" else JSONObject.quote(geminiCursor.trim())
        return """
            (function() {
              var P = $safeProvider;
              var KIMI_TOKEN = $safeKimiToken;
              var GEMINI_CURSOR = $safeGeminiCursor;
              function unsupported(reason) {
                return JSON.stringify({ supported: false, started: false, reason: reason || 'provider' });
              }
              try {
                var host = String((window.location && window.location.hostname) || '').toLowerCase();
                var path = String((window.location && window.location.pathname) || '');
                var isGemini = host.indexOf('gemini.google.com') !== -1;
                var isDeepSeek = host.indexOf('deepseek.com') !== -1;
                var isPerplexity = host.indexOf('perplexity.ai') !== -1;
                var isClaude = host.indexOf('claude.ai') !== -1;
                var isChatGpt = host.indexOf('chatgpt.com') !== -1 || host.indexOf('chat.openai.com') !== -1;
                var isGrok = host.indexOf('grok.com') !== -1;
                var isKimi = host.indexOf('kimi.com') !== -1 || host.indexOf('kimi.ai') !== -1;
                var isHuggingChat = host === 'huggingface.co' || host.indexOf('.huggingface.co') !== -1;
                var isQwen = host === 'chat.qwen.ai';
                var isChatHub = host === 'app.chathub.gg';
                if (P === 'gemini' && !isGemini) return unsupported('host');
                if (P === 'deepseek' && !isDeepSeek) return unsupported('host');
                if (P === 'perplexity' && !isPerplexity) return unsupported('host');
                if (P === 'claude' && !isClaude) return unsupported('host');
                if (P === 'chatgpt' && !isChatGpt) return unsupported('host');
                if (P === 'grok' && !isGrok) return unsupported('host');
                if (P === 'kimi' && !isKimi) return unsupported('host');
                if (P === 'huggingchat' && !isHuggingChat) return unsupported('host');
                if (P === 'qwen' && !isQwen) return unsupported('host');
                if (P === 'chathub' && !isChatHub) return unsupported('host');
                if (P !== 'gemini' && P !== 'deepseek' && P !== 'perplexity' && P !== 'claude' &&
                    P !== 'chatgpt' && P !== 'grok' && P !== 'kimi' && P !== 'huggingchat' && P !== 'qwen' &&
                    P !== 'chathub') {
                  return unsupported('provider');
                }

                var state = {
                  done: false,
                  ok: false,
                  provider: P,
                  source: '',
                  payload: '',
                  error: '',
                  status: 0,
                  // r344: true while a request this script started is still open. The Kotlin side reads it
                  // as the progress signal that lets the deadline move; a page with no request in flight
                  // is not progressing, whatever the clock says.
                  inFlight: false,
                  // r387: the shape of the first matching frame, positions and types only, never content. One line
                  // of it answers "is the page marker somewhere this build does not look" without another round.
                  frameSig: ''
                };
                window.$STATE_KEY = state;
                function finishFail(code, httpStatus) {
                  state.done = true;
                  state.ok = false;
                  state.error = code || 'failed';
                  if (httpStatus) state.status = httpStatus;
                  window.$STATE_KEY = state;
                }
                function finishOk(sourceName, body, httpStatus) {
                  state.source = sourceName;
                  state.status = httpStatus || 200;
                  state.payload = body;
                  state.ok = true;
                  state.done = true;
                  window.$STATE_KEY = state;
                }

                // r344: every request this script makes goes through here, so the status read can tell an
                // open request from a finished one. Wrapping once is what keeps the readers untouched: a
                // branch that fetched before fetches now, and the only thing that changed is that the
                // page says it is still waiting.
                function trackedFetch(url, init) {
                  state.inFlight = true;
                  window.$STATE_KEY = state;
                  function settle() {
                    state.inFlight = false;
                    window.$STATE_KEY = state;
                  }
                  return fetch(url, init).then(function (res) {
                    // The response headers arriving is not the read finishing: a conversation this size
                    // arrives as a body that keeps streaming for seconds after them, so the request stays
                    // open until the body is consumed. Without this the deadline would fall back to the
                    // base the moment the headers landed, which is the very cut this round removes.
                    ['text', 'json'].forEach(function (name) {
                      var original = res[name];
                      if (typeof original !== 'function') return;
                      res[name] = function () {
                        return original.apply(res, arguments).then(function (value) {
                          settle();
                          return value;
                        }, function (err) {
                          settle();
                          throw err;
                        });
                      };
                    });
                    return res;
                  }, function (err) {
                    settle();
                    throw err;
                  });
                }

                // Gemini: the read-conversation RPC. The `at` token is the page's own; it is read from the
                // page and never stored. Framing is Google's: a ")]}'" prefix, then length-prefixed lines.
                if (P === 'gemini') {
                  var cidMatch = path.match(/\/app\/([a-z0-9_-]{6,})/i);
                  if (!cidMatch) { finishFail('no_conversation_id'); return JSON.stringify({ supported: true, started: false, reason: 'no_conversation_id' }); }
                  var cid = cidMatch[1];
                  if (cid.indexOf('c_') !== 0) cid = 'c_' + cid;
                  var gd = window.WIZ_global_data || {};
                  var atToken = gd.SNlM0e || '';
                  if (!atToken) {
                    var atField = document.querySelector('input[name="at"]');
                    if (atField && atField.value) atToken = atField.value;
                  }
                  var pageHtml = '';
                  if (!atToken) {
                    try {
                      pageHtml = document.documentElement.innerHTML || '';
                      var atHit = pageHtml.match(/"SNlM0e":\s*"([^"]*?)"/);
                      if (atHit) atToken = atHit[1];
                    } catch (_) {}
                  }
                  if (!atToken) { finishFail('no_at_token'); return JSON.stringify({ supported: true, started: false, reason: 'no_at_token' }); }
                  var lang = gd.TuX5cc || '';
                  if (!lang) {
                    try {
                      if (!pageHtml) pageHtml = document.documentElement.innerHTML || '';
                      var hlHit = pageHtml.match(/"TuX5cc":\s*"([^"]*?)"/);
                      if (hlHit) lang = hlHit[1];
                    } catch (_) {}
                  }
                  // r386: slot 2 is the continuation cursor - `null` on the first page and the string Gemini
                  // returned with the previous page after that. The rest of the argument list is untouched, which
                  // is what keeps the first page byte-identical to the request that already works on his phone.
                  var inner = JSON.stringify([cid, 1000, GEMINI_CURSOR, 1, [1], [4], null, 1]);
                  var fReq = JSON.stringify([[['hNvQHb', inner, null, 'generic']]]);
                  // r327: the fixed part of this query is DataLayerRoutes' value; the reqid and the page's
                  // language are the only parts that vary at runtime.
                  var params = '${DataLayerRoutes.GEMINI_RPC_PREFIX}' +
                    String(100000 + Math.floor(Math.random() * 900000)) + '${DataLayerRoutes.GEMINI_RPC_SUFFIX}' +
                    (lang ? ('&hl=' + encodeURIComponent(lang)) : '');
                  var body = 'f.req=' + encodeURIComponent(fReq) + '&at=' + encodeURIComponent(atToken);
                  trackedFetch('${DataLayerRoutes.GEMINI_BATCHEXECUTE}?' + params, {
                    method: 'POST',
                    credentials: 'include',
                    headers: {
                      'content-type': 'application/x-www-form-urlencoded;charset=UTF-8',
                      'x-same-domain': '1'
                    },
                    body: body
                  }).then(function(res) {
                    if (!res || !res.ok) { finishFail('http_' + (res ? res.status : 0), res ? res.status : 0); return null; }
                    return res.text();
                  }).then(function(text) {
                    if (text === null || typeof text === 'undefined') return;
                    var frames = String(text).replace(/^\)\]\}'/, '').split('\n');
                    var collected = [];
                    for (var i = 0; i < frames.length; i++) {
                      var line = frames[i].replace(/^\s+|\s+$/g, '');
                      if (!line || line.charAt(0) !== '[') continue;
                      var parsed = null;
                      try { parsed = JSON.parse(line); } catch (_) { continue; }
                      if (!parsed || !parsed.length) continue;
                      for (var j = 0; j < parsed.length; j++) {
                        var frame = parsed[j];
                        if (frame && frame[0] === 'wrb.fr' && frame[1] === 'hNvQHb' && typeof frame[2] === 'string') {
                          // r387: the frame's own shape, once per response, for the ledger. Types, never values.
                          if (!state.frameSig) {
                            var sig = [];
                            for (var k = 3; k < frame.length && k < 8; k++) {
                              var slot = frame[k];
                              sig.push(k + ':' + (slot === null ? 'null' : (Array.isArray(slot) ? 'array' : typeof slot)));
                            }
                            state.frameSig = 'len=' + frame.length + (sig.length ? ',' + sig.join(',') : '');
                            window.$STATE_KEY = state;
                          }
                          // r360: every matching frame is kept. This used to return on the first one, so a
                          // response that carried the conversation in more than one frame lost all but the
                          // first - which is how a very large chat came back as one page of history.
                          collected.push(frame[2]);
                        }
                      }
                    }
                    if (collected.length) {
                      finishOk('gemini_batchexecute_hNvQHb', JSON.stringify(collected), 200);
                      return;
                    }
                    finishFail('rpc_frame_missing');
                  }).catch(function() { finishFail('fetch_failed'); });
                  return JSON.stringify({ supported: true, started: true, provider: 'gemini' });
                }

                // DeepSeek: the session's own history endpoint. The bearer token is the page's own,
                // kept in localStorage under `userToken` as a JSON object with a `value` field.
                if (P === 'deepseek') {
                  var dsMatch = path.match(/\/s\/([0-9a-fA-F-]{8,})/);
                  if (!dsMatch) { finishFail('no_conversation_id'); return JSON.stringify({ supported: true, started: false, reason: 'no_conversation_id' }); }
                  var token = '';
                  try {
                    var rawToken = localStorage.getItem('userToken');
                    if (rawToken) {
                      try {
                        var parsedToken = JSON.parse(rawToken);
                        token = (parsedToken && parsedToken.value) ? String(parsedToken.value) : String(parsedToken || '');
                      } catch (_) {
                        token = String(rawToken);
                      }
                    }
                  } catch (_) {}
                  if (!token) { finishFail('no_token'); return JSON.stringify({ supported: true, started: false, reason: 'no_token' }); }
                  var dsUrl = '/api/v0/chat/history_messages?chat_session_id=' + encodeURIComponent(dsMatch[1]);
                  trackedFetch(dsUrl, {
                    method: 'GET',
                    credentials: 'include',
                    headers: { 'Accept': 'application/json', 'Authorization': 'Bearer ' + token }
                  }).then(function(res) {
                    if (!res || !res.ok) { finishFail('http_' + (res ? res.status : 0), res ? res.status : 0); return null; }
                    return res.text();
                  }).then(function(text) {
                    if (text === null || typeof text === 'undefined') return;
                    finishOk('deepseek_history_messages', String(text), 200);
                  }).catch(function() { finishFail('fetch_failed'); });
                  return JSON.stringify({ supported: true, started: true, provider: 'deepseek' });
                }

                // Kimi: the paginated ListMessages POST. The token is the page's own, kept in its storage
                // (the kimi-auth cookie, the __tea_cache_tokens_ entries and a few plain keys); the read is
                // newest page first, so the pages are accumulated here and the branch is resolved in Kotlin.
                if (P === 'kimi') {
                  var kimiMatch = path.match(/\/chat\/([A-Za-z0-9_-]{6,})/);
                  if (!kimiMatch) { finishFail('no_conversation_id'); return JSON.stringify({ supported: true, started: false, reason: 'no_conversation_id' }); }
                  var kimiCid = kimiMatch[1];
                  function kimiTokenFrom(raw) {
                    if (!raw) return '';
                    var text = String(raw);
                    var jwt = text.match(/[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+/);
                    if (jwt && jwt[0]) return jwt[0];
                    try {
                      var parsed = JSON.parse(text);
                      var keys = ['access_token', 'accessToken', 'value', 'token', 'auth', 'authorization', 'id_token', 'idToken', 'jwt'];
                      for (var k = 0; k < keys.length; k++) {
                        if (parsed && typeof parsed[keys[k]] === 'string' && parsed[keys[k]]) return String(parsed[keys[k]]);
                      }
                    } catch (_) {}
                    return '';
                  }
                  // r338: every candidate the page holds, in the source's search order, and nothing decided
                  // here. Which one is usable - unexpired, not a refresh token - is [KimiAuth]'s job, because a
                  // JVM test can reach a Kotlin rule and could never reach this script.
                  function kimiCollectTokens() {
                    var found = [];
                    var seen = {};
                    function push(key, raw) {
                      var hit = kimiTokenFrom(raw);
                      if (!hit || seen[hit]) return;
                      seen[hit] = true;
                      found.push({ key: String(key), token: hit });
                    }
                    var direct = ['access_token', 'accessToken', 'kimi-auth', 'kimi_auth', 'token', 'auth', 'authorization'];
                    var stores = [];
                    var names = [];
                    try { stores.push(window.localStorage); names.push('localStorage'); } catch (_) {}
                    try { stores.push(window.sessionStorage); names.push('sessionStorage'); } catch (_) {}
                    for (var s = 0; s < stores.length; s++) {
                      var store = stores[s];
                      if (!store) continue;
                      var label = names[s];
                      for (var d = 0; d < direct.length; d++) {
                        push(label + ':' + direct[d], store.getItem(direct[d]));
                      }
                      for (var i = 0; i < store.length; i++) {
                        var key = store.key(i);
                        if (!key) continue;
                        if (key.indexOf('__tea_cache_tokens_') === 0) push(label + ':' + key, store.getItem(key));
                      }
                      for (var j = 0; j < store.length; j++) {
                        var key2 = store.key(j);
                        if (!key2 || /refresh/i.test(key2) || !/(token|auth|jwt|tea)/i.test(key2)) continue;
                        push(label + ':' + key2, store.getItem(key2));
                      }
                    }
                    var cookies = String(document.cookie || '').split(';');
                    for (var c = 0; c < cookies.length; c++) {
                      var part = cookies[c].replace(/^\s+|\s+$/g, '');
                      if (part.indexOf('kimi-auth=') === 0) {
                        push('cookie:kimi-auth', decodeURIComponent(part.slice('kimi-auth='.length)));
                      }
                    }
                    return found;
                  }
                  if (!KIMI_TOKEN) {
                    return JSON.stringify({ supported: true, started: false, needsToken: true, provider: 'kimi', candidates: kimiCollectTokens() });
                  }
                  var kimiTok = KIMI_TOKEN;
                  var kimiUrl = '/apiv2/kimi.gateway.chat.v1.ChatService/ListMessages';
                  var kimiHeaders = {
                    'accept': '*/*',
                    'connect-protocol-version': '1',
                    'content-type': 'application/json',
                    'x-msh-platform': 'web',
                    'x-msh-version': '2.3.0',
                    'authorization': 'Bearer ' + kimiTok
                  };
                  var kimiAll = [];
                  var kimiSeen = {};
                  var kimiPageToken = '';
                  var kimiPage = 0;
                  function kimiNextPage() {
                    if (kimiPage >= 50) { finishFail('too_many_pages'); return; }
                    kimiPage += 1;
                    var body = { chat_id: kimiCid, page_size: 100 };
                    if (kimiPageToken) body.page_token = kimiPageToken;
                    trackedFetch(kimiUrl, {
                      method: 'POST',
                      credentials: 'include',
                      headers: kimiHeaders,
                      body: JSON.stringify(body)
                    }).then(function(res) {
                      if (!res || !res.ok) { finishFail('http_' + (res ? res.status : 0), res ? res.status : 0); return null; }
                      return res.text();
                    }).then(function(text) {
                      if (text === null || typeof text === 'undefined') return;
                      var parsed = null;
                      try { parsed = JSON.parse(String(text)); } catch (_) { finishFail('unreadable_page'); return; }
                      if (!parsed || typeof parsed !== 'object') { finishFail('unreadable_page'); return; }
                      if (parsed.messages !== undefined && Object.prototype.toString.call(parsed.messages) !== '[object Array]') { finishFail('unreadable_page'); return; }
                      if (Object.prototype.toString.call(parsed.messages) === '[object Array]') {
                        for (var m = 0; m < parsed.messages.length; m++) kimiAll.push(parsed.messages[m]);
                      }
                      var next = typeof parsed.nextPageToken === 'string' ? parsed.nextPageToken.replace(/^\s+|\s+$/g, '') :
                        (typeof parsed.next_page_token === 'string' ? parsed.next_page_token.replace(/^\s+|\s+$/g, '') : '');
                      if (!next) {
                        finishOk('kimi_list_messages', JSON.stringify({ chat_id: kimiCid, messages: kimiAll }), 200);
                        return;
                      }
                      if (kimiSeen[next]) { finishFail('page_token_loop'); return; }
                      kimiSeen[next] = true;
                      kimiPageToken = next;
                      kimiNextPage();
                    }).catch(function() { finishFail('fetch_failed'); });
                  }
                  kimiNextPage();
                  return JSON.stringify({ supported: true, started: true, provider: 'kimi' });
                }

                // HuggingFace Chat (chat-ui): one cookie-authenticated read, the id is the 24-character
                // ObjectId in /chat/conversation/<id>. Two route variants, tried in order: the older
                // /api/conversation/<id> and the newer /api/v2/conversations/<id>, which answers with
                // superjson (promptfold hf-chat-api.ts:78-88).
                if (P === 'huggingchat') {
                  var hfMatch = path.match(/\/conversation\/([0-9a-fA-F]{24})/);
                  if (!hfMatch) { finishFail('no_conversation_id'); return JSON.stringify({ supported: true, started: false, reason: 'no_conversation_id' }); }
                  var hfId = hfMatch[1];
                  // chat-ui sits under /chat on huggingface.co; a fork on another huggingface host has no
                  // prefix - the same rule the source's adapter uses (promptfold capture.ts:213).
                  // r327: the prefix and both paths are values in DataLayerRoutes, so a test can assert the
                  // URL this asks rather than only the fragment it contains.
                  var hfBase = host === 'huggingface.co' ? '${DataLayerRoutes.HUGGINGCHAT_PREFIX}' : '';
                  var hfRoutes = [
                    hfBase + '${DataLayerRoutes.HUGGINGCHAT_CONVERSATION}' + encodeURIComponent(hfId),
                    hfBase + '${DataLayerRoutes.HUGGINGCHAT_CONVERSATION_V2}' + encodeURIComponent(hfId)
                  ];
                  var hfStatus = 0;
                  var hfLastOk = '';
                  function hfHasMessages(text) {
                    try {
                      var obj = JSON.parse(text);
                      var body = (obj && obj.json) ? obj.json : obj;
                      return !!(body && body.messages && body.messages.length);
                    } catch (e) { return false; }
                  }
                  function hfTry(index) {
                    if (index >= hfRoutes.length) {
                      // A route that answered with no messages does not settle the read; the payload is
                      // kept so the parser can report it, and the status is kept so a signed-out tab says so.
                      if (hfLastOk) { finishOk('huggingchat_conversation', hfLastOk, 200); return; }
                      if (hfStatus) { finishFail('http_' + hfStatus, hfStatus); } else { finishFail('no_route'); }
                      return;
                    }
                    trackedFetch(hfRoutes[index], {
                      method: 'GET',
                      credentials: 'include',
                      headers: { 'Accept': 'application/json' }
                    }).then(function(res) {
                      if (!res || !res.ok) { if (res) { hfStatus = res.status; } hfTry(index + 1); return null; }
                      return res.text();
                    }).then(function(text) {
                      if (text === null || typeof text === 'undefined') return;
                      if (hfHasMessages(String(text))) { finishOk('huggingchat_conversation', String(text), 200); return; }
                      hfLastOk = String(text);
                      hfTry(index + 1);
                    }).catch(function() { hfTry(index + 1); });
                  }
                  hfTry(0);
                  return JSON.stringify({ supported: true, started: true, provider: 'huggingchat' });
                }

                // Qwen Studio (chat.qwen.ai): the history route, paged backwards from the newest turn. The
                // active branch is resolved in Kotlin, where a fixture can prove the rule. ophel's adapter reads
                // the same route (qwen-studio.ts:1667-1685) with the page's own bearer token (:3762-3782).
                if (P === 'qwen') {
                  var qwMatch = path.match(/\/c\/([a-fA-F0-9-]+)/);
                  if (!qwMatch) { finishFail('no_conversation_id'); return JSON.stringify({ supported: true, started: false, reason: 'no_conversation_id' }); }
                  var qwId = qwMatch[1];
                  var qwToken = '';
                  try {
                    var qwState = localStorage.getItem('qwen_access_token_state');
                    if (qwState) {
                      try {
                        var qwParsed = JSON.parse(qwState);
                        if (qwParsed && typeof qwParsed.token === 'string') qwToken = qwParsed.token.replace(/^\s+|\s+$/g, '');
                      } catch (_) {}
                    }
                    if (!qwToken) {
                      var qwPlain = localStorage.getItem('token');
                      if (qwPlain) qwToken = String(qwPlain).replace(/^\s+|\s+$/g, '');
                    }
                  } catch (_) {}
                  if (!qwToken) { finishFail('no_token'); return JSON.stringify({ supported: true, started: false, reason: 'no_token' }); }
                  // r339: the source sends a fresh request id with every page request (ophel
                  // qwen-studio.ts:1682, `'X-Request-Id': crypto.randomUUID()`); this reader sent none.
                  function qwRequestId() {
                    try {
                      if (window.crypto && typeof window.crypto.randomUUID === 'function') return window.crypto.randomUUID();
                    } catch (_) {}
                    var hex = '';
                    for (var h = 0; h < 32; h++) hex += Math.floor(Math.random() * 16).toString(16);
                    return hex.slice(0, 8) + '-' + hex.slice(8, 12) + '-' + hex.slice(12, 16) + '-' +
                      hex.slice(16, 20) + '-' + hex.slice(20, 32);
                  }
                  var qwHeaders = {
                    'Authorization': /^Bearer\s+/i.test(qwToken) ? qwToken : ('Bearer ' + qwToken),
                    'Accept': 'application/json, text/plain, */*',
                    'X-Request-Id': qwRequestId(),
                    'source': 'web'
                  };
                  var qwMerged = {};
                  var qwCurrent = null;
                  var qwCursor = '';
                  var qwPage = 0;
                  function qwNext() {
                    if (qwPage >= 100) { finishFail('too_many_pages'); return; }
                    qwPage += 1;
                    var qwUrl = '/api/v2/chats/' + encodeURIComponent(qwId) + '?direction=up&limit=100' +
                      (qwCursor ? ('&cursor=' + encodeURIComponent(qwCursor)) : '');
                    trackedFetch(qwUrl, {
                      method: 'GET',
                      credentials: 'include',
                      cache: 'no-store',
                      headers: qwHeaders
                    }).then(function(res) {
                      if (!res || !res.ok) { finishFail('http_' + (res ? res.status : 0), res ? res.status : 0); return null; }
                      return res.text();
                    }).then(function(text) {
                      if (text === null || typeof text === 'undefined') return;
                      var payload = null;
                      try { payload = JSON.parse(String(text)); } catch (_) { finishFail('unreadable_page'); return; }
                      if (!payload || payload.success === false) { finishFail('response_unsuccessful'); return; }
                      var chat = (payload.data && payload.data.chat) ? payload.data.chat : payload.data;
                      var history = chat ? chat.history : null;
                      if (!history || !history.messages || Object.prototype.toString.call(history.messages) === '[object Array]') { finishFail('unexpected_shape'); return; }
                      for (var key in history.messages) {
                        if (Object.prototype.hasOwnProperty.call(history.messages, key) && !qwMerged[key]) { qwMerged[key] = history.messages[key]; }
                      }
                      if (qwCurrent === null && typeof history.currentId === 'string' && history.currentId) { qwCurrent = history.currentId; }
                      var page = history.pagination || null;
                      var nextCursor = (page && typeof page.oldest_id === 'string') ? page.oldest_id.replace(/^\s+|\s+$/g, '') : '';
                      if (!page || !page.has_more_older || !nextCursor || nextCursor === qwCursor) {
                        finishOk('qwen_chat_history', JSON.stringify({ messages: qwMerged, currentId: qwCurrent }), 200);
                        return;
                      }
                      qwCursor = nextCursor;
                      qwNext();
                    }).catch(function() { finishFail('fetch_failed'); });
                  }
                  qwNext();
                  return JSON.stringify({ supported: true, started: true, provider: 'qwen' });
                }

                // ChatHub (app.chathub.gg): nothing to fetch. The app keeps a conversation in the browser's
                // own storage - a history record naming each bot's conversation id, and the messages under
                // idb-keyval keys - so this reader walks IndexedDB. Store names, key shapes and the route
                // are the CHATHUB mechanism's takenFrom.
                if (P === 'chathub') {
                  var chMatch = path.match(/\/c\/([A-Za-z0-9_-]{6,})/);
                  var chId = chMatch ? chMatch[1] : '';
                  var chSingleCid = '';
                  if (!chId) {
                    // r341: a single chat is /chat/<botId>?cid=<cid>. The app's own links put the conversation
                    // id in the query (single-chat-main-B0LkXDF_.js offset 1792, use-chat-D75_uEpU.js offset
                    // 135470), so it is read from there. A /chat page with no cid is a conversation that has not
                    // started yet, and there is nothing stored to read.
                    var chSingle = path.match(/\/chat\/([A-Za-z0-9_.-]+)/);
                    if (chSingle) {
                      try {
                        var chParams = new URLSearchParams(window.location.search || '');
                        var chQuery = chParams.get('cid');
                        if (chQuery) chSingleCid = String(chQuery).replace(/^\s+|\s+$/g, '');
                      } catch (_) {}
                    }
                    chId = chSingleCid;
                  }
                  if (!chId) { finishFail('no_conversation_id'); return JSON.stringify({ supported: true, started: false, reason: 'no_conversation_id' }); }
                  // Opens a database that already exists. An upgrade request means this page has never stored
                  // anything here, so the transaction is aborted rather than creating an empty database the
                  // app would then open itself.
                  function chOpen(name, store) {
                    return new Promise(function(resolve) {
                      var req = null;
                      try { req = indexedDB.open(name); } catch (e) { resolve(null); return; }
                      if (!req) { resolve(null); return; }
                      req.onupgradeneeded = function() {
                        try { req.transaction.abort(); } catch (e) {}
                      };
                      req.onerror = function() { resolve(null); };
                      req.onblocked = function() { resolve(null); };
                      req.onsuccess = function() {
                        var db = req.result;
                        if (!db || !db.objectStoreNames || !db.objectStoreNames.contains(store)) {
                          try { db.close(); } catch (e) {}
                          resolve(null);
                          return;
                        }
                        resolve(db);
                      };
                    });
                  }
                  function chGet(db, store, key) {
                    return new Promise(function(resolve) {
                      try {
                        var req = db.transaction(store, 'readonly').objectStore(store).get(key);
                        req.onerror = function() { resolve(undefined); };
                        req.onsuccess = function() { resolve(req.result); };
                      } catch (e) { resolve(undefined); }
                    });
                  }
                  // The scope suffix of the history database is not in the page URL, so the databases are
                  // listed and the ones the app names are opened.
                  function chHistoryNames() {
                    return new Promise(function(resolve) {
                      try {
                        if (!indexedDB.databases) { resolve([]); return; }
                        var pending = indexedDB.databases();
                        if (!pending || !pending.then) { resolve([]); return; }
                        pending.then(function(list) {
                          var names = [];
                          for (var i = 0; i < (list ? list.length : 0); i++) {
                            var name = list[i] ? list[i].name : '';
                            if (typeof name === 'string' && name.indexOf('chathub-db-') === 0) names.push(name);
                          }
                          resolve(names);
                        }).catch(function() { resolve([]); });
                      } catch (e) { resolve([]); }
                    });
                  }
                  function chFindRecord(names) {
                    if (!names || !names.length) return Promise.resolve(null);
                    return chOpen(names[0], 'chat-history').then(function(db) {
                      if (!db) return null;
                      return chGet(db, 'chat-history', chId).then(function(record) {
                        try { db.close(); } catch (e) {}
                        return record || null;
                      });
                    });
                  }
                  function chReadOne(db, botId, conversationId) {
                    return chGet(db, 'keyval', 'conversation:' + botId + ':' + conversationId + ':messages')
                      .then(function(value) {
                        return { botId: botId, messages: Array.isArray(value) ? value : [] };
                      });
                  }
                  function chReadMessages(record) {
                    var bots = record && Array.isArray(record.bots) ? record.bots : [];
                    if (!bots.length) return Promise.resolve(null);
                    return chOpen('keyval-store', 'keyval').then(function(db) {
                      if (!db) return null;
                      var reads = [];
                      for (var i = 0; i < bots.length; i++) {
                        var bot = bots[i] || {};
                        var botId = typeof bot.botId === 'string' ? bot.botId : '';
                        var cid = typeof bot.conversationId === 'string' ? bot.conversationId : '';
                        if (!botId || !cid) continue;
                        reads.push(chReadOne(db, botId, cid));
                      }
                      return Promise.all(reads).then(function(conversations) {
                        try { db.close(); } catch (e) {}
                        return conversations;
                      });
                    });
                  }
                  // r341: a single chat has no history record to name its bot, so its key is found by the
                  // conversation id itself - the id is unique, and the scan does not depend on which bot id the
                  // URL carries (the app remaps aliases when it writes the key).
                  function chScanByCid(cid) {
                    return chOpen('keyval-store', 'keyval').then(function(db) {
                      if (!db) return null;
                      return new Promise(function(resolve) {
                        var suffix = ':' + cid + ':messages';
                        var prefix = 'conversation:';
                        var keysReq = null;
                        try {
                          keysReq = db.transaction('keyval', 'readonly').objectStore('keyval').getAllKeys();
                        } catch (e) { resolve(null); return; }
                        keysReq.onerror = function() { resolve(null); };
                        keysReq.onsuccess = function() {
                          var keys = keysReq.result || [];
                          var reads = [];
                          for (var k = 0; k < keys.length; k++) {
                            var key = keys[k];
                            if (typeof key !== 'string') continue;
                            if (key.indexOf(prefix) !== 0 || key.slice(-suffix.length) !== suffix) continue;
                            var botId = key.slice(prefix.length, key.length - suffix.length);
                            reads.push(chReadOne(db, botId, cid));
                          }
                          Promise.all(reads).then(function(conversations) {
                            try { db.close(); } catch (e) {}
                            resolve(conversations);
                          }).catch(function() { resolve(null); });
                        };
                      });
                    });
                  }
                  if (chSingleCid) {
                    chScanByCid(chSingleCid).then(function(conversations) {
                      if (!conversations) { finishFail('no_messages'); return; }
                      var count = 0;
                      for (var i = 0; i < conversations.length; i++) count += conversations[i].messages.length;
                      if (!count) { finishFail('no_messages'); return; }
                      finishOk('chathub_local_conversation', JSON.stringify({
                        history_id: chSingleCid,
                        title: '',
                        conversations: conversations
                      }), 200);
                    }).catch(function() { finishFail('read_failed'); });
                    return JSON.stringify({ supported: true, started: true, provider: 'chathub' });
                  }
                  chHistoryNames().then(chFindRecord).then(function(record) {
                    if (!record) { finishFail('no_history_record'); return; }
                    chReadMessages(record).then(function(conversations) {
                      if (!conversations) { finishFail('no_messages'); return; }
                      var total = 0;
                      for (var i = 0; i < conversations.length; i++) total += conversations[i].messages.length;
                      if (!total) { finishFail('no_messages'); return; }
                      finishOk('chathub_local_conversation', JSON.stringify({
                        history_id: chId,
                        title: typeof record.title === 'string' ? record.title : '',
                        conversations: conversations
                      }), 200);
                    }).catch(function() { finishFail('read_failed'); });
                  }).catch(function() { finishFail('read_failed'); });
                  return JSON.stringify({ supported: true, started: true, provider: 'chathub' });
                }

                // Grok: one cookie-authenticated read of the conversation's responses. No token step, and
                // the id is in the page URL as /c/<id> or /chat/<id>.
                if (P === 'grok') {
                  var grokMatch = path.match(/\/(?:c|chat)\/([0-9a-fA-F-]{8,})/);
                  if (!grokMatch) { finishFail('no_conversation_id'); return JSON.stringify({ supported: true, started: false, reason: 'no_conversation_id' }); }
                  // r327: the whole route, suffix included, is DataLayerRoutes.grokResponses' value.
                  trackedFetch('${DataLayerRoutes.GROK_CONVERSATIONS}' + encodeURIComponent(grokMatch[1]) +
                    '${DataLayerRoutes.GROK_RESPONSES_SUFFIX}', {
                    method: 'GET',
                    credentials: 'include',
                    headers: { 'Accept': 'application/json' }
                  }).then(function(res) {
                    if (!res || !res.ok) { finishFail('http_' + (res ? res.status : 0), res ? res.status : 0); return null; }
                    return res.text();
                  }).then(function(text) {
                    if (text === null || typeof text === 'undefined') return;
                    finishOk('grok_responses', String(text), 200);
                  }).catch(function() { finishFail('fetch_failed'); });
                  return JSON.stringify({ supported: true, started: true, provider: 'grok' });
                }

                // ChatGPT: a bearer token from the page's own session endpoint, then the conversation by
                // id. A share link has no conversation id and no session read, so it is left to the DOM,
                // which already handles shares.
                if (P === 'chatgpt') {
                  var gptMatch = path.match(/\/c\/([0-9a-fA-F-]{36})/);
                  if (!gptMatch) { finishFail('no_conversation_id'); return JSON.stringify({ supported: true, started: false, reason: 'no_conversation_id' }); }
                  var gptCid = gptMatch[1];
                  function gptGet(url, headers, next) {
                    trackedFetch(url, {
                      method: 'GET',
                      credentials: 'include',
                      headers: headers
                    }).then(function(res) {
                      if (!res || !res.ok) { finishFail('http_' + (res ? res.status : 0), res ? res.status : 0); return null; }
                      return res.text();
                    }).then(function(text) {
                      if (text === null || typeof text === 'undefined') return;
                      next(String(text));
                    }).catch(function() { finishFail('fetch_failed'); });
                  }
                  gptGet('/api/auth/session', { 'Accept': 'application/json' }, function(sessionText) {
                    var token = '';
                    try {
                      var session = JSON.parse(sessionText);
                      if (session && session.accessToken) token = String(session.accessToken);
                    } catch (_) {}
                    if (!token) { finishFail('no_access_token'); return; }
                    gptGet('/backend-api/conversation/' + encodeURIComponent(gptCid),
                      { 'Accept': 'application/json', 'Authorization': 'Bearer ' + token },
                      function(bodyText) { finishOk('chatgpt_backend_api_conversation', bodyText, 200); });
                  });
                  return JSON.stringify({ supported: true, started: true, provider: 'chatgpt' });
                }

                // Claude: the user's own conversation, read the way the page reads it. First the
                // organization that owns the chats (an API-only org has no "chat" capability and 404s),
                // then the conversation with the tree and every tool block. Both with the page's cookie.
                if (P === 'claude') {
                  var clMatch = path.match(/\/chat\/([0-9a-fA-F-]{8,})/);
                  if (!clMatch) { finishFail('no_conversation_id'); return JSON.stringify({ supported: true, started: false, reason: 'no_conversation_id' }); }
                  var clCid = clMatch[1];
                  function clGet(url, next) {
                    trackedFetch(url, {
                      method: 'GET',
                      credentials: 'include',
                      headers: { 'Accept': 'application/json' }
                    }).then(function(res) {
                      if (!res || !res.ok) { finishFail('http_' + (res ? res.status : 0), res ? res.status : 0); return null; }
                      return res.text();
                    }).then(function(text) {
                      if (text === null || typeof text === 'undefined') return;
                      next(String(text));
                    }).catch(function() { finishFail('fetch_failed'); });
                  }
                  clGet('/api/organizations', function(orgsText) {
                    var orgId = '';
                    try {
                      var orgs = JSON.parse(orgsText);
                      if (orgs && orgs.length) {
                        for (var i = 0; i < orgs.length; i++) {
                          var caps = orgs[i] ? orgs[i].capabilities : null;
                          if (caps && caps.indexOf && caps.indexOf('chat') !== -1 && orgs[i].uuid) { orgId = String(orgs[i].uuid); break; }
                        }
                        if (!orgId) {
                          for (var j = 0; j < orgs.length; j++) {
                            if (orgs[j] && orgs[j].uuid) { orgId = String(orgs[j].uuid); break; }
                          }
                        }
                      }
                    } catch (_) {}
                    if (!orgId) { finishFail('no_organization'); return; }
                    // r327: DataLayerRoutes.claudeConversation is this URL as a value; the query is part of
                    // it because a dropped query changes the payload, not just the address.
                    clGet('${DataLayerRoutes.CLAUDE_ORGANIZATIONS}/' + encodeURIComponent(orgId) + '${DataLayerRoutes.CLAUDE_CHAT_CONVERSATIONS}' + encodeURIComponent(clCid) + '${DataLayerRoutes.CLAUDE_CONVERSATION_QUERY}',
                      function(bodyText) { finishOk('claude_chat_conversations', bodyText, 200); });
                  });
                  return JSON.stringify({ supported: true, started: true, provider: 'claude' });
                }

                // Perplexity: the thread's own REST read, authenticated by the page's cookie.
                // r339: this branch is guarded like every other one. It used to be reached by falling through
                // the chain, so a provider added to the supported list without a branch of its own would have
                // read its page as if it were Perplexity - the wrong host, the wrong id, the wrong payload.
                if (P === 'perplexity') {
                var pplxMatch = path.match(/\/search\/([^\/?#]+)/);
                if (!pplxMatch) { finishFail('no_thread_slug'); return JSON.stringify({ supported: true, started: false, reason: 'no_thread_slug' }); }
                trackedFetch('/rest/thread/' + encodeURIComponent(pplxMatch[1]), {
                  method: 'GET',
                  credentials: 'include',
                  headers: { 'Accept': 'application/json' }
                }).then(function(res) {
                  if (!res || !res.ok) { finishFail('http_' + (res ? res.status : 0), res ? res.status : 0); return null; }
                  return res.text();
                }).then(function(text) {
                  if (text === null || typeof text === 'undefined') return;
                  finishOk('perplexity_rest_thread', String(text), 200);
                }).catch(function() { finishFail('fetch_failed'); });
                return JSON.stringify({ supported: true, started: true, provider: 'perplexity' });
                }

                // r339: nothing above answered, so this provider has no reader in this script. Saying so is the
                // point: the caller treats it as "no data layer on this page" and runs the DOM path.
                return unsupported('no_reader');
              } catch (e) {
                window.$STATE_KEY = { done: true, ok: false, provider: P, source: '', payload: '', error: 'exception', status: 0 };
                return JSON.stringify({ supported: false, started: false, reason: 'exception' });
              }
            })();
        """.trimIndent()
    }

    /** Polled status. The payload rides along only once, and only on success. */
    fun buildStatusScript(): String = """
        (function() {
          try {
            var s = window.$STATE_KEY;
            if (!s) return JSON.stringify({ done: true, ok: false, error: 'no_state', payload: '' });
            var done = s.done === true;
            var ok = s.ok === true;
            return JSON.stringify({
              done: done,
              ok: ok,
              provider: s.provider || '',
              source: s.source || '',
              error: s.error || '',
              status: s.status || 0,
              inFlight: s.inFlight === true,
              frameSig: s.frameSig || '',
              payloadLength: (done && ok) ? String(s.payload || '').length : 0,
              payload: (done && ok) ? String(s.payload || '') : ''
            });
          } catch (e) {
            return JSON.stringify({ done: true, ok: false, error: 'status_exception', payload: '' });
          }
        })();
    """.trimIndent()

    /**
     * Turns one status read into a transcript, or null when the data layer could not answer. Null is the
     * whole contract: the caller then runs exactly the path it ran before this round.
     */
    fun parseStatus(
        rawStatus: String?,
        providerId: String,
        providerLabel: String,
        fallbackUrl: String,
        fallbackTitle: String,
        timestampMs: Long = System.currentTimeMillis()
    ): ExtractedTranscript? {
        val mechanism = mechanismFor(providerId) ?: return null
        val unwrapped = unwrapJsString(rawStatus)
        if (unwrapped.isBlank() || unwrapped == "null") return null
        val status = runCatching { JSONObject(unwrapped) }.getOrNull() ?: return null
        if (!status.optBoolean("done") || !status.optBoolean("ok")) return null
        val payload = status.optString("payload")
        if (payload.isBlank() || payload.length > MAX_PAYLOAD_CHARS) return null
        val pageTitle = titleFromPayload(providerId, payload)
            ?: fallbackTitle.trim().ifBlank { providerLabel }

        if (mechanism == DataLayerMechanism.KIMI) {
            val counter = TranscriptIntegrity.BlockCounter()
            val messages = parseKimiListMessages(payload, counter)
            if (messages.isEmpty()) return null
            return buildTranscript(
                mechanism = mechanism,
                providerId = providerId,
                providerLabel = providerLabel,
                sourceUrl = fallbackUrl,
                pageTitle = pageTitle,
                messages = messages,
                timestampMs = timestampMs,
                integrity = counter.report()
            )
        }

        if (mechanism == DataLayerMechanism.GROK) {
            val counter = TranscriptIntegrity.BlockCounter()
            val messages = parseGrokResponses(payload, counter)
            if (messages.isEmpty()) return null
            return buildTranscript(
                mechanism = mechanism,
                providerId = providerId,
                providerLabel = providerLabel,
                sourceUrl = fallbackUrl,
                pageTitle = pageTitle,
                messages = messages,
                timestampMs = timestampMs,
                integrity = counter.report()
            )
        }

        if (mechanism == DataLayerMechanism.CHATGPT) {
            // The ChatGPT payload parser already existed in TranscriptExtractor, with the same story as
            // Claude's: the in-page tier built its messages in JavaScript, so the Kotlin parser had no
            // production caller. It has one now.
            return TranscriptExtractor.parseChatGptConversationJson(
                jsonText = payload,
                fallbackTitle = pageTitle,
                fallbackUrl = fallbackUrl,
                providerLabel = providerLabel,
                extractionTier = TIER,
                dataLayerSource = mechanism.label,
                timestampMs = timestampMs,
                blockCounter = TranscriptIntegrity.BlockCounter()
            )
        }

        if (mechanism == DataLayerMechanism.CLAUDE) {
            // Claude's payload parser already exists in TranscriptExtractor and had no production caller
            // until now: the in-page tier built its messages in JavaScript instead. It is used here for the
            // same reason DeepSeek's is - one parser, tested against recorded payloads, and the tier and the
            // reader that answered travel with the transcript.
            return TranscriptExtractor.parseClaudeConversationJson(
                jsonText = payload,
                fallbackTitle = pageTitle,
                fallbackUrl = fallbackUrl,
                providerLabel = providerLabel,
                extractionTier = TIER,
                dataLayerSource = mechanism.label,
                timestampMs = timestampMs
            )
        }

        if (mechanism == DataLayerMechanism.DEEPSEEK) {
            // The DeepSeek payload is the shape TranscriptExtractor's parser was written for. Since r291
            // the endpoint tier's own in-page branch is gone, so this is that parser's only production
            // caller; reusing it beats growing a second one, and only the label it reports changes.
            return TranscriptExtractor.parseDeepSeekHistoryJson(
                jsonText = payload,
                fallbackTitle = pageTitle,
                fallbackUrl = fallbackUrl,
                extractionTier = TIER,
                dataLayerSource = mechanism.label,
                blockCounter = TranscriptIntegrity.BlockCounter()
            )
        }

        // r375: a multi-frame read is counted before it is used, so a page that did not parse can be named in the
        // file rather than dropped from it.
        val geminiRead = if (mechanism == DataLayerMechanism.GEMINI) readGeminiPages(payload) else null

        val messages = when (mechanism) {
            // r360: the response may carry more than one frame; read all of them, not the first.
            DataLayerMechanism.GEMINI -> geminiRead?.messages ?: emptyList()
            DataLayerMechanism.HUGGINGCHAT -> parseHuggingChatConversation(payload)
            DataLayerMechanism.QWEN -> parseQwenChatHistory(payload)
            DataLayerMechanism.CHATHUB -> parseChatHubConversation(payload)
            DataLayerMechanism.PERPLEXITY -> parsePerplexityThread(payload)
            DataLayerMechanism.KIMI -> return null
            DataLayerMechanism.GROK -> return null
            DataLayerMechanism.CHATGPT -> return null
            DataLayerMechanism.CLAUDE -> return null
            DataLayerMechanism.DEEPSEEK -> return null
            DataLayerMechanism.QWEN -> return null
        }
        if (messages.isEmpty()) return null
        return buildTranscript(
            mechanism = mechanism,
            providerId = providerId,
            providerLabel = providerLabel,
            sourceUrl = fallbackUrl,
            pageTitle = pageTitle,
            messages = messages,
            timestampMs = timestampMs,
            // r375: a read that lost a page is written as partial, with the reason in the file itself.
            reachedHistoryBoundary = geminiRead?.isPartial != true,
            historyBoundaryNote = geminiRead?.takeIf { it.isPartial }?.let {
                lostPagesNote(providerLabel, it.lostPages, it.requested)
            },
            // r318: Gemini's positional batchexecute array and Perplexity's thread entries carry no block
            // taxonomy, so there is nothing to classify and the file says that instead of inventing blocks.
            integrityNote = TranscriptIntegrity.noTaxonomyLine(messages.size)
        )
    }

    /**
     * Why a status read did not become a transcript, in the words the diagnostic log uses. The reason comes
     * from the page when the page reported one, so a log line says "no_at_token" rather than "failed".
     */
    fun describeStatus(rawStatus: String?): String {
        val unwrapped = unwrapJsString(rawStatus)
        if (unwrapped.isBlank() || unwrapped == "null") return "no_status"
        val status = runCatching { JSONObject(unwrapped) }.getOrNull() ?: return "unreadable_status"
        if (!status.optBoolean("done")) return "not_finished"
        if (!status.optBoolean("ok")) {
            return "error:" + status.optString("error").ifBlank { "unknown" } +
                if (status.optInt("status", 0) > 0) " (http ${status.optInt("status", 0)})" else ""
        }
        val payloadLength = status.optInt("payloadLength", 0)
        if (payloadLength > MAX_PAYLOAD_CHARS) return "payload_too_large:$payloadLength"
        return "empty_payload"
    }

    /** The prefix [describeSkip] writes, so a reader can tell a skip from a status the page reported. */
    const val SKIP_PREFIX = "skipped:"

    /**
     * r384: the status of a read this build declined to start, in the same vocabulary as [describeStatus].
     *
     * `readPageDataLayer` returns before any poll when the page has no data layer, no conversation id, no `at`
     * token or no usable credential - and those four returns left `endpointStatus` null. The fallback then had no
     * reason to name and reported "no_status", which reads as "the page did not answer the read at all". That is
     * the opposite of what happened: the page answered, and this build could not start a read on it. Which of the
     * four it was is the whole answer to "why does endpoint mode drop me into scrolling", so it is recorded.
     */
    fun describeSkip(reason: String): String = SKIP_PREFIX + reason.trim().ifBlank { "unknown" }

    /**
     * r384: [describeStatus], plus - for Gemini - where its reader stopped when the payload held no turn.
     *
     * A payload that arrives and parses to nothing is the one Gemini failure that cannot be told from the outside.
     * Google changes the shape of the `hNvQHb` response, [parseGeminiPayload] checks every positional step and
     * therefore yields no messages rather than a wrong one, and the person was told "the endpoint read answered,
     * and it held no messages" - true, and useless. [describeGeminiShape] names the step, so the next report is one
     * line instead of another round of guessing.
     */
    fun describeStatusFor(providerId: String, rawStatus: String?): String {
        val base = describeStatus(rawStatus)
        if (base != "empty_payload") return base
        if (providerId.trim().lowercase() != "gemini") return base
        val payload = payloadOf(rawStatus)
        if (payload.isBlank()) return base
        return base + " shape=" + describeGeminiShape(payload)
    }

    /** The payload a status carried, or empty when it carried none. */
    fun payloadOf(rawStatus: String?): String {
        val unwrapped = unwrapJsString(rawStatus)
        if (unwrapped.isBlank() || unwrapped == "null") return ""
        val status = runCatching { JSONObject(unwrapped) }.getOrNull() ?: return ""
        return status.optString("payload")
    }

    /**
     * r384: where [parseGeminiPayload] stopped on a payload it could not turn into turns.
     *
     * The reader walks the response positionally - `payload[0]` is the turn list, `turn[2][0][0]` the user's text,
     * `turn[3][0]` the drafts - and every step is checked. A shape Google changed therefore yields no messages
     * rather than a wrong one, which is right, and leaves a capture that fell back to scrolling with no account of
     * why. This names the first step that did not match, and `ok:<n>` when the shape was fine and the turns simply
     * carried no text.
     */
    fun describeGeminiShape(payloadJson: String): String {
        val root = runCatching { JSONArray(payloadJson) }.getOrNull() ?: return "root_not_array"
        val turns = root.optJSONArray(0) ?: return "turns_not_array"
        if (turns.length() == 0) return "no_turns"
        var readable = 0
        for (index in 0 until turns.length()) {
            val turn = turns.optJSONArray(index) ?: continue
            val userText = stringAt(turn.optJSONArray(2)?.optJSONArray(0), 0)
            val candidate = pickGeminiCandidate(turn)
            if (userText.isNotBlank() || geminiCandidateText(candidate).isNotBlank()) readable++
        }
        return if (readable == 0) "no_readable_turns" else "ok:" + readable
    }

    /**
     * Gemini's read-chat payload, positionally: `payload[0]` is the turn list, newest first; a turn keeps
     * the user's text at `turn[2][0][0]` and its drafts at `turn[3][0]`, each draft holding the answer at
     * `draft[1][0]` (or, for a card, `draft[22][0]`), with a canvas document, when there is one, nested
     * somewhere under `draft[30]`. There are no field names to read, so every step is checked and a shape
     * that does not match yields no messages rather than a wrong one.
     */
    /**
     * r360: the read, which may arrive as one payload or as several pages.
     *
     * The page's own response can carry the conversation in more than one frame; each frame is one payload in
     * the shape [parseGeminiPayload] reads. A single payload is parsed exactly as before - the shape test is on
     * the first element being a string, which only the multi-frame form has.
     */
    fun parseGeminiPayloads(payloadJson: String): List<ExtractedMessage> =
        readGeminiPages(payloadJson).messages

    /**
     * r375: what a multi-frame read actually produced, so a page it could not read is not lost silently.
     *
     * A response may carry several frames (r360). Each frame is a page, and until now a page whose shape this reader
     * did not recognise contributed nothing and said nothing: the capture was built from the pages that did parse and
     * was written as a complete conversation. That is the silent truncation a very large chat is most exposed to,
     * because the more pages a read has, the likelier one of them is the odd one.
     *
     * [requested] counts the pages that carried content, [parsed] counts the pages that produced at least one turn.
     * A frame that is blank carries nothing, so it is not a page and is not counted - the reader skipped blanks before
     * this round too. A frame that carries content and yields no turn is a page lost, which is the case this counts.
     */
    data class PageRead(
        val requested: Int,
        val parsed: Int,
        val messages: List<ExtractedMessage>
    ) {
        val lostPages: Int get() = (requested - parsed).coerceAtLeast(0)
        val isPartial: Boolean get() = lostPages > 0
    }

    /** r375: the pages of a read, counted, with the turns they produced. */
    fun readGeminiPages(payloadJson: String): PageRead {
        val pages = runCatching { JSONArray(payloadJson) }.getOrNull()
            ?: return PageRead(requested = 1, parsed = 0, messages = emptyList())
        val multi = pages.length() > 0 && pages.opt(0) is String
        if (!multi) {
            val messages = parseGeminiPayload(payloadJson)
            return PageRead(requested = 1, parsed = if (messages.isEmpty()) 0 else 1, messages = messages)
        }
        var requested = 0
        var parsed = 0
        val pageMessages = ArrayList<List<ExtractedMessage>>()
        for (index in 0 until pages.length()) {
            val page = pages.optString(index)
            if (page.isBlank()) continue
            requested++
            val messages = parseGeminiPayload(page)
            if (messages.isEmpty()) continue
            parsed++
            pageMessages.add(messages)
        }
        return PageRead(requested = requested, parsed = parsed, messages = mergePages(pageMessages))
    }

    /**
     * r375: the sentence the saved file carries when a page could not be read.
     *
     * The file is what the library and the search read, so a capture that lost a page has to say so where the person
     * will still see it tomorrow - not only in a snackbar that is gone by then. It names how many pages were lost, how
     * many were asked for, and the provider, and it does not pretend to know which turns are missing.
     */
    fun lostPagesNote(providerLabel: String, lost: Int, requested: Int): String =
        lost.toString() + " of " + requested + " pages of this " + providerLabel +
            " conversation could not be read, so turns may be missing from this file."

    /**
     * r360: the pages in reading order, with nothing counted twice. r374: and with nothing merged that is not the
     * same turn.
     *
     * Each page is chronological on its own (the reader walks its turn list backwards). A response that carries
     * several pages carries the newest first, so the list is reversed before it is joined.
     *
     * r374 changed what counts as "the same turn". It used to be `role` plus the first 120 characters of the first
     * segment, and that key is wrong in both directions:
     *
     * - **too loose.** Two different turns from the same role that begin the same way - two answers opening with the
     *   same import block, two "Sure," replies - are one key, so the second is silently dropped and the capture is
     *   short by a turn while its header count (built from the merged list) still agrees with it.
     * - **too tight.** A turn cut in half at a page boundary is the same turn twice with different text, so neither
     *   key matches and the capture holds the turn twice.
     *
     * The identity is now the whole turn: role plus every segment's type and text. A turn that appears twice is kept
     * once. A turn that is one text being a prefix of the other - the boundary cut, which can only happen between the
     * last turn kept and the first turn of the next page - is kept once, in the earlier position, with the longer
     * text. The prefix rule needs the shorter side to be at least [MIN_STRADDLE_CHARS], so a short "Yes" followed by
     * "Yes, and here is why" stays two turns.
     *
     * Pages are still joined in the order the reader produced them; a page that arrives out of order cannot be
     * detected here, because a page carries no position of its own, and the report says so rather than pretending
     * otherwise.
     */
    fun mergePages(pages: List<List<ExtractedMessage>>): List<ExtractedMessage> {
        if (pages.isEmpty()) return emptyList()
        if (pages.size == 1) return pages.first()
        val seen = HashSet<String>()
        val out = ArrayList<ExtractedMessage>()
        for (page in pages.reversed()) {
            page.forEachIndexed { position, message ->
                val key = turnKey(message)
                if (seen.contains(key)) return@forEachIndexed
                val previous = out.lastOrNull()
                if (previous != null && position == 0 && continuesEachOther(previous, message)) {
                    // One turn cut at the page boundary: keep the longer text, where the turn already sits.
                    if (turnText(message).length > turnText(previous).length) {
                        out[out.size - 1] = message
                        seen.remove(turnKey(previous))
                        seen.add(key)
                    }
                    return@forEachIndexed
                }
                seen.add(key)
                out.add(message)
            }
        }
        return out
    }

    /** A turn's identity: its role and every segment, not a prefix of one. */
    private fun turnKey(message: ExtractedMessage): String =
        message.role + "|" + message.segments.joinToString("\u0000") { it.type + "\u0001" + it.content }

    /** r389: shared with [com.multiai.browser.scraper.GeminiTranscriptStream], which applies the same merge. */
    internal fun turnText(message: ExtractedMessage): String =
        message.segments.joinToString("\n") { it.content }

    /**
     * Whether two turns are one turn cut at a page boundary: same role, and one text a prefix of the other, with the
     * shorter side long enough that a coincidence is unlikely.
     */
    /** r389: shared with [com.multiai.browser.scraper.GeminiTranscriptStream], which applies the same merge. */
    internal fun continuesEachOther(first: ExtractedMessage, second: ExtractedMessage): Boolean {
        if (first.role != second.role) return false
        val a = turnText(first)
        val b = turnText(second)
        if (a.isEmpty() || b.isEmpty()) return false
        val shorter = if (a.length <= b.length) a else b
        if (shorter.length < MIN_STRADDLE_CHARS) return false
        return a.startsWith(b) || b.startsWith(a)
    }

    /** The shortest text that can be treated as one half of a turn cut at a page boundary. */
    private const val MIN_STRADDLE_CHARS = 40

    /**
     * r360: one page of this provider's history, in messages.
     *
     * The Gemini read-conversation request asks for 1000 turns (`[cid, 1000, null, 1, ...]`) and the server
     * answers with 100 of them, which is 200 messages - the number the phone reported. A read that stops exactly
     * on that boundary is one page, not the conversation, and the save sentence says so instead of presenting it
     * as the whole chat.
     */
    const val GEMINI_PAGE_MESSAGES = 200

    fun looksLikeOnePage(providerId: String, messageCount: Int): Boolean =
        mechanismFor(providerId) == DataLayerMechanism.GEMINI && messageCount == GEMINI_PAGE_MESSAGES

    /**
     * r386: the cursor for the next page of a Gemini conversation, or null when this was the last one.
     *
     * The response body is a JSON array: `[0]` is the turn list and `[1]` is the continuation cursor, a string that
     * the next request carries back in slot 2 of its `f.req` argument. Absent or empty means there is no older
     * history - that is the provider's own end signal, not a guess. Two independent implementations of this RPC read
     * it at index 1 (Gemini Conversation Exporter, userscript 588720, `parseHistoryPage`; Export All Chats,
     * userscript 588990, `detailNextPageToken`), and the request shape both of them send is the one above with the
     * cursor in slot 2.
     *
     * A number or an object at that index is not a cursor, and a reader that coerced one would send garbage on the
     * next request, so anything that is not a non-blank string is null.
     */
    fun geminiCursor(payloadJson: String): String? {
        val root = runCatching { JSONArray(payloadJson) }.getOrNull() ?: return null
        if (root.length() == 0) return null
        // r387: the payload reaches this reader in **two** shapes and r386 only knew one of them. The page script
        // hands over `JSON.stringify(collected)`, where `collected` is the list of `wrb.fr` bodies - so a response
        // with one frame arrives as `["[turns,cursor]"]`, an array whose first element is a **string**. r386 read
        // index 1 of that outer array, which for the ordinary one-frame response does not exist, so every capture
        // concluded "no cursor" and therefore "complete". That is the silent wrong answer this round exists to end.
        if (root.opt(0) is String) {
            var found: String? = null
            for (index in 0 until root.length()) {
                val page = root.optString(index)
                if (page.isBlank()) continue
                val body = runCatching { JSONArray(page) }.getOrNull() ?: continue
                val candidate = body.opt(1) as? String
                // The deepest page wins: frames arrive newest first, so the last body's cursor is the one that
                // points at the oldest history read so far.
                if (!candidate.isNullOrBlank()) found = candidate.trim()
            }
            return found
        }
        val cursor = root.opt(1) as? String ?: return null
        return cursor.trim().ifBlank { null }
    }

    /** r387: the shape of a Gemini payload, as one line, for the ledger and the diagnostic log. */
    fun geminiPayloadShape(payloadJson: String): String {
        val root = runCatching { JSONArray(payloadJson) }.getOrNull() ?: return "root_not_array"
        if (root.length() == 0) return "empty_array"
        if (root.opt(0) is String) {
            val body = runCatching { JSONArray(root.optString(0)) }.getOrNull() ?: return "pages=" + root.length() + ",inner_not_array"
            val turns = body.optJSONArray(0)?.length() ?: -1
            return "pages=" + root.length() + ",turns=" + turns + ",idx1=" + describeJsonSlot(body.opt(1))
        }
        val turns = root.optJSONArray(0)?.length() ?: -1
        return "pages=1,turns=" + turns + ",idx1=" + describeJsonSlot(root.opt(1))
    }

    /** r387: what sits in a payload slot, named rather than printed - the slot's content is the conversation. */
    private fun describeJsonSlot(value: Any?): String = when {
        value == null || value == JSONObject.NULL -> "absent"
        value is String -> if (value.isBlank()) "blank_string" else "string"
        value is JSONArray -> "array"
        value is JSONObject -> "object"
        else -> "other"
    }

    /** r386: a page that was read and produced a payload. */
    const val GEMINI_STOP_OK = "ok"

    /** r386: the provider said there is no older history. The only ending that is not a shortfall. */
    const val GEMINI_STOP_END = "end"

    /** r386: the provider handed back the cursor we just sent, so it is not advancing. */
    const val GEMINI_STOP_REPEATED_CURSOR = "repeated_cursor"

    /** r386: a page arrived with a cursor but no turns. */
    const val GEMINI_STOP_EMPTY_PAGE = "empty_page"

    /** r386: the runaway guard. Not a size limit - a conversation would have to be absurd to reach it. */
    const val GEMINI_STOP_PAGE_CAP = "page_cap"

    /** r386: the run reached this build's total budget. */
    const val GEMINI_STOP_CHAR_CAP = "char_cap"

    /** r386: the person stopped it. */
    const val GEMINI_STOP_CANCELLED = "cancelled"

    /** r387: a full page arrived with no cursor, so completeness could not be confirmed either way. */
    const val GEMINI_STOP_UNVERIFIED_END = "unverified_end"

    /** r387: what a first page is allowed to conclude about completeness. */
    enum class GeminiEnding {
        /** A cursor came back: there is older history and the run continues. */
        CONTINUE,

        /** The response carried no cursor and the page was not full: the provider has nothing older to give. */
        COMPLETE,

        /** The response carried no cursor on a **full** page: truncation and completeness look identical here. */
        UNVERIFIED
    }

    /**
     * r387: whether a first page may be called the whole conversation.
     *
     * The rule this replaces was "no cursor means done", which is a conclusion drawn from an absence the code had
     * not verified - and his seven-month conversation came back as exactly 200 messages with no cursor, which is
     * either a coincidence or a truncation. A conversation that ends on exactly the page boundary cannot be told
     * from one that was cut there, so it is not called complete:
     *
     * - a cursor means [GeminiEnding.CONTINUE], always;
     * - no cursor and a page that is **not** full means [GeminiEnding.COMPLETE], because the provider returned less
     *   than it could have and had nothing more to give;
     * - no cursor on a full page means [GeminiEnding.UNVERIFIED], and the file says so in words rather than claiming
     *   a completeness it cannot prove.
     *
     * The page boundary is [GEMINI_PAGE_MESSAGES], the number the phone itself reported for a full page.
     */
    fun geminiEnding(messageCount: Int, hasCursor: Boolean): GeminiEnding = when {
        hasCursor -> GeminiEnding.CONTINUE
        messageCount >= GEMINI_PAGE_MESSAGES -> GeminiEnding.UNVERIFIED
        else -> GeminiEnding.COMPLETE
    }

    /**
     * r386: the most pages one run will fetch.
     *
     * 1,000 pages is 100,000 turns at the 100 turns a page the server answers with. He asked for the maximum, and
     * the point of this number is that the page count is **not** what stops a normal run: a conversation would have
     * to hold a hundred thousand turns to reach it, which is two orders of magnitude past the seven-month chat that
     * started this round. What stops a run in practice is [GEMINI_MAX_TRANSCRIPT_CHARS] or the provider's own cursor.
     * Reaching this one means something is wrong - a cursor that never ends - and the file and the ledger say so.
     */
    const val GEMINI_MAX_PAGES = 1_000

    /**
     * r388: the most **transcript text** one run will keep, in characters, across all pages.
     *
     * r386 counted raw payload characters, and a raw Gemini payload is roughly twenty times the text it carries:
     * JSON scaffolding, per-turn metadata, candidate arrays, the parts of a frame the reader never keeps. His
     * seven-month conversation stopped after 7 pages and 1,394 messages at a 31,000,000-character budget - a fifth
     * of the conversation, at a number that looked like a size limit but measured packaging.
     *
     * The budget now counts what is actually kept - the characters of every parsed turn's text, which is the size of
     * the file a person ends up holding - so the number means something a person can reason about, and so it is
     * also the number that governs the memory the accumulated messages take.
     *
     * r389: raised to 100,000,000 because he asked for it, and made safe by the writing rather than by the number.
     * Until r389 the budget was only half of the limit: every parsed turn was held in memory and joined into one
     * Markdown string at the end, so a hundred million characters cost two hundred megabytes of UTF-16 before the
     * join and twice that during it - Android kills the process long before the budget is reached. The turns are now
     * written to the file as they are accepted ([com.multiai.browser.scraper.GeminiTranscriptStream]) and what stays
     * in memory is one page plus one undecided turn, so this number no longer decides the peak; the per-page guard
     * [MAX_PAYLOAD_CHARS] does, and it stays exactly where it is.
     *
     * 100,000,000 characters of transcript text is roughly twelve times the text of his seven-month conversation, so
     * it is a guard against a runaway rather than a limit he is expected to meet.
     */
    const val GEMINI_MAX_TRANSCRIPT_CHARS = 100_000_000

    /**
     * r389b: what a file says when the capture reached the conversation's own beginning.
     *
     * The provider's response carrying no page marker is evidence, not a limit, so this is a statement of fact and
     * not a warning - and it is written into the header above the metadata fields, where a reader looks for the
     * file's own verdict. [com.multiai.browser.data.export.BulkExport.assess] recognises this exact sentence and
     * answers `complete`; a file carrying no note at all still answers `unknown`, because a file that says nothing
     * and a file that is whole look the same from the inside.
     */
    const val GEMINI_END_NOTE = "This capture reached the beginning of the conversation: the provider's own " +
        "response carried no page marker, so there is no older history to read."

    /**
     * r388: the size of what a run has kept, in characters - every segment of every parsed turn.
     *
     * The same measure the budget is in, so the ledger, the header and the stop can never describe three different
     * quantities. Segments are where a turn's text lives; role names and block markers are not text the person keeps.
     */
    fun transcriptChars(messages: List<ExtractedMessage>): Int =
        messages.sumOf { message -> message.segments.sumOf { it.content.length } }

    /**
     * r386: the pause between two page requests.
     *
     * Each page is a POST from a phone against a service that is not ours. 400 ms is the same order as the app's
     * other pacing, it keeps a 1,000-page run under seven minutes of waiting, and it means a long capture looks like
     * a person reading rather than a burst.
     */
    const val GEMINI_PAGE_PACING_MS = 400L

    /**
     * r386: why a run stopped, in words a person reads rather than in the token the ledger records.
     *
     * The status vocabulary is exact and unfriendly on purpose - it is what the log and the tests use. This is the
     * same fact said to the person holding the phone, and the two are deliberately derived from one input so they
     * cannot disagree about which ending happened.
     */
    fun geminiStopReason(stop: String): String = when {
        stop == GEMINI_STOP_PAGE_CAP ->
            "it reached its own guard of " + GEMINI_MAX_PAGES + " pages, which no ordinary conversation reaches, " +
                "so a page marker that never ended is what stopped it"
        stop == GEMINI_STOP_CHAR_CAP ->
            "the conversation passed this build's budget of " + GEMINI_MAX_TRANSCRIPT_CHARS +
                " characters of transcript text"
        stop == GEMINI_STOP_REPEATED_CURSOR ->
            "the provider sent back the page marker it had just been given, so reading stopped instead of looping"
        stop == GEMINI_STOP_EMPTY_PAGE ->
            "a page came back with a page marker and no turns"
        stop == GEMINI_STOP_CANCELLED -> "you stopped it"
        stop == GEMINI_STOP_UNVERIFIED_END ->
            "the response carried no page marker on a page that was exactly full, so the app could not confirm " +
                "whether older history exists"
        stop.startsWith("error:http") ->
            "the provider refused the request for the next page (" +
                stop.removePrefix("error:").substringBefore(' ').replace("http_", "HTTP ") + ")"
        stop.startsWith("error:") -> "the request for the next page failed"
        stop.startsWith("stalled_silent:") ->
            "the page stopped answering for " +
                ((stop.substringAfter(':').toLongOrNull() ?: 0L) / 1000L) + " seconds"
        stop.startsWith("stalled_idle:") ->
            "the page answered but nothing of its own was running for " +
                ((stop.substringAfter(':').toLongOrNull() ?: 0L) / 1000L) + " seconds"
        stop.startsWith(SKIP_PREFIX) ->
            "the page did not hand over what the read needs (" + stop.removePrefix(SKIP_PREFIX) + ")"
        stop == "empty_payload" -> "the page answered with no payload"
        stop == "no_status" -> "the page did not answer"
        // An unknown code is said as it is: inventing a friendly sentence for a status this build has never seen
        // would hide the one piece of information that makes it diagnosable.
        else -> "the next page could not be read (" + stop + ")"
    }

    /**
     * r386: what the saved file says when the run stopped before the provider said it was done.
     *
     * His condition, at 254683420: if the chat is not saved in full, the file has to say what *was* saved. So the
     * sentence carries all four facts a person needs before they read the transcript - that this is a partial
     * capture, how many pages and messages are in it, which end is missing, and why it stopped in words. It goes
     * through the same mechanism every other partial capture uses (`historyBoundaryNote` into the file's header and
     * `partialNote` onto the capture strip), so there is one place in this app that says a file is partial.
     *
     * Null only for [GEMINI_STOP_END], and only because that ending is the one that is *proof* of completeness: the
     * provider's own response carried no cursor, which means it has no older history to give. Every other ending,
     * including a run of one page, is a partial capture and says so - the file never claims completeness it cannot
     * prove.
     */
    fun geminiStopNote(providerLabel: String, pages: Int, messages: Int, stop: String): String? {
        if (stop == GEMINI_STOP_END) return null
        if (stop == GEMINI_STOP_UNVERIFIED_END) {
            // r387: not "partial" and not "complete" - the one honest sentence for a page that ends exactly on the
            // boundary with nothing to say whether there was more.
            return "This capture may be incomplete. It holds " + messages + " messages, which is exactly one full " +
                "page of this " + providerLabel + " conversation, and " + geminiStopReason(stop) +
                ". It may be the whole conversation or it may be truncated; the app does not claim it is complete."
        }
        val pageWord = if (pages == 1) "page" else "pages"
        return "This is a partial capture. Read " + pages + " " + pageWord + " (" + messages + " messages) of this " +
            providerLabel + " conversation and stopped because " + geminiStopReason(stop) + ". The older turns are " +
            "not in this file; what is here is the newest end of the conversation."
    }

    /**
     * r386: the transcript for a run of pages, merged and built once at the end.
     *
     * [pages] is every page's messages in the order they were read (newest page first), which is the order
     * [mergePages] expects. The note from [geminiStopNote] goes into the file, so a capture that stopped at a limit
     * reads as partial rather than as the whole conversation.
     */
    fun buildGeminiTranscript(
        providerId: String,
        providerLabel: String,
        sourceUrl: String,
        pageTitle: String,
        timestampMs: Long,
        pages: List<List<ExtractedMessage>>,
        stop: String,
        lostPages: Int,
        requestedPages: Int
    ): ExtractedTranscript? {
        val merged = mergePages(pages)
        if (merged.isEmpty()) return null
        val stopNote = geminiStopNote(providerLabel, pages.size, merged.size, stop)
        val lostNote = if (lostPages > 0) lostPagesNote(providerLabel, lostPages, requestedPages) else null
        val note = listOfNotNull(stopNote, lostNote).joinToString(" ").ifBlank { null }
        // r389b: the one ending that is evidence rather than a shortfall says so in the file.
        val endNote = if (stop == GEMINI_STOP_END) GEMINI_END_NOTE else null
        return buildTranscript(
            mechanism = DataLayerMechanism.GEMINI,
            providerId = providerId,
            providerLabel = providerLabel,
            sourceUrl = sourceUrl,
            pageTitle = pageTitle,
            messages = merged,
            timestampMs = timestampMs,
            integrityNote = TranscriptIntegrity.noTaxonomyLine(merged.size),
            reachedHistoryBoundary = note == null,
            historyBoundaryNote = note
        )
    }

    fun parseGeminiPayload(payloadJson: String): List<ExtractedMessage> {
        val root = runCatching { JSONArray(payloadJson) }.getOrNull() ?: return emptyList()
        val turns = root.optJSONArray(0) ?: return emptyList()
        val messages = mutableListOf<ExtractedMessage>()
        for (index in turns.length() - 1 downTo 0) {
            val turn = turns.optJSONArray(index) ?: continue
            val userText = stringAt(turn.optJSONArray(2)?.optJSONArray(0), 0)
            if (userText.isNotBlank()) {
                val segments = segmentsOf(userText)
                if (segments.isNotEmpty()) messages.add(ExtractedMessage(role = "user", segments = segments))
            }
            val candidate = pickGeminiCandidate(turn)
            var modelText = stripGeminiArtifactUrls(geminiCandidateText(candidate))
            val canvas = geminiCanvasDocument(candidate)
            if (canvas.isNotBlank()) {
                modelText = if (modelText.isBlank()) {
                    canvas
                } else {
                    modelText.trimEnd() + "\n\n**Canvas document:**\n\n" + canvas
                }
            }
            if (modelText.isNotBlank()) {
                val segments = segmentsOf(modelText)
                if (segments.isNotEmpty()) messages.add(ExtractedMessage(role = "assistant", segments = segments))
            }
        }
        return messages
    }

    /** One Kimi message as the wire carries it: an id, a parent, its children, a role and content blocks. */
    private class KimiNode(
        val id: String,
        val parentId: String,
        val children: List<String>,
        val role: String,
        val blocks: JSONArray
    )

    /**
     * Kimi's read: a paginated list of messages, newest first, which is a tree rather than a list.
     *
     * The rule is ophel's (`kimi-history-export.ts:503-615`, GPL-3.0, facts only): the active conversation is
     * the chain from the newest leaf up through `parentId` to the root, reversed. A page whose messages carry
     * no parents pointing at other messages is a flat list and is simply reversed, because the wire order is
     * newest first. When a parent in the chain is missing the branch cannot be trusted, so nothing is
     * returned and the DOM path runs rather than a conversation being exported with its early turns cut off.
     *
     * A user turn is the text of its `text` blocks. An assistant turn is its `text` blocks in order; a
     * `think` block is the model's reasoning, which is not part of what the user read, and file and image
     * blocks are not rendered this round.
     */
    fun parseKimiListMessages(
        jsonText: String,
        blockCounter: TranscriptIntegrity.BlockCounter? = null
    ): List<ExtractedMessage> {
        val root = runCatching { JSONObject(jsonText) }.getOrNull() ?: return emptyList()
        val chatId = root.optString("chat_id").trim()
        val raw = root.optJSONArray("messages") ?: return emptyList()
        val nodes = mutableListOf<KimiNode>()
        for (index in 0 until raw.length()) {
            val obj = raw.optJSONObject(index) ?: continue
            val id = obj.optString("id").trim()
            if (id.isBlank()) continue
            val children = mutableListOf<String>()
            val childArray = obj.optJSONArray("childrenMessageIds")
            if (childArray != null) {
                for (childIndex in 0 until childArray.length()) {
                    childArray.optString(childIndex).trim().takeIf { it.isNotBlank() }?.let { children.add(it) }
                }
            }
            nodes.add(
                KimiNode(
                    id = id,
                    parentId = obj.optString("parentId").trim(),
                    children = children,
                    role = obj.optString("role").trim().lowercase(),
                    blocks = obj.optJSONArray("blocks") ?: JSONArray()
                )
            )
        }
        if (nodes.isEmpty()) return emptyList()
        val branch = kimiActiveBranch(nodes, chatId) ?: return emptyList()
        val messages = mutableListOf<ExtractedMessage>()
        for (node in branch) {
            if (node.role != "user" && node.role != "assistant") continue
            val text = buildString {
                for (index in 0 until node.blocks.length()) {
                    val block = node.blocks.optJSONObject(index) ?: continue
                    blockCounter?.record(ProviderBlockClassifier.kimi(block), node.id)
                    if (block.has("think")) continue
                    val textBlock = block.optJSONObject("text") ?: continue
                    // r337: only a string is text; the source keeps only a string (kimi-history-export.ts:527).
                    val content = stringField(textBlock, "content").trim()
                    if (content.isBlank()) continue
                    if (isNotEmpty()) append("\n\n")
                    append(content)
                }
            }.trim()
            if (text.isBlank()) continue
            val segments = segmentsOf(text)
            if (segments.isNotEmpty()) {
                messages.add(ExtractedMessage(role = node.role, segments = segments))
            }
        }
        return messages
    }

    /**
     * The active branch, oldest first, or null when it cannot be resolved. Mirrors ophel's walk: the newest
     * message is the seed, it descends to the last recorded child, then climbs `parentId` to the root.
     */
    private fun kimiActiveBranch(nodes: List<KimiNode>, chatId: String): List<KimiNode>? {
        val byId = nodes.associateBy { it.id }
        val isRootParent = { parent: String -> parent.isBlank() || (chatId.isNotBlank() && parent == chatId) }
        if (nodes.none { !isRootParent(it.parentId) }) {
            // A flat list: the wire order is newest first.
            return nodes.reversed()
        }
        // r316 fix: seed from a node that has no child present in the payload - that is what "newest"
        // means in this wire format - and fall back to the first only when every node has a child. Seeding
        // from nodes.first() alone silently returned one message whenever the payload was not newest-first.
        // r316 fix: the seed is the first node with no child present in the payload - the wire is newest
        // first, so that is the newest leaf. Falling back to nodes.first() alone was wrong in the other
        // direction: it picked an abandoned branch when the newest node was not first in the array.
        var leaf = nodes.firstOrNull { node -> node.children.none { byId.containsKey(it) } } ?: nodes.first()
        val down = mutableSetOf<String>()
        while (true) {
            if (!down.add(leaf.id)) return null
            var next: KimiNode? = null
            for (index in leaf.children.indices.reversed()) {
                val candidate = byId[leaf.children[index]]
                if (candidate != null) {
                    next = candidate
                    break
                }
            }
            if (next == null) break
            leaf = next
        }
        val chain = mutableListOf<KimiNode>()
        val up = mutableSetOf<String>()
        var cursor: KimiNode? = leaf
        while (cursor != null) {
            if (!up.add(cursor.id)) return null
            chain.add(cursor)
            val parent = cursor.parentId
            if (isRootParent(parent)) break
            cursor = byId[parent] ?: return null
        }
        chain.reverse()
        return chain
    }

    /**
     * Grok's read: `responses` is a flat list, each item either a turn or a control/partial record.
     *
     * The classification is promptfold's (`grok-api.ts:37-70`): an item with `isControl` or `partial` is not
     * part of the conversation; the user's text is `query` (falling back to `message`) and the answer's is
     * `message` (falling back to `query`); the assistant's sender value on the wire is `grok`, not
     * `assistant`, so anything that is not `human` is the assistant. Items are ordered by `createTime` when
     * the payload carries one, and left in wire order when it does not.
     */
    fun parseGrokResponses(
        jsonText: String,
        blockCounter: TranscriptIntegrity.BlockCounter? = null
    ): List<ExtractedMessage> {
        val root = runCatching { JSONObject(jsonText) }.getOrNull() ?: return emptyList()
        val responses = root.optJSONArray("responses") ?: return emptyList()
        val ordered = mutableListOf<JSONObject>()
        for (index in 0 until responses.length()) {
            responses.optJSONObject(index)?.let { ordered.add(it) }
        }
        if (ordered.any { it.optString("createTime").isNotBlank() }) {
            val sorted = ordered.sortedBy { grokCreateTimeMillis(it.optString("createTime")) }
            ordered.clear()
            ordered.addAll(sorted)
        }
        val messages = mutableListOf<ExtractedMessage>()
        for (item in ordered) {
            blockCounter?.record(ProviderBlockClassifier.grok(item), item.optString("id"))
            if (item.optBoolean("isControl", false) || item.optBoolean("partial", false)) continue
            val isUser = item.optString("sender").lowercase() == "human"
            // r337: only a string is a turn. `optString` would hand back an object's own text as the user's
            // words; the source keeps only a string (grok-api.ts:59). The documented fallback survives a
            // non-string primary, which the source's `??` would not.
            val text = if (isUser) {
                stringField(item, "query").ifBlank { stringField(item, "message") }
            } else {
                stringField(item, "message").ifBlank { stringField(item, "query") }
            }.trim()
            if (text.isBlank()) continue
            val segments = segmentsOf(text)
            if (segments.isNotEmpty()) {
                messages.add(ExtractedMessage(role = if (isUser) "user" else "assistant", segments = segments))
            }
        }
        return messages
    }

    /** Epoch millis from a Grok `createTime`, or 0 when it is missing or unreadable. */
    private fun grokCreateTimeMillis(raw: String): Long {
        if (raw.isBlank()) return 0L
        return runCatching {
            java.time.Instant.parse(raw.trim()).toEpochMilli()
        }.getOrElse {
            runCatching {
                java.time.OffsetDateTime.parse(raw.trim()).toInstant().toEpochMilli()
            }.getOrDefault(0L)
        }
    }

    /**
     * Perplexity's thread read: `chat_messages` (or `entries`) hold either one message each, with the
     * role in `sender`/`role`, or one entry that packs the query and the answer together. Source cards
     * live in their own arrays and are appended to the answer, because they are content the user saw.
     */
    fun parsePerplexityThread(jsonText: String): List<ExtractedMessage> {
        val root = runCatching { JSONObject(jsonText) }.getOrNull() ?: return emptyList()
        val entries = root.optJSONArray("chat_messages") ?: root.optJSONArray("entries") ?: return emptyList()
        val messages = mutableListOf<ExtractedMessage>()
        for (index in 0 until entries.length()) {
            val entry = entries.optJSONObject(index) ?: continue
            val query = perplexityQueryText(entry)
            if (query.isNotBlank()) {
                val segments = segmentsOf(query)
                if (segments.isNotEmpty()) messages.add(ExtractedMessage(role = "user", segments = segments))
            }
            val body = (perplexityBodyText(entry) + perplexitySourcesBlock(entry)).trim()
            if (body.isBlank() || body == query) continue
            val role = if (perplexityRole(entry) == "user") "user" else "assistant"
            val segments = segmentsOf(body)
            if (segments.isNotEmpty()) messages.add(ExtractedMessage(role = role, segments = segments))
        }
        return messages
    }

    /**
     * r336: a field's value only when the wire sent a string.
     *
     * `optString` turns any other JSON value into its own text - an array becomes `[hello, world]` - and that
     * text then enters the transcript as something the user never read. The source this reader is taken from
     * refuses the non-string instead (`hf-chat-api.ts:45` for `content`, `:50` for `title`, both
     * `typeof value === "string" ? ... : ""`). This audit found the divergence on the HuggingChat reader; the
     * Grok and Kimi readers still coerce, which the r336 report names rather than fixes.
     */
    private fun stringField(obj: JSONObject, key: String): String =
        (obj.opt(key) as? String) ?: ""

    /**
     * r326: HuggingFace Chat (chat-ui), from promptfold's `hf-chat-api.ts` (MIT, b3a5b949).
     *
     * The payload is `{title, messages:[{from:"user"|"assistant"|"system", content}]}`; the v2 route wraps the
     * same object in superjson, so `json` is unwrapped when it is there (`hf-chat-api.ts:40`). System turns
     * are skipped and empty content is dropped, which is that file's rule (`:44-46`). There is no block
     * taxonomy in this payload - a message is a string - so the caller writes the no-taxonomy line rather than
     * inventing blocks to count.
     */
    fun parseHuggingChatConversation(jsonText: String): List<ExtractedMessage> {
        val root = runCatching { JSONObject(jsonText) }.getOrNull() ?: return emptyList()
        val body = root.optJSONObject("json") ?: root
        val messages = body.optJSONArray("messages") ?: return emptyList()
        val out = mutableListOf<ExtractedMessage>()
        for (i in 0 until messages.length()) {
            val item = messages.optJSONObject(i) ?: continue
            val from = item.optString("from")
            if (from == "system") continue
            // r336: only a string is a message. The source drops anything else (`hf-chat-api.ts:45`).
            val text = stringField(item, "content").trim()
            if (text.isEmpty()) continue
            out.add(
                ExtractedMessage(
                    role = if (from == "user") "user" else "assistant",
                    segments = segmentsOf(text)
                )
            )
        }
        return out
    }

    /**
     * r337: ChatHub (app.chathub.gg) keeps the conversation in the browser's own storage, so the payload is
     * what the page script read out of IndexedDB: `{history_id, title, conversations:[{botId, messages}]}`.
     *
     * A stored message is `{schemaVersion:2, payload:{id, role, metadata, parts}}` where `parts` holds
     * `{type:"text", text}` entries beside tool and file parts, and an older message is `{id, author, text}`
     * with `author` the user's own name for their turn and the bot id for the model's
     * (conversation-Cjzoj4LK.js, the two normalisers there). Only text parts are kept: a tool part is not
     * something the user read.
     *
     * Each bot's thread is stored separately, so the turns come out grouped by bot rather than interleaved;
     * the payload carries no cross-bot ordering to merge them by. That is the format's own shape.
     */
    fun parseChatHubConversation(jsonText: String): List<ExtractedMessage> {
        val root = runCatching { JSONObject(jsonText) }.getOrNull() ?: return emptyList()
        val conversations = root.optJSONArray("conversations") ?: return emptyList()
        val out = mutableListOf<ExtractedMessage>()
        for (index in 0 until conversations.length()) {
            val conversation = conversations.optJSONObject(index) ?: continue
            val messages = conversation.optJSONArray("messages") ?: continue
            for (messageIndex in 0 until messages.length()) {
                val raw = messages.optJSONObject(messageIndex) ?: continue
                // schemaVersion 2 wraps the message; anything else is the older flat shape.
                val stored = raw.optJSONObject("payload") ?: raw
                val role = chatHubRole(stored) ?: continue
                val text = chatHubText(stored)
                if (text.isBlank()) continue
                val segments = segmentsOf(text)
                if (segments.isNotEmpty()) out.add(ExtractedMessage(role = role, segments = segments))
            }
        }
        return out
    }

    /** `role` on a stored message, or the older `author`: the user is `user`, any bot id is the assistant. */
    private fun chatHubRole(stored: JSONObject): String? {
        when (stringField(stored, "role").trim().lowercase()) {
            "user" -> return "user"
            "assistant" -> return "assistant"
        }
        val author = stringField(stored, "author").trim()
        if (author.isEmpty()) return null
        return if (author == "user") "user" else "assistant"
    }

    /** The text parts in order, or the older single `text` field when there are no parts. */
    private fun chatHubText(stored: JSONObject): String {
        val builder = StringBuilder()
        val parts = stored.optJSONArray("parts")
        if (parts != null) {
            for (index in 0 until parts.length()) {
                val part = parts.optJSONObject(index) ?: continue
                if (stringField(part, "type") != "text") continue
                val text = stringField(part, "text").trim()
                if (text.isEmpty()) continue
                if (builder.isNotEmpty()) builder.append("\n\n")
                builder.append(text)
            }
        }
        if (builder.isEmpty()) builder.append(stringField(stored, "text").trim())
        return builder.toString().trim()
    }

    /**
     * r330: Qwen Studio's history, from the payload the page script builds out of
     * `GET /api/v2/chats/<id>?direction=up&limit=100[&cursor=]` (ophel `qwen-studio.ts:1667-1685`, GPL-3.0,
     * commit cc7decd3).
     *
     * The payload is `{messages: {id: message}, currentId}`, with `message = {id, role, content,
     * reasoning_content, parentId, files, content_list, timestamp}` (`:158-167`). The active branch is walked
     * from `currentId` to a `parentId: null` root (`qwen-studio-history-outline.ts:75-95`): a missing parent, a
     * cycle or a message without a `parentId` means the history cannot be proved complete, and the reader gives
     * nothing rather than a truncated chain - the DOM path then runs.
     *
     * Assistant text follows `:1750-1815`: the `content_list` phases except `thinking_summary`, `image_gen`,
     * `image_gen_tool` and `code_interpreter`, then `content` when it is not already one of them. A user turn is
     * `content` plus its attachment names (`:1734-1748` attaches them; the names are all this reader keeps).
     */
    fun parseQwenChatHistory(jsonText: String): List<ExtractedMessage> {
        val root = runCatching { JSONObject(jsonText) }.getOrNull() ?: return emptyList()
        val messages = root.optJSONObject("messages") ?: return emptyList()
        val currentId = root.optString("currentId").trim()
        if (currentId.isEmpty()) return emptyList()

        val chain = mutableListOf<JSONObject>()
        val seen = mutableSetOf<String>()
        var cursor: String? = currentId
        while (true) {
            val id = cursor ?: return emptyList()
            if (!seen.add(id)) return emptyList()
            val message = messages.optJSONObject(id) ?: return emptyList()
            chain.add(message)
            if (!message.has("parentId")) return emptyList()
            val parent = message.opt("parentId")
            if (parent == null || parent === JSONObject.NULL) break
            val parentId = parent as? String
            if (parentId.isNullOrBlank()) return emptyList()
            cursor = parentId
        }
        chain.reverse()

        val out = mutableListOf<ExtractedMessage>()
        for (message in chain) {
            val role = message.optString("role")
            if (role != "user" && role != "assistant") continue
            val text = if (role == "assistant") qwenAssistantText(message) else qwenUserText(message)
            if (text.isBlank()) continue
            out.add(ExtractedMessage(role = role, segments = segmentsOf(text)))
        }
        return out
    }

    /** The assistant's answer without its thinking, image and tool phases (ophel `qwen-studio.ts:1750-1815`). */
    private fun qwenAssistantText(message: JSONObject): String {
        val blocks = mutableListOf<String>()
        val phases = message.optJSONArray("content_list")
        if (phases != null) {
            for (i in 0 until phases.length()) {
                val phase = phases.optJSONObject(i) ?: continue
                val name = phase.optString("phase")
                if (name == "thinking_summary" || name == "image_gen" || name == "image_gen_tool" ||
                    name == "code_interpreter"
                ) {
                    continue
                }
                val content = phase.optString("content").trim()
                if (content.isNotEmpty()) blocks.add(content)
            }
        }
        val plain = message.optString("content").trim()
        if (plain.isNotEmpty() && !blocks.contains(plain)) blocks.add(plain)
        return blocks.joinToString("\n\n")
    }

    /** A user turn: its text and the names of what was attached (ophel `qwen-studio.ts:1734-1748`). */
    private fun qwenUserText(message: JSONObject): String {
        val body = message.optString("content").trim()
        val files = message.optJSONArray("files") ?: return body
        val names = (0 until files.length()).mapNotNull { index ->
            files.optJSONObject(index)?.optString("name")?.trim()?.takeIf { it.isNotEmpty() }
        }
        if (names.isEmpty()) return body
        val attachments = names.joinToString("\n") { name -> "- Attachment: " + name }
        return if (body.isEmpty()) attachments else body + "\n\n" + attachments
    }

    /** The provider's title when the payload carries one, so the file is named after the conversation. */
    fun titleFromPayload(providerId: String, payload: String): String? {
        val mechanism = mechanismFor(providerId) ?: return null
        return when (mechanism) {
            DataLayerMechanism.PERPLEXITY ->
                runCatching { JSONObject(payload).optString("title").trim() }.getOrNull()?.takeIf { it.isNotBlank() }
            DataLayerMechanism.DEEPSEEK ->
                runCatching {
                    JSONObject(payload).optJSONObject("data")
                        ?.optJSONObject("biz_data")
                        ?.optJSONObject("chat_session")
                        ?.optString("title")
                        ?.trim()
                }.getOrNull()?.takeIf { it.isNotBlank() && it != "Untitled Chat" }
            // Kimi's payload carries no title; the page's own document title is the only source, and the
            // caller's label is the fallback.
            DataLayerMechanism.KIMI -> null
            DataLayerMechanism.GROK ->
                runCatching { JSONObject(payload).optString("title").trim() }.getOrNull()
                    ?.takeIf { it.isNotBlank() }
            // ChatGPT's and Claude's titles come from the payload itself (`title`, `name`), which their
            // parsers read.
            DataLayerMechanism.CHATGPT -> null
            DataLayerMechanism.CLAUDE -> null
            DataLayerMechanism.GEMINI -> null
            // HuggingFace Chat's payload carries `title`; the source reads it the same way (promptfold
            // hf-chat-api.ts:50), and its own blank-title fallback is the caller's job here.
            DataLayerMechanism.HUGGINGCHAT ->
                runCatching {
                    val root = JSONObject(payload)
                    // The v2 route wraps the conversation in superjson, so the title is one level down there.
                    stringField(root.optJSONObject("json") ?: root, "title").trim()
                }.getOrNull()?.takeIf { it.isNotBlank() }
            // The merged payload carries only the message map and currentId; the chat's title was on the page's
            // own response, which this reader does not keep.
            DataLayerMechanism.QWEN -> null
            // ChatHub's title sits on the history record the reader returns beside the conversations.
            DataLayerMechanism.CHATHUB ->
                runCatching { stringField(JSONObject(payload), "title").trim() }.getOrNull()
                    ?.takeIf { it.isNotBlank() }
        }
    }

    private fun buildTranscript(
        mechanism: DataLayerMechanism,
        providerId: String,
        providerLabel: String,
        sourceUrl: String,
        pageTitle: String,
        messages: List<ExtractedMessage>,
        timestampMs: Long,
        /** r318: the block-level report, when the reader that produced these messages counted blocks. */
        integrity: TranscriptIntegrity.Report? = null,
        /** r318: the line for a payload with no block taxonomy at all. */
        integrityNote: String? = null,
        /** r375: false when the read lost a page, so the file says it is short instead of reading as complete. */
        reachedHistoryBoundary: Boolean = true,
        /** r375: why it is short, when it is. */
        historyBoundaryNote: String? = null,
        /** r389b: evidence that the read reached the conversation's beginning, when it did. */
        endNote: String? = null
    ): ExtractedTranscript {
        val codeBlockCount = messages.sumOf { message -> message.segments.count { it.type == "code" } }
        val markdown = TranscriptExtractor.formatTranscriptMarkdown(
            providerLabel = providerLabel,
            sourceUrl = sourceUrl,
            pageTitle = pageTitle,
            messages = messages,
            timestampMs = timestampMs,
            extractionTier = TIER,
            usedHeuristicFallback = false,
            dataLayerSource = mechanism.label,
            // r315: the only flow that saves a file reaches this tier through ENDPOINT_ONLY, and the file
            // says so. The fan-out compare path also reads here but never writes a file.
            captureMode = CaptureRoute.MODE_PAGE_DATA,
            integrity = integrity,
            integrityNote = integrityNote,
            reachedHistoryBoundary = reachedHistoryBoundary,
            historyBoundaryNote = historyBoundaryNote,
            endNote = endNote
        )
        return ExtractedTranscript(
            providerId = providerId,
            providerLabel = providerLabel,
            sourceUrl = sourceUrl,
            pageTitle = pageTitle,
            messages = messages,
            codeBlockCount = codeBlockCount,
            markdownContent = markdown,
            usedHeuristicFallback = false,
            extractionTier = TIER,
            dataLayerSource = mechanism.label,
            // r377: the file's own sentence, kept on the transcript so the screen that saves it shows the same words.
            partialNote = historyBoundaryNote
        )
    }

    private fun pickGeminiCandidate(turn: JSONArray): JSONArray? {
        val candidates = turn.optJSONArray(3)?.optJSONArray(0) ?: return null
        for (index in 0 until candidates.length()) {
            val candidate = candidates.optJSONArray(index) ?: continue
            if (geminiCandidateText(candidate).isNotBlank()) return candidate
        }
        return candidates.optJSONArray(0)
    }

    private fun geminiCandidateText(candidate: JSONArray?): String {
        if (candidate == null) return ""
        val primary = stringAt(candidate.optJSONArray(1), 0)
        if (primary.isNotBlank() && !primary.startsWith("http://googleusercontent.com/card_content")) return primary
        val card = stringAt(candidate.optJSONArray(22), 0)
        return card.ifBlank { primary }
    }

    /**
     * Google writes generated-image placeholders into the resolved text as a bare URL on its own line.
     * They are not content the user wrote or read, so they are removed rather than exported.
     */
    private fun stripGeminiArtifactUrls(text: String): String =
        GEMINI_ARTIFACT_URL_REGEX.replace(text, "").trim()

    /** The canvas / immersive document body: the longest string anywhere under `draft[30]`. */
    private fun geminiCanvasDocument(candidate: JSONArray?): String {
        val block = candidate?.opt(30) ?: return ""
        val text = deepestString(block).trim()
        return if (text.length > CANVAS_MIN_CHARS) text else ""
    }

    private fun deepestString(value: Any?): String {
        return when (value) {
            is String -> value
            is JSONArray -> {
                var best = ""
                for (index in 0 until value.length()) {
                    val candidate = deepestString(value.opt(index))
                    if (candidate.length > best.length) best = candidate
                }
                best
            }
            is JSONObject -> {
                var best = ""
                val keys = value.keys()
                while (keys.hasNext()) {
                    val candidate = deepestString(value.opt(keys.next()))
                    if (candidate.length > best.length) best = candidate
                }
                best
            }
            else -> ""
        }
    }

    private fun perplexityRole(entry: JSONObject): String {
        val raw = (entry.opt("sender") as? String ?: entry.opt("role") as? String).orEmpty().lowercase()
        return if (raw == "user" || raw == "human") "user" else "assistant"
    }

    private fun perplexityQueryText(entry: JSONObject): String {
        val flat = entry.opt("query") as? String
        if (!flat.isNullOrBlank()) return flat.trim()
        val nested = entry.optJSONObject("query")?.opt("text") as? String
        return nested?.trim().orEmpty()
    }

    private fun perplexityBodyText(entry: JSONObject): String {
        val flat = listOf("text", "content", "answer")
            .firstNotNullOfOrNull { key -> (entry.opt(key) as? String)?.takeIf { it.isNotBlank() } }
        if (!flat.isNullOrBlank()) return flat.trim()
        val answer = entry.optJSONObject("answer") ?: return ""
        val nested = (answer.opt("text") as? String)?.takeIf { it.isNotBlank() }
            ?: (answer.opt("answer") as? String)?.takeIf { it.isNotBlank() }
        return nested?.trim().orEmpty()
    }

    private fun perplexitySourcesBlock(entry: JSONObject): String {
        val seen = LinkedHashSet<String>()
        val lines = mutableListOf<String>()
        for (key in PERPLEXITY_SOURCE_KEYS) {
            val array = entry.optJSONArray(key) ?: continue
            for (index in 0 until array.length()) {
                val item = array.opt(index)
                val url = when (item) {
                    is String -> item
                    is JSONObject -> (item.opt("url") as? String) ?: (item.opt("link") as? String)
                    else -> null
                }?.trim().orEmpty()
                if (url.isBlank() || !seen.add(url)) continue
                val title = (item as? JSONObject)?.let { obj ->
                    (obj.opt("title") as? String) ?: (obj.opt("name") as? String)
                }?.trim().takeUnless { it.isNullOrBlank() } ?: url
                lines.add("- $title: $url")
            }
        }
        return if (lines.isEmpty()) "" else "\n\nSources:\n" + lines.joinToString("\n")
    }

    private fun segmentsOf(text: String): List<TranscriptSegment> =
        TranscriptExtractor.splitMarkdownIntoSegments(text)

    private fun stringAt(array: JSONArray?, index: Int): String =
        (array?.opt(index) as? String)?.trim().orEmpty()

    private fun unwrapJsString(raw: String?): String {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty() || trimmed == "null") return ""
        if (trimmed.length >= 2 && trimmed.startsWith("\"") && trimmed.endsWith("\"")) {
            return runCatching { JSONObject("{\"v\":$trimmed}").getString("v") }.getOrDefault(trimmed)
        }
        return trimmed
    }

    private const val CANVAS_MIN_CHARS = 60
    private val GEMINI_ARTIFACT_URL_REGEX = Regex("http://googleusercontent\\.com/\\w+/\\d+\\n*")
    private val PERPLEXITY_SOURCE_KEYS = listOf("search_results", "web_results", "sources", "citations")
}
