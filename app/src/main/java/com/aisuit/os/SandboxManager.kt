package com.aisuit.os

import android.app.Activity
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Rect
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.HandlerThread
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.view.PixelCopy
import android.view.Surface
import android.view.View
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

object NativeCore {
    init {
        System.loadLibrary("aisuit")
    }
    external fun nativeExec(workDir: String, command: String, timeoutMs: Int): String
    external fun nativeFileMeta(path: String): String
    external fun nativeHash(input: String): String
    external fun nativeVersion(): String
}

data class StagePayload(
    val html: String,
    val label: String,
    val fileName: String,
    val id: Long = System.nanoTime()
)

class SandboxManager(val context: Context) {

    val root: File = File(context.filesDir, "sandbox").apply { mkdirs() }
    private val prefs = context.getSharedPreferences("suit_sandbox", Context.MODE_PRIVATE)

    private val registry = mapOf(
        "python" to "Pyodide 0.26 (WebAssembly) — run .py files",
        "js" to "ES modules via esm.sh — run .js files",
        "ts" to "TypeScript 5.5 in-browser transpiler — run .ts files",
        "php" to "php-wasm (WebAssembly) — run .php files",
        "sql" to "sql.js 1.10 (SQLite WASM) — run .sql files",
        "sqlite" to "sql.js 1.10 (SQLite WASM) — run .sql files",
        "three" to "Three.js 0.160 via esm.sh — 3D scenes",
        "media" to "Canvas captureStream + MediaRecorder — webm export",
        "canvas" to "Canvas captureStream + MediaRecorder — webm export"
    )

    fun exec(command: String, timeoutMs: Int = 20000): String {
        val t = command.trim()
        if (t == "curl" || t.startsWith("curl ")) return curlFallback(t)
        return try {
            NativeCore.nativeExec(root.absolutePath, command, timeoutMs)
        } catch (t2: Throwable) {
            try {
                val p = ProcessBuilder("sh", "-c", command)
                    .directory(root)
                    .redirectErrorStream(true)
                    .start()
                val out = p.inputStream.bufferedReader().readText()
                val finished = p.waitFor(timeoutMs.toLong(), TimeUnit.MILLISECONDS)
                if (!finished) {
                    p.destroyForcibly()
                    out + "\n[timeout]"
                } else out
            } catch (e: Exception) {
                "exec error: " + (e.message ?: e.javaClass.simpleName)
            }
        }
    }

    private fun curlFallback(command: String): String {
        val parts = command.trim().split(Regex("\\s+"))
        var url: String? = null
        var out: String? = null
        var i = 1
        while (i < parts.size) {
            when (parts[i]) {
                "-o", "--output" -> {
                    if (i + 1 < parts.size) out = parts[i + 1]
                    i += 2
                }
                "-L", "-s", "-S", "-k", "--compressed", "-I", "-v" -> i++
                "-H", "--header", "-X", "--request", "-d", "--data" -> i += 2
                else -> {
                    if (parts[i].startsWith("http")) url = parts[i]
                    i++
                }
            }
        }
        if (url == null) return "curl: no URL given"
        return try {
            val client = okhttp3.OkHttpClient()
            val resp = client.newCall(okhttp3.Request.Builder().url(url).build()).execute()
            val body = resp.body?.string() ?: ""
            resp.close()
            if (out != null) {
                File(root, out).writeText(body)
                "saved " + body.length + " bytes -> " + out
            } else body.take(8000)
        } catch (e: Exception) {
            "curl error: " + (e.message ?: e.javaClass.simpleName)
        }
    }

    fun listFiles(): List<File> =
        root.listFiles()?.filter { it.isFile }?.sortedBy { it.name.lowercase() } ?: emptyList()

    fun readText(file: File, limit: Int = 6000): String {
        return try {
            val size = minOf(file.length(), limit.toLong()).toInt().coerceAtLeast(0)
            val data = ByteArray(size)
            file.inputStream().use { ins ->
                var off = 0
                while (off < size) {
                    val n = ins.read(data, off, size - off)
                    if (n <= 0) break
                    off += n
                }
            }
            if (data.contains(0.toByte())) "[binary file - " + file.length() + " bytes]"
            else String(data, Charsets.UTF_8)
        } catch (e: Exception) {
            "[unreadable: " + (e.message ?: "error") + "]"
        }
    }

    fun writeText(name: String, content: String): File {
        val safe = name.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val f = File(root, safe)
        f.writeText(content)
        return f
    }

    fun delete(file: File): Boolean = file.delete()

    private fun displayName(uri: Uri): String? {
        return try {
            context.contentResolver.query(uri, null, null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) c.getString(idx) else null
                } else null
            } ?: uri.lastPathSegment?.substringAfterLast('/')
        } catch (e: Exception) {
            uri.lastPathSegment?.substringAfterLast('/')
        }
    }

    fun importUris(uris: List<Uri>): List<String> {
        val names = mutableListOf<String>()
        for (uri in uris) {
            try {
                val raw = displayName(uri) ?: ("import_" + System.currentTimeMillis())
                val safe = raw.replace(Regex("[^A-Za-z0-9._-]"), "_")
                var target = File(root, safe)
                var i = 1
                while (target.exists()) {
                    val base = safe.substringBeforeLast('.', safe)
                    val ext = safe.substringAfterLast('.', "")
                    target = File(root, base + "_" + i + (if (ext.isNotEmpty()) ".$ext" else ""))
                    i++
                }
                val ins = context.contentResolver.openInputStream(uri) ?: continue
                ins.use { input ->
                    target.outputStream().use { output -> input.copyTo(output) }
                }
                names.add(target.name)
            } catch (_: Exception) {
            }
        }
        return names
    }

    fun install(pkg: String): String {
        val p = pkg.lowercase().trim()
        if (p == "list" || p.isEmpty()) {
            return "Available: " + registry.keys.joinToString(", ")
        }
        val desc = registry[p]
            ?: return "Unknown package '" + p + "'. Available: " + registry.keys.joinToString(", ") +
                    ". Engines are built-in (WASM/CDN) - no downloads needed."
        val set = prefs.getStringSet("installed", emptySet()) ?: emptySet()
        prefs.edit().putStringSet("installed", set + p).apply()
        return "✓ " + p + " ready - " + desc
    }

    fun installedPackages(): List<String> =
        (prefs.getStringSet("installed", emptySet()) ?: emptySet()).toList().sorted()

    fun saveExport(bytes: ByteArray, name: String, mime: String): String {
        return try {
            if (Build.VERSION.SDK_INT >= 29) {
                val values = ContentValues()
                values.put(MediaStore.Downloads.DISPLAY_NAME, name)
                values.put(MediaStore.Downloads.MIME_TYPE, mime)
                values.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/AiSuitOS")
                val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: return "export failed: MediaStore insert returned null"
                val os = context.contentResolver.openOutputStream(uri)
                    ?: return "export failed: output stream null"
                os.use { it.write(bytes) }
                "Downloads/AiSuitOS/" + name
            } else {
                if (context.checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) !=
                    PackageManager.PERMISSION_GRANTED
                ) {
                    return "export failed: storage permission denied (Android 8-9)"
                }
                val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "AiSuitOS")
                dir.mkdirs()
                val f = File(dir, name)
                f.writeBytes(bytes)
                f.absolutePath
            }
        } catch (e: Exception) {
            "export failed: " + (e.message ?: e.javaClass.simpleName)
        }
    }
}

object StageBuilder {

    private fun script(body: String) = "<script>" + body + "</scr" + "ipt>"
    private fun srcTag(url: String) = "<script src='" + url + "'></scr" + "ipt>"

    private const val CSS = """
* { box-sizing: border-box; }
html, body { margin: 0; padding: 0; height: 100%; background: #181715; color: #ECEAE4; font-family: -apple-system, 'Segoe UI', Roboto, sans-serif; }
#stage { min-height: 100%; padding: 12px; }
canvas { display: block; max-width: 100%; }
.idle { display: flex; flex-direction: column; align-items: center; justify-content: center; min-height: 80vh; color: #9C988F; text-align: center; }
.idle h2 { color: #D97757; font-weight: 600; }
pre, .out { background: #21201D; border: 1px solid #2D2B27; border-radius: 12px; padding: 12px; white-space: pre-wrap; word-break: break-word; font-family: ui-monospace, Menlo, Consolas, monospace; font-size: 13px; }
table { border-collapse: collapse; width: 100%; margin: 8px 0; font-size: 13px; }
th, td { border: 1px solid #2D2B27; padding: 6px 8px; text-align: left; }
th { background: #21201D; color: #D97757; }
.ok { color: #5C8D6B; }
a { color: #D97757; }
"""

    private const val BRIDGE = """
(function(){
  function trunc(s){ s = String(s); return s.length > 300 ? s.substring(0,300) : s; }
  window.onerror = function(m, s, l, c, e){ try { AndroidBridge.onError(trunc(m)); } catch(x){} };
  window.addEventListener('unhandledrejection', function(ev){ try { AndroidBridge.onError(trunc(ev.reason)); } catch(x){} });
  var ce = console.error;
  console.error = function(){ try { AndroidBridge.onError(trunc(Array.prototype.join.call(arguments, ' '))); } catch(x){} ce.apply(console, arguments); };
  var cl = console.log;
  console.log = function(){ try { AndroidBridge.onLog(trunc(Array.prototype.join.call(arguments, ' '))); } catch(x){} cl.apply(console, arguments); };
  window.addEventListener('load', function(){ try { AndroidBridge.onReady(); } catch(x){} });
  window.__suitRecord = function(seconds){
    try {
      var cv = document.querySelector('canvas');
      if (!cv) { AndroidBridge.onError('record: no canvas on stage'); return; }
      var stream = cv.captureStream(30);
      var mime = MediaRecorder.isTypeSupported('video/webm;codecs=vp9') ? 'video/webm;codecs=vp9' : 'video/webm';
      var rec = new MediaRecorder(stream, { mimeType: mime, videoBitsPerSecond: 2500000 });
      var chunks = [];
      rec.ondataavailable = function(e){ if (e.data && e.data.size > 0) chunks.push(e.data); };
      rec.onstop = function(){
        var blob = new Blob(chunks, { type: 'video/webm' });
        var fr = new FileReader();
        fr.onload = function(){ var s = String(fr.result); var b64 = s.substring(s.indexOf(',') + 1); AndroidBridge.onMedia(b64, 'video/webm'); };
        fr.readAsDataURL(blob);
      };
      rec.start(250);
      AndroidBridge.onLog('recording ' + seconds + 's webm...');
      setTimeout(function(){ rec.stop(); }, seconds * 1000);
    } catch (e) { AndroidBridge.onError(trunc(e)); }
  };
})();
"""

    private const val IMPORTMAP =
        """{"imports":{"three":"https://esm.sh/three@0.160.0","three/":"https://esm.sh/three@0.160.0/"}}"""

    private const val PY_BOOT = """
(async function(){
  try {
    AndroidBridge.onLog('Loading Pyodide runtime...');
    var out = document.createElement('pre');
    out.className = 'out';
    document.getElementById('stage').appendChild(out);
    var py = await loadPyodide({ indexURL: 'https://cdn.jsdelivr.net/pyodide/v0.26.2/full/' });
    py.setStdout({ batched: function(s){ out.textContent += s + '\n'; AndroidBridge.onLog(s); } });
    py.setStderr({ batched: function(s){ AndroidBridge.onError(String(s).substring(0,300)); } });
    await py.loadPackagesFromImports(__code);
    await py.runPythonAsync(__code);
    AndroidBridge.onDone('python complete');
  } catch (e) { AndroidBridge.onError(String(e).substring(0,300)); }
})();
"""

    private const val JS_BOOT = """
try {
  import(URL.createObjectURL(new Blob([__code], { type: 'text/javascript' })))
    .then(function(){ AndroidBridge.onDone('js complete'); })
    .catch(function(e){ AndroidBridge.onError(String(e).substring(0,300)); });
} catch (e) { AndroidBridge.onError(String(e).substring(0,300)); }
"""

    private const val TS_BOOT = """
try {
  var out = ts.transpileModule(__code, { compilerOptions: { module: ts.ModuleKind.ESNext, target: ts.ScriptTarget.ES2020 } }).outputText;
  import(URL.createObjectURL(new Blob([out], { type: 'text/javascript' })))
    .then(function(){ AndroidBridge.onDone('ts complete'); })
    .catch(function(e){ AndroidBridge.onError(String(e).substring(0,300)); });
} catch (e) { AndroidBridge.onError(String(e).substring(0,300)); }
"""

    private const val PHP_BOOT = """
import('https://cdn.jsdelivr.net/npm/php-wasm@0.0.8/PhpWeb.mjs').then(async function(m){
  var out = document.createElement('pre');
  out.className = 'out';
  document.getElementById('stage').appendChild(out);
  var php = new m.PhpWeb();
  php.addEventListener('output', function(e){ out.textContent += String(e.detail); AndroidBridge.onLog(String(e.detail).substring(0,300)); });
  php.addEventListener('error', function(e){ AndroidBridge.onError(String(e.detail).substring(0,300)); });
  await php.run(__code);
  AndroidBridge.onDone('php complete');
}).catch(function(e){ AndroidBridge.onError(String(e).substring(0,300)); });
"""

    private const val SQL_BOOT = """
initSqlJs({ locateFile: function(f){ return 'https://cdn.jsdelivr.net/npm/sql.js@1.10.3/dist/' + f; } }).then(function(SQL){
  var db = new SQL.Database();
  var results = db.exec(__code);
  var host = document.getElementById('stage');
  if (!results.length) { host.innerHTML = '<p class="ok">SQL executed. No result rows.</p>'; }
  results.forEach(function(r){
    var t = '<table><tr>' + r.columns.map(function(c){ return '<th>' + c + '</th>'; }).join('') + '</tr>';
    r.values.forEach(function(row){ t += '<tr>' + row.map(function(v){ return '<td>' + String(v) + '</td>'; }).join('') + '</tr>'; });
    t += '</table>';
    host.innerHTML += t;
  });
  AndroidBridge.onDone('sql complete');
}).catch(function(e){ AndroidBridge.onError(String(e).substring(0,300)); });
"""

    private fun page(title: String, body: String): String =
        "<!doctype html><html><head><!-- Injected code, this is not present in original code --><meta name="viewport" content="width=device-width, initial-scale=1.0, interactive-widget=resizes-content" />
    <script class="nabywf5r">window.__consoleWorkerScript = "/nabywf5r_console_worker.js";