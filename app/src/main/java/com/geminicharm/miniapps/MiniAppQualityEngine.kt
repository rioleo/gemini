package com.geminicharm.miniapps

import com.geminicharm.model.LunaMiniApp
import com.geminicharm.safety.LunaSafetyGuard
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class MiniAppValidationResult(
    val valid: Boolean,
    val issues: List<String> = emptyList(),
    val effectiveUsesCamera: Boolean = false,
    val capabilities: List<String> = emptyList(),
    val controlLabels: List<String> = emptyList()
)

data class MiniAppInspectionReport(
    val id: String,
    val title: String,
    val iconEmoji: String,
    val summary: String,
    val usesCamera: Boolean,
    val isBuiltIn: Boolean,
    val isCurrentlyOpen: Boolean,
    val createdAt: String,
    val codeLengthChars: Int,
    val capabilities: List<String>,
    val controls: List<String>,
    val savedData: Map<String, String>,
    val runtimeErrors: List<String>,
    val healthCheckPassed: Boolean,
    val healthIssues: List<String>
)

/**
 * Functional quality validator, capability/insight introspector, and sandboxed WebView
 * runtime harness builder for Gemini Luna Mini-Apps.
 */
object MiniAppQualityEngine {

    private val externalScriptRegex = Regex(
        """<script\b[^>]*\bsrc\s*=\s*["']?\s*(?:https?:|//|[^"'\s>]+)""",
        setOf(RegexOption.IGNORE_CASE)
    )

    private val externalStylesheetRegex = Regex(
        """<link\b[^>]*\bhref\s*=\s*["']?\s*(?:https?:|//)""",
        setOf(RegexOption.IGNORE_CASE)
    )

    private val externalImgRegex = Regex(
        """<img\b[^>]*\bsrc\s*=\s*["']?\s*(?:https?:|//)""",
        setOf(RegexOption.IGNORE_CASE)
    )

    private val cssExternalImportRegex = Regex(
        """@import\s+(?:url\s*\(\s*)?["']?\s*(?:https?:|//)""",
        setOf(RegexOption.IGNORE_CASE)
    )

    private val placeholderPatterns = listOf(
        Regex("""//\s*(?:todo|fixme)\b""", RegexOption.IGNORE_CASE) to "Contains unresolved TODO/FIXME stub comment",
        Regex("""/\*\s*(?:todo|fixme)\b""", RegexOption.IGNORE_CASE) to "Contains unresolved TODO/FIXME block comment",
        Regex("""\bcoming\s+soon\b""", RegexOption.IGNORE_CASE) to "Contains 'coming soon' placeholder text",
        Regex("""\bnot\s+implemented(?:\s+yet)?\b""", RegexOption.IGNORE_CASE) to "Contains 'not implemented' stub",
        Regex("""\bplaceholder\s+(?:implementation|logic|handler|function|data)\b""", RegexOption.IGNORE_CASE) to "Contains placeholder implementation stub"
    )

    private val scriptOpenRegex = Regex("""<script\b[^>]*>""", RegexOption.IGNORE_CASE)
    private val scriptCloseRegex = Regex("""</script\s*>""", RegexOption.IGNORE_CASE)
    private val scriptBlockRegex = Regex("""<script\b[^>]*>([\s\S]*?)</script\s*>""", RegexOption.IGNORE_CASE)

    private val inlineHandlerRegex = Regex(
        """\bon(?:click|change|input|submit|keydown|keyup)\s*=\s*["']\s*([A-Za-z_$][A-Za-z0-9_$]*)\s*\(""",
        RegexOption.IGNORE_CASE
    )

    private val buttonLabelRegex = Regex(
        """<button\b[^>]*>([\s\S]*?)</button\s*>""",
        RegexOption.IGNORE_CASE
    )

    private val htmlTagStripRegex = Regex("""<[^>]+>""")

    private val builtInGlobalCalls = setOf(
        "alert", "confirm", "prompt", "setTimeout", "setInterval", "clearTimeout", "clearInterval",
        "parseInt", "parseFloat", "Number", "String", "Boolean", "Array", "Object", "Date", "Math",
        "JSON", "console", "window", "document", "history", "location", "Luna", "this", "event",
        "encodeURIComponent", "decodeURIComponent"
    )

    fun validateMiniApp(
        html: String,
        declaredUsesCamera: Boolean = false
    ): MiniAppValidationResult {
        val issues = mutableListOf<String>()

        val safetyAudit = LunaSafetyGuard.auditMiniAppCode(html)
        if (!safetyAudit.safe) {
            issues.add(safetyAudit.reason ?: "Failed AI safety audit")
        }

        if (html.isBlank()) {
            return MiniAppValidationResult(valid = false, issues = issues.ifEmpty { listOf("HTML code is empty") })
        }

        // 1. Disallow external network dependencies that silently break offline under strict CSP
        if (externalScriptRegex.containsMatchIn(html)) {
            issues.add("External <script src=...> is blocked offline; inline all JavaScript inside <script> tags.")
        }
        if (externalStylesheetRegex.containsMatchIn(html)) {
            issues.add("External <link href=...> stylesheet/font is blocked offline; inline all CSS inside <style>.")
        }
        if (externalImgRegex.containsMatchIn(html)) {
            issues.add("External <img src=...> URLs are blocked offline; use inline SVG, Canvas, emoji, or data: URIs.")
        }
        if (cssExternalImportRegex.containsMatchIn(html)) {
            issues.add("External CSS @import URL is blocked offline; inline all styles.")
        }

        // 2. Check HTML structure & truncation
        val openScripts = scriptOpenRegex.findAll(html).count()
        val closeScripts = scriptCloseRegex.findAll(html).count()
        if (openScripts != closeScripts) {
            issues.add("Mismatched <script> tags (opened=$openScripts, closed=$closeScripts) — code may be truncated.")
        }
        if (openScripts == 0) {
            issues.add("Mini-App has no <script> block; include working interactive JavaScript logic.")
        }
        val lower = html.lowercase(Locale.US)
        if (lower.contains("<html") && !lower.contains("</html>")) {
            issues.add("Missing closing </html> tag — generated output appears truncated.")
        }
        if (!lower.contains("<button") && !lower.contains("<input") && !lower.contains("<canvas") && !lower.contains("addeventlistener")) {
            issues.add("Mini-App lacks interactive controls (<button>, <input>, <canvas>, or event listeners).")
        }

        // 3. Reject placeholder stubs
        for ((regex, msg) in placeholderPatterns) {
            if (regex.containsMatchIn(html)) {
                issues.add(msg)
            }
        }

        // 4. Inspect script blocks for balanced syntax and wired inline handlers
        val allScriptText = scriptBlockRegex.findAll(html).joinToString("\n") { it.groupValues[1] }
        if (allScriptText.isNotBlank()) {
            checkBalancedJsDelimiters(allScriptText)?.let { issues.add(it) }

            val missingHandlers = findMissingInlineHandlers(html, allScriptText)
            if (missingHandlers.isNotEmpty()) {
                issues.add("Inline event handler(s) reference undefined function(s): ${missingHandlers.joinToString(", ")}")
            }
        }

        val usesVisionCall = allScriptText.contains("seeAndAsk") || html.contains("seeAndAsk")
        val effectiveUsesCamera = declaredUsesCamera || usesVisionCall

        val capabilities = detectCapabilities(html, allScriptText, effectiveUsesCamera)
        val controlLabels = extractControlLabels(html)

        return MiniAppValidationResult(
            valid = issues.isEmpty(),
            issues = issues,
            effectiveUsesCamera = effectiveUsesCamera,
            capabilities = capabilities,
            controlLabels = controlLabels
        )
    }

    /**
     * Scans JS source (skipping single/double/template strings and line/block comments)
     * to catch truncated scripts or mismatched braces/parentheses/brackets.
     */
    internal fun checkBalancedJsDelimiters(js: String): String? {
        val stack = ArrayDeque<Char>()
        var i = 0
        val n = js.length
        while (i < n) {
            val c = js[i]
            val next = if (i + 1 < n) js[i + 1] else '\u0000'

            // Line comment
            if (c == '/' && next == '/') {
                i += 2
                while (i < n && js[i] != '\n') i++
                continue
            }
            // Block comment
            if (c == '/' && next == '*') {
                i += 2
                while (i + 1 < n && !(js[i] == '*' && js[i + 1] == '/')) i++
                if (i + 1 >= n) return "Unclosed /* block comment in <script>."
                i += 2
                continue
            }
            // Quoted string or template literal
            if (c == '\'' || c == '"' || c == '`') {
                val quote = c
                i++
                var closed = false
                while (i < n) {
                    val sc = js[i]
                    if (sc == '\\') {
                        i += 2
                        continue
                    }
                    if (sc == quote) {
                        closed = true
                        i++
                        break
                    }
                    if (quote != '`' && sc == '\n') {
                        return "Unclosed string literal in <script>."
                    }
                    i++
                }
                if (!closed) return "Unclosed string/template literal in <script>."
                continue
            }
            // Simple regex literal heuristic: '/' after operator/delimiter/start (not closing ident/number/')'/']')
            if (c == '/' && isRegexStartContext(js, i)) {
                i++
                var inCharClass = false
                var closed = false
                while (i < n) {
                    val rc = js[i]
                    if (rc == '\\') {
                        i += 2
                        continue
                    }
                    if (rc == '[') inCharClass = true
                    else if (rc == ']') inCharClass = false
                    else if (rc == '/' && !inCharClass) {
                        closed = true
                        i++
                        break
                    } else if (rc == '\n') {
                        break
                    }
                    i++
                }
                if (closed) continue
            }

            when (c) {
                '{', '(', '[' -> stack.addLast(c)
                '}' -> if (stack.isEmpty() || stack.removeLast() != '{') return "Mismatched '}' in <script>."
                ')' -> if (stack.isEmpty() || stack.removeLast() != '(') return "Mismatched ')' in <script>."
                ']' -> if (stack.isEmpty() || stack.removeLast() != '[') return "Mismatched ']' in <script>."
            }
            i++
        }
        return if (stack.isNotEmpty()) {
            "Unclosed '${stack.last()}' in <script> — JavaScript appears truncated or malformed."
        } else null
    }

    private fun isRegexStartContext(js: String, slashIndex: Int): Boolean {
        var j = slashIndex - 1
        while (j >= 0 && js[j].isWhitespace()) j--
        if (j < 0) return true
        val prev = js[j]
        if (prev in setOf('(', '[', '{', ',', '=', ':', ';', '!', '&', '|', '?', '+', '-', '*', '%', '^', '~', '<', '>')) {
            return true
        }
        if (prev.isLetter()) {
            val end = j + 1
            while (j >= 0 && (js[j].isLetterOrDigit() || js[j] == '_')) j--
            val word = js.substring(j + 1, end)
            return word in setOf("return", "case", "throw", "in", "of", "typeof", "void", "delete", "new")
        }
        return false
    }

    private fun findMissingInlineHandlers(html: String, scriptText: String): List<String> {
        val referenced = inlineHandlerRegex.findAll(html)
            .map { it.groupValues[1] }
            .filter { it !in builtInGlobalCalls }
            .toSet()
        if (referenced.isEmpty()) return emptyList()

        return referenced.filter { fn ->
            val escaped = Regex.escape(fn)
            val declPattern = Regex(
                """(?:\bfunction\s+$escaped\s*\(|\b(?:const|let|var)\s+$escaped\s*=|\bwindow\.$escaped\s*=|\bwindow\s*\[\s*['"]$escaped['"]\s*\]\s*=|\b$escaped\s*:\s*(?:async\s*)?function|\b$escaped\s*=\s*(?:async\s*)?\()"""
            )
            !declPattern.containsMatchIn(scriptText)
        }.sorted()
    }

    fun detectCapabilities(
        html: String,
        scriptText: String = scriptBlockRegex.findAll(html).joinToString("\n") { it.groupValues[1] },
        usesCamera: Boolean = false
    ): List<String> {
        val caps = mutableListOf<String>()
        if (usesCamera || html.contains("seeAndAsk")) caps.add("camera_vision")
        if (scriptText.contains("playMelody") || scriptText.contains("AudioContext")) caps.add("melody_audio")
        if (scriptText.contains("Luna.speak")) caps.add("speech_tts")
        if (scriptText.contains("saveData") || scriptText.contains("loadData") || scriptText.contains("localStorage")) {
            caps.add("persistent_storage")
        }
        if (scriptText.contains("vibrate")) caps.add("haptics")
        if (html.contains("<canvas", ignoreCase = true)) caps.add("canvas_graphics")
        if (scriptText.contains("openMusicSearch")) caps.add("music_search")
        return caps
    }

    fun extractControlLabels(html: String, limit: Int = 10): List<String> {
        return buttonLabelRegex.findAll(html)
            .map { match ->
                match.groupValues[1]
                    .replace(htmlTagStripRegex, " ")
                    .replace(Regex("""\s+"""), " ")
                    .trim()
            }
            .filter { it.isNotBlank() && it.length <= 42 }
            .distinct()
            .take(limit)
            .toList()
    }

    fun findMiniAppByQuery(apps: List<LunaMiniApp>, rawQuery: String): LunaMiniApp? {
        val query = rawQuery.trim()
        if (query.isBlank() || apps.isEmpty()) return null

        // 1. Exact ID or title
        apps.firstOrNull { it.id.equals(query, ignoreCase = true) }?.let { return it }
        apps.firstOrNull { it.title.equals(query, ignoreCase = true) }?.let { return it }

        // 2. Direct substring match in either direction
        val lowerQ = query.lowercase(Locale.US)
        apps.firstOrNull { it.title.lowercase(Locale.US).contains(lowerQ) }?.let { return it }
        apps.firstOrNull { lowerQ.contains(it.title.lowercase(Locale.US)) }?.let { return it }

        // 3. Weighted token overlap (ignoring generic words like "mini", "app", "my", "the", "luna")
        val stopWords = setOf(
            "mini", "app", "miniapp", "mini-app", "my", "the", "a", "an", "luna",
            "open", "launch", "run", "fix", "upgrade", "show", "delete", "remove", "inspect",
            "for", "with", "and", "to", "in", "at", "of", "on"
        )
        val qTokens = lowerQ.split(Regex("[^a-z0-9]+")).filter { it.length >= 2 && it !in stopWords }.toSet()
        if (qTokens.isEmpty()) return null

        fun tokenMatches(qt: String, target: String): Boolean {
            if (qt == target) return true
            return qt.length >= 4 && target.length >= 4 && (target.startsWith(qt) || qt.startsWith(target))
        }

        return apps
            .map { app ->
                val titleTokens = app.title.lowercase(Locale.US)
                    .split(Regex("[^a-z0-9]+"))
                    .filter { it.length >= 2 && it !in stopWords }
                    .toSet()
                val summaryTokens = app.summary.lowercase(Locale.US)
                    .split(Regex("[^a-z0-9]+"))
                    .filter { it.length >= 3 && it !in stopWords }
                    .toSet()
                var score = 0
                for (qt in qTokens) {
                    when {
                        qt in titleTokens -> score += 10
                        titleTokens.any { tokenMatches(qt, it) } -> score += 6
                        qt in summaryTokens -> score += 3
                        summaryTokens.any { tokenMatches(qt, it) } -> score += 1
                    }
                }
                app to score
            }
            .filter { it.second > 0 }
            .maxByOrNull { it.second }
            ?.first
    }

    fun buildPromptSummaryBlock(
        apps: List<LunaMiniApp>,
        activeMiniAppId: String? = null
    ): String {
        if (apps.isEmpty()) {
            return "No Luna Mini-Apps installed yet."
        }
        return apps.joinToString("\n") { app ->
            val kind = if (app.isBuiltInSample) "built-in" else "custom"
            val cam = if (app.usesCamera) ", camera" else ""
            val activeTag = if (app.id == activeMiniAppId) " [CURRENTLY OPEN]" else ""
            "- ${app.iconEmoji} ${app.title} (id=${app.id}, $kind$cam)$activeTag: ${app.summary}"
        }
    }

    fun buildListJson(
        apps: List<LunaMiniApp>,
        activeMiniAppId: String?,
        loadSavedKeys: (String) -> Set<String>,
        getRuntimeErrors: (String) -> List<String>
    ): JSONObject {
        val dateFmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
        val arr = JSONArray()
        apps.forEach { app ->
            val savedKeys = loadSavedKeys(app.id)
            val errors = getRuntimeErrors(app.id)
            arr.put(
                JSONObject().apply {
                    put("id", app.id)
                    put("title", app.title)
                    put("iconEmoji", app.iconEmoji)
                    put("summary", app.summary)
                    put("usesCamera", app.usesCamera)
                    put("isBuiltIn", app.isBuiltInSample)
                    put("isCurrentlyOpen", app.id == activeMiniAppId)
                    put("createdAt", if (app.createdAtMs > 0L) dateFmt.format(Date(app.createdAtMs)) else "built-in")
                    put("capabilities", JSONArray(detectCapabilities(app.htmlCode, usesCamera = app.usesCamera)))
                    put("savedDataKeys", JSONArray(savedKeys.sorted()))
                    if (errors.isNotEmpty()) {
                        put("recentRuntimeErrors", JSONArray(errors.takeLast(3)))
                    }
                }
            )
        }
        return JSONObject()
            .put("status", "ok")
            .put("count", apps.size)
            .put("customCount", apps.count { !it.isBuiltInSample })
            .put("activeMiniAppId", activeMiniAppId ?: "")
            .put("mini_apps", arr)
    }

    fun buildInspectionReport(
        app: LunaMiniApp,
        isCurrentlyOpen: Boolean,
        savedData: Map<String, String>,
        runtimeErrors: List<String>
    ): MiniAppInspectionReport {
        val validation = validateMiniApp(app.htmlCode, app.usesCamera)
        val dateFmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
        val trimmedSaved = LinkedHashMap<String, String>()
        savedData.entries.take(20).forEach { (k, v) ->
            trimmedSaved[k] = v.take(300)
        }
        return MiniAppInspectionReport(
            id = app.id,
            title = app.title,
            iconEmoji = app.iconEmoji,
            summary = app.summary,
            usesCamera = app.usesCamera,
            isBuiltIn = app.isBuiltInSample,
            isCurrentlyOpen = isCurrentlyOpen,
            createdAt = if (app.createdAtMs > 0L) dateFmt.format(Date(app.createdAtMs)) else "built-in",
            codeLengthChars = app.htmlCode.length,
            capabilities = validation.capabilities,
            controls = validation.controlLabels,
            savedData = trimmedSaved,
            runtimeErrors = runtimeErrors.takeLast(5),
            healthCheckPassed = validation.valid,
            healthIssues = validation.issues
        )
    }

    fun buildInspectJson(
        app: LunaMiniApp,
        isCurrentlyOpen: Boolean,
        savedData: Map<String, String>,
        runtimeErrors: List<String>
    ): JSONObject {
        val report = buildInspectionReport(app, isCurrentlyOpen, savedData, runtimeErrors)
        val savedObj = JSONObject()
        report.savedData.forEach { (k, v) -> savedObj.put(k, v) }
        return JSONObject().apply {
            put("status", "ok")
            put("id", report.id)
            put("title", report.title)
            put("iconEmoji", report.iconEmoji)
            put("summary", report.summary)
            put("usesCamera", report.usesCamera)
            put("isBuiltIn", report.isBuiltIn)
            put("isCurrentlyOpen", report.isCurrentlyOpen)
            put("createdAt", report.createdAt)
            put("codeLengthChars", report.codeLengthChars)
            put("capabilities", JSONArray(report.capabilities))
            put("controls", JSONArray(report.controls))
            put("savedData", savedObj)
            put("runtimeErrors", JSONArray(report.runtimeErrors))
            put("healthCheckPassed", report.healthCheckPassed)
            if (report.healthIssues.isNotEmpty()) {
                put("healthIssues", JSONArray(report.healthIssues))
            }
        }
    }

    /**
     * Produces a safe per-app subdomain slug so each mini-app gets its own isolated
     * WebView origin (and therefore strictly isolated localStorage).
     */
    fun safeOriginSlug(appId: String): String {
        val clean = appId.lowercase(Locale.US).filter { it.isLetterOrDigit() || it == '-' }.take(36)
        return clean.ifBlank { "app" }
    }

    /**
     * Injects strict offline CSP + a forgiving window.Luna JS compatibility adapter
     * (handling optional args, array melodies, callback functions/Promises, object saveData,
     * and runtime error capture) cleanly into the document <head>.
     */
    fun injectRuntimeHarness(rawHtml: String): String {
        val cspMeta =
            """<meta http-equiv="Content-Security-Policy" content="default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; img-src data: blob:; media-src data: blob:; font-src data:;">"""

        val bridgeShim = """
<script>
(function() {
  var nativeBridge = window._LunaNative || null;
  var cbCounter = 0;
  function safeStr(v) {
    if (v === undefined || v === null) return "";
    return typeof v === "string" ? v : JSON.stringify(v);
  }
  window.Luna = {
    seeAndAsk: function(prompt, cbOrName) {
      if (!nativeBridge) return Promise.resolve('{"found":false,"reason":"bridge_unavailable"}');
      if (typeof cbOrName === "string" && cbOrName) {
        nativeBridge.seeAndAsk(safeStr(prompt), cbOrName);
        return;
      }
      var fnName = "__lunaVisionCb_" + (++cbCounter);
      if (typeof cbOrName === "function") {
        window[fnName] = function(res) {
          try { delete window[fnName]; } catch (e) {}
          cbOrName(res);
        };
        nativeBridge.seeAndAsk(safeStr(prompt), fnName);
        return;
      }
      return new Promise(function(resolve) {
        window[fnName] = function(res) {
          try { delete window[fnName]; } catch (e) {}
          resolve(res);
        };
        nativeBridge.seeAndAsk(safeStr(prompt), fnName);
      });
    },
    playMelody: function(notes) {
      if (!nativeBridge) return;
      nativeBridge.playMelody(typeof notes === "string" ? notes : JSON.stringify(notes || []));
    },
    stopAudio: function() {
      if (nativeBridge) nativeBridge.stopAudio();
    },
    speak: function(text, langTag) {
      if (!nativeBridge) return;
      nativeBridge.speak(safeStr(text), langTag ? String(langTag) : "en-US");
    },
    vibrate: function(ms) {
      if (!nativeBridge) return;
      var dur = Number(ms);
      nativeBridge.vibrate(isFinite(dur) ? dur : 35);
    },
    saveData: function(key, value) {
      if (!nativeBridge) return;
      nativeBridge.saveData(String(key || ""), safeStr(value));
    },
    loadData: function(key, fallback) {
      if (!nativeBridge) return fallback !== undefined ? fallback : "";
      var val = nativeBridge.loadData(String(key || ""));
      return (val === "" && fallback !== undefined) ? fallback : val;
    },
    openMusicSearch: function(query) {
      if (nativeBridge) nativeBridge.openMusicSearch(safeStr(query));
    }
  };
  window.addEventListener("error", function(ev) {
    if (nativeBridge && nativeBridge.reportRuntimeError) {
      var msg = (ev && ev.message ? ev.message : "JS error") + (ev && ev.lineno ? " (line " + ev.lineno + ")" : "");
      nativeBridge.reportRuntimeError(msg);
    }
  });
  window.addEventListener("unhandledrejection", function(ev) {
    if (nativeBridge && nativeBridge.reportRuntimeError) {
      var reason = ev && ev.reason ? (ev.reason.message || String(ev.reason)) : "Unhandled promise rejection";
      nativeBridge.reportRuntimeError("Promise error: " + reason);
    }
  });
})();
</script>
        """.trimIndent()

        val headInjection = "$cspMeta\n$bridgeShim"
        val headTagRegex = Regex("""<head(?:\s[^>]*)?>""", RegexOption.IGNORE_CASE)
        val htmlTagRegex = Regex("""<html(?:\s[^>]*)?>""", RegexOption.IGNORE_CASE)

        val headMatch = headTagRegex.find(rawHtml)
        if (headMatch != null) {
            return rawHtml.replaceRange(headMatch.range, "${headMatch.value}\n$headInjection")
        }
        val htmlMatch = htmlTagRegex.find(rawHtml)
        if (htmlMatch != null) {
            return rawHtml.replaceRange(htmlMatch.range, "${htmlMatch.value}\n<head>\n$headInjection\n</head>")
        }
        return "<!DOCTYPE html><html><head>\n$headInjection\n</head><body>\n$rawHtml\n</body></html>"
    }
}
