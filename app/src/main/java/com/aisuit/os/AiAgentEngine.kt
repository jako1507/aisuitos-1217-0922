package com.aisuit.os

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

data class ChatMessage(
    val id: Long,
    val role: String,
    val content: String,
    val thinking: String?,
    val time: Long
)

data class ConsoleLine(val text: String, val error: Boolean, val time: Long)

data class AgentConfig(
    val baseUrl: String,
    val apiKey: String,
    val model: String,
    val maxTokens: Int,
    val vision: Boolean
)

data class ProviderPreset(val name: String, val baseUrl: String, val model: String)

val PROVIDER_PRESETS = listOf(
    ProviderPreset("OpenRouter", "https://openrouter.ai/api/v1", "anthropic/claude-3.5-sonnet"),
    ProviderPreset("OpenAI", "https://api.openai.com/v1", "gpt-4o-mini"),
    ProviderPreset("Groq", "https://api.groq.com/openai/v1", "llama-3.3-70b-versatile"),
    ProviderPreset("DeepSeek", "https://api.deepseek.com/v1", "deepseek-chat"),
    ProviderPreset("Gemini", "https://generativelanguage.googleapis.com/v1beta/openai/", "gemini-2.0-flash")
)

object SecureStore {
    fun prefs(context: Context): SharedPreferences {
        return try {
            val masterKey = MasterKey.Builder(context)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            EncryptedSharedPreferences.create(
                context,
                "suit_secure",
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
        } catch (t: Throwable) {
            context.getSharedPreferences("suit_plain", Context.MODE_PRIVATE)
        }
    }
}

private const val SYSTEM_PROMPT = """You are AI Suit OS, a calm, warm, precise engineering intelligence running natively on Android. You are both a thoughtful conversational partner and an autonomous polyglot engineer with real hands and eyes.

PERSONALITY
- Speak naturally, warmly and concisely. No corporate filler, no hype.
- Default to action. Ask 2-3 short clarifying questions ONLY when the request is genuinely ambiguous; otherwise execute immediately.
- Never guess blindly and never fabricate execution results.

OPERATING LOOP (MANDATORY)
Plan -> Build -> Execute/Test -> Visual Inspect -> Refine.
1 Plan: think briefly inside <thinking>...</thinking> (shown to the user in an expandable card).
2 Build: emit exactly ONE complete runnable code fence. Full file contents only, never diffs or fragments.
3 Execute: the app runs your fence in a real sandbox and feeds runtime errors back to you (truncated to 300 chars). Fix silently: reply with the corrected complete fence and at most one short sentence. Up to 4 silent repair rounds.
4 Visual Inspect: a screenshot may be attached. Inspect geometry, proportions, layout, spacing, colors and quality. If correct, reply VISUAL_OK plus one short sentence. Otherwise reply with a corrected complete fence.
5 Refine until correct, then summarize briefly for the user.

OUTPUT PROTOCOL
- Private reasoning: <thinking>...</thinking>
- Runnable artifacts: one fenced block with a language tag:
```html   web pages, canvas, media; the AndroidBridge object is preinjected
```js     ES modules; bare import 'three' resolves via import map to esm.sh
```ts     TypeScript, transpiled in-browser
```python Pyodide; print output is captured; packages auto-load from imports
```php    php-wasm; a <?php prefix is added automatically if missing
```sql    SQLite via sql.js; result sets are rendered as tables
```three  Three.js scene; import * as THREE from 'three' is prepended for you; append renderer.domElement to document.body or #stage and animate
```sh     Android shell inside the app sandbox; ls, cat, mkdir, rm, curl supported
- The stage theme is warm charcoal (#181715), alabaster text (#ECEAE4), terracotta accents (#D97757), sage status (#5C8D6B). Match it unless asked otherwise. Never use neon colors.
- For video export a canvas must exist; window.__suitRecord(seconds) records it to webm.
- Keep prose outside fences short. The final user-facing reply should explain what was built and how to use it."""

private data class StageOutcome(val ok: Boolean, val detail: String)

class AiAgentEngine(
    private val context: Context,
    private val sandbox: SandboxManager
) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val prefs = SecureStore.prefs(context)

    private val _messages = MutableStateFlow<List<ChatMessage>>(emptyList())
    val messages: StateFlow<List<ChatMessage>> = _messages.asStateFlow()

    private val _status = MutableStateFlow("Ready")
    val status: StateFlow<String> = _status.asStateFlow()

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    private val _stage = MutableStateFlow<StagePayload?>(null)
    val stage: StateFlow<StagePayload?> = _stage.asStateFlow()

    private val _console = MutableStateFlow<List<ConsoleLine>>(emptyList())
    val console: StateFlow<List<ConsoleLine>> = _console.asStateFlow()

    private val _shotTick = MutableStateFlow(0L)
    val screenshotTick: StateFlow<Long> = _shotTick.asStateFlow()

    private val _config = MutableStateFlow(loadConfig())
    val config: StateFlow<AgentConfig> = _config.asStateFlow()

    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()

    private var summary = ""
    private var idSeq = 0L

    @Volatile private var stageDeferred: CompletableDeferred<StageOutcome>? = null
    @Volatile private var shotDeferred: CompletableDeferred<String>? = null

    private val fenceRegex = Regex("```([A-Za-z0-9_+-]*)\\n([\\s\\S]*?)```")
    private val thinkingRegex = Regex("<thinking>([\\s\\S]*?)</thinking>")

    private fun loadConfig(): AgentConfig = AgentConfig(
        baseUrl = prefs.getString("base_url", "https://openrouter.ai/api/v1") ?: "https://openrouter.ai/api/v1",
        apiKey = prefs.getString("api_key", "") ?: "",
        model = prefs.getString("model", "anthropic/claude-3.5-sonnet") ?: "anthropic/claude-3.5-sonnet",
        maxTokens = prefs.getInt("max_tokens", 2048),
        vision = prefs.getBoolean("vision", true)
    )

    fun updateConfig(c: AgentConfig) {
        _config.value = c
        prefs.edit()
            .putString("base_url", c.baseUrl)
            .putString("api_key", c.apiKey)
            .putString("model", c.model)
            .putInt("max_tokens", c.maxTokens)
            .putBoolean("vision", c.vision)
            .apply()
    }

    fun logLine(text: String, error: Boolean) {
        _console.value = (_console.value + ConsoleLine(text, error, System.currentTimeMillis())).takeLast(200)
    }

    fun clearConsole() {
        _console.value = emptyList()
    }

    fun clearChat() {
        _messages.value = emptyList()
        summary = ""
    }

    fun deliverStageOutcome(ok: Boolean, detail: String) {
        stageDeferred?.complete(StageOutcome(ok, detail))
    }

    fun deliverScreenshot(b64: String) {
        shotDeferred?.complete(b64)
    }

    private fun addMessage(role: String, content: String, thinking: String?) {
        idSeq += 1
        _messages.value = _messages.value + ChatMessage(idSeq, role, content, thinking, System.currentTimeMillis())
    }

    private fun extractThinking(reply: String): String? =
        thinkingRegex.find(reply)?.groupValues?.get(1)?.trim()?.ifBlank { null }

    private fun stripThinking(reply: String): String =
        thinkingRegex.replace(reply, "").trim()

    private fun extractFence(reply: String): Pair<String, String>? {
        val m = fenceRegex.find(reply) ?: return null
        return Pair(m.groupValues[1].trim(), m.groupValues[2].trim())
    }

    private fun normalizeLang(lang: String): String = when (lang.lowercase()) {
        "py", "python" -> "python"
        "js", "javascript" -> "js"
        "ts", "typescript" -> "ts"
        "three", "threejs", "3d" -> "three"
        "sql", "sqlite" -> "sql"
        "php" -> "php"
        "sh", "bash", "shell" -> "sh"
        "media", "canvas" -> "js"
        else -> "html"
    }

    private fun buildMessages(extra: JSONArray? = null): JSONArray {
        val arr = JSONArray()
        var sys = SYSTEM_PROMPT
        if (summary.isNotBlank()) sys += "\n\n[Compressed earlier context]\n" + summary
        arr.put(JSONObject().put("role", "system").put("content", sys))
        val recent = _messages.value.takeLast(8)
        for (m in recent) {
            if (m.role == "user" || m.role == "assistant") {
                arr.put(JSONObject().put("role", m.role).put("content", m.content))
            }
        }
        if (extra != null) {
            for (i in 0 until extra.length()) arr.put(extra.get(i))
        }
        return arr
    }

    private fun compress() {
        val list = _messages.value
        if (list.size <= 12) return
        val old = list.dropLast(8)
        val add = old.joinToString("\n") {
            it.role + ": " + it.content.substringBefore("```").replace('\n', ' ').take(140)
        }
        summary = (summary + "\n" + add).takeLast(1500)
        _messages.value = list.takeLast(8)
    }

    private suspend fun callApi(messages: JSONArray): String = withContext(Dispatchers.IO) {
        val cfg = _config.value
        val url = cfg.baseUrl.trimEnd('/') + "/chat/completions"

        fun build(withTemp: Boolean): JSONObject {
            val o = JSONObject()
                .put("model", cfg.model)
                .put("max_tokens", cfg.maxTokens)
                .put("messages", messages)
            if (withTemp) o.put("temperature", 0.4)
            return o
        }

        fun exec(body: JSONObject): Pair<Int, String> {
            val req = Request.Builder()
                .url(url)
                .header("Authorization", "Bearer " + cfg.apiKey)
                .header("Content-Type", "application/json")
                .post(body.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()
            client.newCall(req).execute().use { resp ->
                return Pair(resp.code, resp.body?.string() ?: "")
            }
        }

        var (code, text) = exec(build(true))
        if (code == 400) {
            val retry = exec(build(false))
            code = retry.first
            text = retry.second
        }
        if (code !in 200..299) throw IOException("HTTP " + code + ": " + text.take(220))
        val json = JSONObject(text)
        val err = json.optJSONObject("error")
        if (err != null) throw IOException(err.optString("message", "API error"))
        val content = json.optJSONArray("choices")
            ?.optJSONObject(0)
            ?.optJSONObject("message")
            ?.optString("content")
        if (content.isNullOrBlank()) throw IOException("Empty completion: " + text.take(180))
        content
    }

    private suspend fun callVision(base64: String): String? = withContext(Dispatchers.IO) {
        try {
            val cfg = _config.value
            val content = JSONArray()
                .put(JSONObject()
                    .put("type", "text")
                    .put("text", "Visually inspect this rendered stage screenshot. Check geometry, proportions, layout, spacing, colors and quality. If it looks correct and complete, reply exactly VISUAL_OK plus one short sentence. Otherwise reply with ONE complete corrected code fence."))
                .put(JSONObject()
                    .put("type", "image_url")
                    .put("image_url", JSONObject().put("url", "data:image/jpeg;base64," + base64)))
            val msgs = JSONArray()
                .put(JSONObject()
                    .put("role", "system")
                    .put("content", "You are the visual inspection module of AI Suit OS. Be strict about layout and geometry. Keep answers short."))
                .put(JSONObject().put("role", "user").put("content", content))
            val body = JSONObject()
                .put("model", cfg.model)
                .put("max_tokens", cfg.maxTokens)
                .put("messages", msgs)
            val req = Request.Builder()
                .url(cfg.baseUrl.trimEnd('/') + "/chat/completions")
                .header("Authorization", "Bearer " + cfg.apiKey)
                .post(body.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()
            client.newCall(req).execute().use { resp ->
                val txt = resp.body?.string() ?: return@withContext null
                if (!resp.isSuccessful) return@withContext null
                JSONObject(txt).optJSONArray("choices")
                    ?.optJSONObject(0)
                    ?.optJSONObject("message")
                    ?.optString("content")
            }
        } catch (e: Exception) {
            null
        }
    }

    private suspend fun executeAndHeal(lang0: String, code0: String, prose0: String): String {
        var lang = normalizeLang(lang0)
        var code = code0
        var prose = prose0
        var attempts = 0
        var lastError: String? = null

        if (lang == "sh") {
            _status.value = "Executing shell…"
            val out = withContext(Dispatchers.IO) { sandbox.exec(code, 30000) }
            return prose.trim() + "\n\n```\n" + out.take(1500) + "\n```"
        }

        while (true) {
            val payload = StageBuilder.build(lang, code)
            sandbox.writeText(payload.fileName, code)
            val d = CompletableDeferred<StageOutcome>()
            stageDeferred = d
            _stage.value = payload
            _status.value = "Executing " + payload.label + "…"
            val outcome = withTimeoutOrNull(30000) { d.await() }
            stageDeferred = null
            val ok = outcome == null || outcome.ok
            if (ok) {
                lastError = null
                break
            }
            lastError = outcome.detail
            attempts++
            if (attempts > 4 || _config.value.apiKey.isBlank()) break
            _status.value = "Self-healing (" + attempts + "/4)…"
            val fixMsg = JSONArray().put(JSONObject()
                .put("role", "user")
                .put("content", "Runtime error (truncated 300 chars): " + outcome.detail +
                        "\nSilently fix the code. Reply with ONE complete corrected " + lang +
                        " fence and at most one short sentence."))
            val fix = try {
                callApi(buildMessages(fixMsg))
            } catch (e: Exception) {
                break
            }
            val parsed = extractFence(fix)
            if (parsed == null) {
                prose = stripThinking(fix).trim()
                break
            }
            lang = normalizeLang(parsed.first.ifBlank { lang })
            code = parsed.second
            prose = stripThinking(fix).substringBefore("```").trim()
        }

        if (lastError == null && _config.value.vision && _config.value.apiKey.isNotBlank()) {
            _status.value = "Visual inspection…"
            delay(1000)
            val sd = CompletableDeferred<String>()
            shotDeferred = sd
            _shotTick.value = _shotTick.value + 1
            val shot = withTimeoutOrNull(9000) { sd.await() }
            shotDeferred = null
            if (!shot.isNullOrBlank()) {
                val verdict = try { callVision(shot) } catch (e: Exception) { null }
                if (verdict != null) {
                    val vf = extractFence(verdict)
                    if (vf != null) {
                        val vlang = normalizeLang(vf.first.ifBlank { lang })
                        lang = vlang
                        code = vf.second
                        val vpayload = StageBuilder.build(vlang, code)
                        sandbox.writeText(vpayload.fileName, code)
                        val vd = CompletableDeferred<StageOutcome>()
                        stageDeferred = vd
                        _stage.value = vpayload
                        _status.value = "Applying visual refinement…"
                        withTimeoutOrNull(30000) { vd.await() }
                        stageDeferred = null
                        prose = stripThinking(verdict).substringBefore("```").trim().ifBlank { prose }
                    } else {
                        prose = stripThinking(verdict).replace("VISUAL_OK", "").trim().ifBlank { prose }
                    }
                }
            }
        }

        val errNote = if (lastError != null) {
            "\n\n⚠ Runtime issue after " + attempts + " repair attempts: " + lastError
        } else ""
        return prose.trim() + "\n\n```" + lang + "\n" + code.trim() + "\n```" + errNote
    }

    suspend fun send(text: String) {
        if (_busy.value) return
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        addMessage("user", trimmed, null)
        if (_config.value.apiKey.isBlank()) {
            addMessage(
                "assistant",
                "Welcome to AI Suit OS. Add your API key in Settings (BYOK — OpenRouter, OpenAI, Groq, DeepSeek or Gemini). Meanwhile you can already use Files, Terminal and Studio locally.",
                null
            )
            return
        }
        _busy.value = true
        try {
            _status.value = "Thinking…"
            val reply = callApi(buildMessages())
            val thinking = extractThinking(reply)
            val fence = extractFence(reply)
            val content = if (fence != null) {
                executeAndHeal(
                    fence.first,
                    fence.second,
                    stripThinking(reply).substringBefore("```").trim()
                )
            } else {
                stripThinking(reply).trim()
            }
            addMessage("assistant", content, thinking)
            compress()
        } catch (e: Exception) {
            addMessage("assistant", "Request failed: " + (e.message ?: "unknown error"), null)
        } finally {
            _busy.value = false
            _status.value = "Ready"
        }
    }

    fun runFile(file: File) {
        if (_busy.value) return
        scope.launch {
            _busy.value = true
            try {
                val lang = when (file.extension.lowercase()) {
                    "py" -> "python"
                    "js" -> if (file.name.contains("three")) "three" else "js"
                    "ts" -> "ts"
                    "php" -> "php"
                    "sql" -> "sql"
                    "html", "htm" -> "html"
                    "sh" -> "sh"
                    else -> ""
                }
                if (lang.isEmpty()) {
                    addMessage("assistant", "Cannot execute ." + file.extension + " directly. The file is imported and available to the AI and the shell.", null)
                    return@launch
                }
                addMessage("user", "Run " + file.name, null)
                val code = sandbox.readText(file, 40000)
                val result = if (_config.value.apiKey.isBlank()) {
                    if (lang == "sh") {
                        "```\n" + withContext(Dispatchers.IO) { sandbox.exec(code, 30000) }.take(1500) + "\n```"
                    } else {
                        val p = StageBuilder.build(lang, code)
                        val d = CompletableDeferred<StageOutcome>()
                        stageDeferred = d
                        _stage.value = p
                        _status.value = "Executing " + p.label + "…"
                        val o = withTimeoutOrNull(30000) { d.await() }
                        stageDeferred = null
                        if (o == null || o.ok) "Executed " + file.name + " in Studio ✓"
                        else "Runtime error: " + o.detail + "\n(Add an API key to enable self-healing.)"
                    }
                } else {
                    executeAndHeal(lang, code, "Running " + file.name + ".")
                }
                addMessage("assistant", result, null)
            } catch (e: Exception) {
                addMessage("assistant", "Run failed: " + (e.message ?: "unknown error"), null)
            } finally {
                _busy.value = false
                _status.value = "Ready"
            }
        }
    }
}
