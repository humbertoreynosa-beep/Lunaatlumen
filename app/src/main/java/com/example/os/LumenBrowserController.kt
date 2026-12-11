package com.example.os

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import kotlin.coroutines.resume

data class BrowserSessionState(
    val isOpen: Boolean = false,
    val currentUrl: String = "https://example.com",
    val pageTitle: String = "",
    val isLoading: Boolean = false,
    val progress: Int = 0,
    val canGoBack: Boolean = false,
    val canGoForward: Boolean = false,
    val lastDomSummary: String = "",
    val lastDomText: String = "",
    val lastLinks: List<Map<String, String>> = emptyList(),
    val errorMessage: String? = null,
    val lastActionSummary: String? = null
) {
    fun toMap(): Map<String, Any?> = mapOf(
        "ok" to true,
        "is_open" to isOpen,
        "url" to currentUrl,
        "title" to pageTitle,
        "is_loading" to isLoading,
        "progress" to progress,
        "can_go_back" to canGoBack,
        "can_go_forward" to canGoForward,
        "dom_text" to lastDomText.take(6_000),
        "links" to lastLinks.take(30),
        "error_message" to errorMessage,
        "last_action" to lastActionSummary
    )
}

interface LumenBrowserHost {
    fun loadUrl(url: String)
    fun goBack(): Boolean
    fun goForward(): Boolean
    fun reload()
    fun scrollBy(dyPx: Int)
    fun evaluateScript(script: String, onResult: (String?) -> Unit)
}

/**
 * Coordinates the interactive in-app WebView browser plugin and programmatic DOM automation
 * (open URL, back/forward/reload, extract DOM, click, fill form inputs, scroll).
 */
class LumenBrowserController {
    private val _state = MutableStateFlow(BrowserSessionState())
    val state: StateFlow<BrowserSessionState> = _state.asStateFlow()

    @Volatile
    private var host: LumenBrowserHost? = null

    fun attachHost(browserHost: LumenBrowserHost) {
        host = browserHost
    }

    fun detachHost(browserHost: LumenBrowserHost) {
        if (host === browserHost) {
            host = null
        }
    }

    fun updateFromWebView(
        url: String? = null,
        title: String? = null,
        isLoading: Boolean? = null,
        progress: Int? = null,
        canGoBack: Boolean? = null,
        canGoForward: Boolean? = null,
        errorMessage: String? = null
    ) {
        _state.update { prev ->
            prev.copy(
                currentUrl = url?.takeIf { it.isNotBlank() } ?: prev.currentUrl,
                pageTitle = title ?: prev.pageTitle,
                isLoading = isLoading ?: prev.isLoading,
                progress = progress ?: prev.progress,
                canGoBack = canGoBack ?: prev.canGoBack,
                canGoForward = canGoForward ?: prev.canGoForward,
                errorMessage = errorMessage
            )
        }
    }

    fun normalizeBrowserUrl(rawUrl: String): String? {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return null
        val candidate = if ("://" !in trimmed) "https://$trimmed" else trimmed
        val lower = candidate.lowercase()
        return if (lower.startsWith("https://") || lower.startsWith("http://")) {
            candidate
        } else {
            null
        }
    }

    fun openUrl(rawUrl: String? = null): Map<String, Any?> {
        val target = rawUrl?.trim()?.takeIf { it.isNotEmpty() }
        val normalized = if (target != null) {
            normalizeBrowserUrl(target) ?: return mapOf(
                "ok" to false,
                "error_code" to "INVALID_BROWSER_URL",
                "error_message" to "Blocked URL '$rawUrl'. In-app browser only opens http:// or https:// URLs."
            )
        } else {
            _state.value.currentUrl.ifBlank { "https://example.com" }
        }
        _state.update {
            it.copy(
                isOpen = true,
                currentUrl = normalized,
                errorMessage = null,
                lastActionSummary = "Opened $normalized in Luna Browser"
            )
        }
        host?.loadUrl(normalized)
        return _state.value.toMap() + ("summary" to "Opened $normalized in in-app browser")
    }

    fun close(): Map<String, Any?> {
        _state.update { it.copy(isOpen = false, lastActionSummary = "Closed Luna Browser") }
        return _state.value.toMap() + ("summary" to "Closed in-app browser")
    }

    suspend fun control(
        action: String,
        url: String? = null,
        target: String? = null,
        value: String? = null,
        scrollY: Int? = null
    ): Map<String, Any?> {
        val act = action.trim().lowercase()
        return when (act) {
            "status" -> _state.value.toMap() + ("summary" to "Browser ${if (_state.value.isOpen) "open at ${_state.value.currentUrl}" else "closed"}")
            "open", "navigate", "goto" -> openUrl(url)
            "close" -> close()
            "back" -> withContext(Dispatchers.Main.immediate) {
                if (!_state.value.isOpen) {
                    return@withContext mapOf("ok" to false, "error_code" to "BROWSER_CLOSED", "error_message" to "In-app browser is not open.")
                }
                val wentBack = host?.goBack() ?: false
                _state.update { it.copy(lastActionSummary = if (wentBack) "Navigated back" else "No browser history to go back") }
                _state.value.toMap() + mapOf("ok" to wentBack, "summary" to (_state.value.lastActionSummary ?: "Back"))
            }
            "forward" -> withContext(Dispatchers.Main.immediate) {
                if (!_state.value.isOpen) {
                    return@withContext mapOf("ok" to false, "error_code" to "BROWSER_CLOSED", "error_message" to "In-app browser is not open.")
                }
                val wentFwd = host?.goForward() ?: false
                _state.update { it.copy(lastActionSummary = if (wentFwd) "Navigated forward" else "No forward browser history") }
                _state.value.toMap() + mapOf("ok" to wentFwd, "summary" to (_state.value.lastActionSummary ?: "Forward"))
            }
            "reload", "refresh" -> withContext(Dispatchers.Main.immediate) {
                if (!_state.value.isOpen) openUrl(null)
                host?.reload()
                _state.update { it.copy(lastActionSummary = "Reloaded ${_state.value.currentUrl}") }
                _state.value.toMap() + ("summary" to "Reloaded ${_state.value.currentUrl}")
            }
            "scroll" -> withContext(Dispatchers.Main.immediate) {
                if (!_state.value.isOpen) {
                    return@withContext mapOf("ok" to false, "error_code" to "BROWSER_CLOSED", "error_message" to "In-app browser is not open.")
                }
                val dy = scrollY ?: 520
                host?.scrollBy(dy)
                _state.update { it.copy(lastActionSummary = "Scrolled page by ${dy}px") }
                _state.value.toMap() + ("summary" to "Scrolled browser by ${dy}px")
            }
            "extract_dom", "inspect" -> extractDom()
            "click" -> clickElement(target.orEmpty())
            "fill", "type" -> fillInput(target.orEmpty(), value.orEmpty())
            else -> mapOf(
                "ok" to false,
                "error_code" to "UNKNOWN_BROWSER_ACTION",
                "error_message" to "Unknown browser action '$action'. Use open, close, back, forward, reload, extract_dom, click, fill, scroll, status."
            )
        }
    }

    suspend fun extractDom(): Map<String, Any?> {
        if (!_state.value.isOpen) {
            return mapOf(
                "ok" to false,
                "error_code" to "BROWSER_CLOSED",
                "error_message" to "In-app browser is closed. Open a URL first."
            )
        }
        val activeHost = host
        if (activeHost == null) {
            return _state.value.toMap() + ("summary" to "Browser metadata returned (WebView surface detached)")
        }
        val script = """
            (function() {
              try {
                var links = Array.from(document.querySelectorAll('a[href]')).slice(0, 30).map(function(a) {
                  return { text: (a.innerText || a.textContent || '').trim().slice(0, 100), href: a.href || '' };
                });
                var inputs = Array.from(document.querySelectorAll('input, textarea, button, [role="button"]')).slice(0, 25).map(function(el) {
                  return {
                    tag: el.tagName.toLowerCase(),
                    type: el.getAttribute('type') || '',
                    name: el.getAttribute('name') || el.id || '',
                    placeholder: el.getAttribute('placeholder') || el.getAttribute('aria-label') || '',
                    text: (el.innerText || el.value || '').trim().slice(0, 80)
                  };
                });
                var text = (document.body && document.body.innerText ? document.body.innerText : '').trim().slice(0, 8000);
                return JSON.stringify({ title: document.title || '', url: location.href || '', text: text, links: links, controls: inputs });
              } catch (e) {
                return JSON.stringify({ error: String(e) });
              }
            })();
        """.trimIndent()
        val raw = evalJsWithTimeout(activeHost, script)
            ?: return _state.value.toMap() + ("summary" to "Browser open at ${_state.value.currentUrl} (DOM extract timed out)")

        val parsed = runCatching {
            val trimmed = raw.trim()
            val unquoted = if (trimmed.startsWith("\"") && trimmed.endsWith("\"")) {
                JSONObject("{\"v\":$trimmed}").getString("v")
            } else {
                trimmed
            }
            JSONObject(unquoted)
        }.getOrNull() ?: return _state.value.toMap() + ("raw_dom" to raw)

        val domText = parsed.optString("text", "")
        val linksArr = parsed.optJSONArray("links")
        val parsedLinks = buildList {
            if (linksArr != null) {
                for (i in 0 until linksArr.length()) {
                    val o = linksArr.optJSONObject(i) ?: continue
                    add(mapOf("text" to o.optString("text"), "href" to o.optString("href")))
                }
            }
        }
        val controlsArr = parsed.optJSONArray("controls")
        val parsedControls = buildList {
            if (controlsArr != null) {
                for (i in 0 until controlsArr.length()) {
                    val o = controlsArr.optJSONObject(i) ?: continue
                    add(
                        mapOf(
                            "tag" to o.optString("tag"),
                            "type" to o.optString("type"),
                            "name" to o.optString("name"),
                            "placeholder" to o.optString("placeholder"),
                            "text" to o.optString("text")
                        )
                    )
                }
            }
        }
        val title = parsed.optString("title", _state.value.pageTitle)
        val href = parsed.optString("url", _state.value.currentUrl)
        _state.update {
            it.copy(
                currentUrl = href.ifBlank { it.currentUrl },
                pageTitle = title.ifBlank { it.pageTitle },
                lastDomText = domText,
                lastDomSummary = "${title.ifBlank { href }} (${domText.length} chars, ${parsedLinks.size} links, ${parsedControls.size} controls)",
                lastLinks = parsedLinks,
                lastActionSummary = "Extracted DOM from $href"
            )
        }
        return _state.value.toMap() + mapOf(
            "controls" to parsedControls,
            "summary" to "Extracted live DOM from '${title.ifBlank { href }}' (${domText.length} chars)"
        )
    }

    suspend fun clickElement(target: String): Map<String, Any?> {
        if (!_state.value.isOpen) {
            return mapOf("ok" to false, "error_code" to "BROWSER_CLOSED", "error_message" to "In-app browser is closed.")
        }
        val clean = target.trim()
        if (clean.isEmpty()) {
            return mapOf("ok" to false, "error_code" to "MISSING_TARGET", "error_message" to "Provide a CSS selector or visible button/link text to click.")
        }
        val activeHost = host
            ?: return mapOf("ok" to false, "error_code" to "HOST_DETACHED", "error_message" to "Browser surface is not attached yet.")
        val q = JSONObject.quote(clean)
        val script = """
            (function() {
              var query = $q;
              var el = null;
              try { el = document.querySelector(query); } catch (e) {}
              if (!el) {
                var needle = query.toLowerCase();
                var all = Array.from(document.querySelectorAll('a, button, input[type=submit], input[type=button], [role=button], [onclick]'));
                el = all.find(function(n) {
                  var txt = (n.innerText || n.textContent || n.getAttribute('aria-label') || n.value || '').trim().toLowerCase();
                  return txt === needle || txt.indexOf(needle) !== -1;
                });
              }
              if (!el) return JSON.stringify({ clicked: false, reason: 'No element matched ' + query });
              el.scrollIntoView({ behavior: 'auto', block: 'center' });
              el.click();
              return JSON.stringify({ clicked: true, label: (el.innerText || el.getAttribute('aria-label') || el.tagName).trim().slice(0, 80) });
            })();
        """.trimIndent()
        val raw = evalJsWithTimeout(activeHost, script)
        val obj = parseJsJsonResult(raw)
        val ok = obj?.optBoolean("clicked", false) ?: false
        val label = obj?.optString("label", clean).orEmpty()
        _state.update { it.copy(lastActionSummary = if (ok) "Clicked '$label' in browser" else "Browser element '$clean' not found") }
        return if (ok) {
            _state.value.toMap() + ("summary" to "Clicked '$label' in browser")
        } else {
            mapOf(
                "ok" to false,
                "error_code" to "ELEMENT_NOT_FOUND",
                "error_message" to (obj?.optString("reason") ?: "Could not find browser element '$clean'")
            )
        }
    }

    suspend fun fillInput(target: String, value: String): Map<String, Any?> {
        if (!_state.value.isOpen) {
            return mapOf("ok" to false, "error_code" to "BROWSER_CLOSED", "error_message" to "In-app browser is closed.")
        }
        val activeHost = host
            ?: return mapOf("ok" to false, "error_code" to "HOST_DETACHED", "error_message" to "Browser surface is not attached yet.")
        val qTarget = JSONObject.quote(target.trim())
        val qVal = JSONObject.quote(value)
        val script = """
            (function() {
              var query = $qTarget;
              var val = $qVal;
              var el = null;
              if (query) {
                try { el = document.querySelector(query); } catch (e) {}
              }
              if (!el) {
                var needle = query.toLowerCase();
                var inputs = Array.from(document.querySelectorAll('input:not([type=hidden]), textarea, select, [contenteditable="true"]'));
                el = inputs.find(function(n) {
                  if (!needle) return true;
                  var hay = [n.id, n.name, n.getAttribute('placeholder'), n.getAttribute('aria-label'), n.getAttribute('type')].join(' ').toLowerCase();
                  return hay.indexOf(needle) !== -1;
                });
              }
              if (!el) return JSON.stringify({ filled: false, reason: 'No input matched ' + query });
              el.focus();
              if (el.isContentEditable) {
                el.innerText = val;
              } else {
                el.value = val;
              }
              el.dispatchEvent(new Event('input', { bubbles: true }));
              el.dispatchEvent(new Event('change', { bubbles: true }));
              return JSON.stringify({ filled: true, target: (el.name || el.id || el.getAttribute('placeholder') || el.tagName) });
            })();
        """.trimIndent()
        val raw = evalJsWithTimeout(activeHost, script)
        val obj = parseJsJsonResult(raw)
        val ok = obj?.optBoolean("filled", false) ?: false
        val fieldName = obj?.optString("target", target).orEmpty()
        _state.update { it.copy(lastActionSummary = if (ok) "Filled '$fieldName' in browser" else "Browser input '$target' not found") }
        return if (ok) {
            _state.value.toMap() + ("summary" to "Entered text into '$fieldName' in browser")
        } else {
            mapOf(
                "ok" to false,
                "error_code" to "INPUT_NOT_FOUND",
                "error_message" to (obj?.optString("reason") ?: "No matching input field for '$target'")
            )
        }
    }

    private suspend fun evalJsWithTimeout(activeHost: LumenBrowserHost, script: String): String? =
        withTimeoutOrNull(4_000L) {
            withContext(Dispatchers.Main.immediate) {
                suspendCancellableCoroutine { cont ->
                    activeHost.evaluateScript(script) { res ->
                        if (cont.isActive) cont.resume(res)
                    }
                }
            }
        }

    private fun parseJsJsonResult(raw: String?): JSONObject? {
        if (raw.isNullOrBlank()) return null
        return runCatching {
            val trimmed = raw.trim()
            val unquoted = if (trimmed.startsWith("\"") && trimmed.endsWith("\"")) {
                JSONObject("{\"v\":$trimmed}").getString("v")
            } else {
                trimmed
            }
            JSONObject(unquoted)
        }.getOrNull()
    }
}
