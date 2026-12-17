package com.aisuit.os

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.view.PixelCopy
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private data class Part(val text: String, val code: Boolean, val lang: String)
private data class TermLine(val cmd: String, val out: String)

private fun splitFences(s: String): List<Part> {
    val out = mutableListOf<Part>()
    var i = 0
    while (true) {
        val start = s.indexOf("```", i)
        if (start < 0) {
            if (i < s.length) out.add(Part(s.substring(i), false, ""))
            break
        }
        if (start > i) out.add(Part(s.substring(i, start), false, ""))
        val nl = s.indexOf('\n', start + 3)
        val end = if (nl >= 0) s.indexOf("```", nl + 1) else -1
        if (nl < 0 || end < 0) {
            out.add(Part(s.substring(start), false, ""))
            break
        }
        val lang = s.substring(start + 3, nl).trim()
        out.add(Part(s.substring(nl + 1, end).trimEnd(), true, lang))
        i = end + 3
    }
    return out
}

private fun fmtSize(b: Long): String = when {
    b < 1024 -> "$b B"
    b < 1024 * 1024 -> String.format(Locale.US, "%.1f KB", b / 1024.0)
    else -> String.format(Locale.US, "%.1f MB", b / (1024.0 * 1024.0))
}

private fun timeStr(t: Long): String =
    SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(t))

@Composable
fun SuitApp(engine: AiAgentEngine, sandbox: SandboxManager) {
    val tab = rememberSaveable { mutableStateOf(0) }
    val stage by engine.stage.collectAsState()

    LaunchedEffect(stage?.id) {
        if (stage != null) tab.value = 1
    }
    BackHandler(enabled = tab.value != 0) { tab.value = 0 }

    Scaffold(
        containerColor = Suit.Bg,
        bottomBar = {
            val items = listOf(
                "✦" to "Chat", "◈" to "Studio", "▦" to "Files", ">" to "Terminal", "◎" to "Settings"
            )
            NavigationBar(containerColor = Suit.Card, contentColor = Suit.Text, tonalElevation = 0.dp) {
                items.forEachIndexed { idx, item ->
                    NavigationBarItem(
                        selected = tab.value == idx,
                        onClick = { tab.value = idx },
                        icon = {
                            Text(
                                item.first,
                                fontSize = 17.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (tab.value == idx) Suit.Accent else Suit.Muted
                            )
                        },
                        label = { Text(item.second, fontSize = 11.sp) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = Suit.Accent,
                            selectedTextColor = Suit.Text,
                            indicatorColor = Suit.AccentSoft,
                            unselectedIconColor = Suit.Muted,
                            unselectedTextColor = Suit.Muted
                        )
                    )
                }
            }
        }
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize().background(Suit.Bg)) {
            StudioLayer(engine, sandbox)
            when (tab.value) {
                0 -> ChatScreen(engine)
                2 -> FilesScreen(engine, sandbox)
                3 -> TerminalScreen(engine, sandbox)
                4 -> SettingsScreen(engine, sandbox)
            }
        }
    }
}

@Composable
private fun Header(title: String, subtitle: String, busy: Boolean = false) {
    val tr = rememberInfiniteTransition(label = "pulse")
    val alpha by tr.animateFloat(
        initialValue = 0.35f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(900, easing = LinearEasing), RepeatMode.Reverse),
        label = "pulseAlpha"
    )
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = Suit.Text)
            Text(subtitle, fontSize = 12.sp, color = Suit.Muted, maxLines = 1)
        }
        Box(
            Modifier.size(10.dp).graphicsLayer { this.alpha = if (busy) alpha else 1f }
                .clip(CircleShape).background(if (busy) Suit.Accent else Suit.Sage)
        )
    }
}

@Composable
private fun SuitChip(label: String, selected: Boolean = false, onClick: () -> Unit) {
    Box(
        Modifier.clip(RoundedCornerShape(20.dp))
            .background(if (selected) Suit.AccentSoft else Suit.Card)
            .border(1.dp, if (selected) Suit.Accent else Suit.Border, RoundedCornerShape(20.dp))
            .clickable { onClick() }
            .padding(horizontal = 14.dp, vertical = 8.dp)
    ) {
        Text(label, fontSize = 12.sp, color = if (selected) Suit.Text else Suit.Muted)
    }
}

@Composable
private fun ThinkingCard(thinking: String) {
    var open by remember { mutableStateOf(false) }
    val rot by animateFloatAsState(targetValue = if (open) 90f else 0f, label = "chev")
    Column(
        Modifier.padding(bottom = 6.dp).widthIn(max = 340.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(Suit.CardHigh)
            .border(1.dp, Suit.Border, RoundedCornerShape(14.dp))
            .clickable { open = !open }
            .padding(10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("▸", color = Suit.Sage, fontSize = 13.sp,
                modifier = Modifier.graphicsLayer { rotationZ = rot })
            Spacer(Modifier.width(8.dp))
            Text("Thinking & Strategy", color = Suit.Muted, fontSize = 12.sp, fontWeight = FontWeight.Medium)
        }
        AnimatedVisibility(visible = open) {
            Text(
                thinking,
                color = Suit.Muted,
                fontSize = 12.sp,
                lineHeight = 17.sp,
                modifier = Modifier.padding(top = 8.dp)
            )
        }
    }
}

@Composable
private fun CodeBlock(lang: String, code: String) {
    val clip = LocalClipboardManager.current
    Column(
        Modifier.fillMaxWidth().padding(vertical = 6.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(Suit.Bg)
            .border(1.dp, Suit.Border, RoundedCornerShape(12.dp))
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(lang.ifBlank { "code" }, fontSize = 11.sp, color = Suit.Accent, modifier = Modifier.weight(1f))
            TextButton(onClick = { clip.setText(AnnotatedString(code)) }, contentPadding = PaddingValues(4.dp)) {
                Text("Copy", fontSize = 11.sp, color = Suit.Muted)
            }
        }
        HorizontalDivider(color = Suit.Border)
        Text(
            code,
            fontFamily = FontFamily.Monospace,
            fontSize = 12.sp,
            lineHeight = 17.sp,
            color = Suit.Text,
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(10.dp)
        )
    }
}

@Composable
private fun RichContent(content: String) {
    val parts = remember(content) { splitFences(content) }
    Column {
        parts.forEach { p ->
            if (p.code) CodeBlock(p.lang, p.text)
            else if (p.text.isNotBlank()) Text(p.text.trim(), color = Suit.Text, fontSize = 14.sp, lineHeight = 21.sp)
        }
    }
}

@Composable
private fun MessageBubble(m: ChatMessage) {
    val isUser = m.role == "user"
    val clip = LocalClipboardManager.current
    Column(
        Modifier.fillMaxWidth(),
        horizontalAlignment = if (isUser) Alignment.End else Alignment.Start
    ) {
        if (!isUser && m.thinking != null) ThinkingCard(m.thinking)
        Column(
            Modifier.widthIn(max = 340.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(if (isUser) Suit.AccentSoft else Suit.Card)
                .border(
                    1.dp,
                    if (isUser) Suit.Accent.copy(alpha = 0.4f) else Suit.Border,
                    RoundedCornerShape(18.dp)
                )
                .padding(12.dp)
        ) {
            if (isUser) Text(m.content, color = Suit.Text, fontSize = 14.sp, lineHeight = 21.sp)
            else RichContent(m.content)
            Row(
                Modifier.fillMaxWidth().padding(top = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(timeStr(m.time), fontSize = 10.sp, color = Suit.Muted, modifier = Modifier.weight(1f))
                if (!isUser) {
                    Text(
                        "Copy",
                        fontSize = 10.sp,
                        color = Suit.Muted,
                        modifier = Modifier.clickable { clip.setText(AnnotatedString(m.content)) }
                    )
                }
            }
        }
    }
}

@Composable
private fun WelcomeCard(onPrompt: (String) -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp))
            .background(Suit.Card).border(1.dp, Suit.Border, RoundedCornerShape(20.dp))
            .padding(18.dp)
    ) {
        Text("✦ Salom! I'm AI Suit OS.", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = Suit.Accent)
        Spacer(Modifier.height(6.dp))
        Text(
            "A calm conversational partner and an autonomous engineer with real hands: " +
            "a native C++ sandbox, a polyglot Studio stage, self-healing execution and visual inspection.",
            fontSize = 13.sp, color = Suit.Muted, lineHeight = 19.sp
        )
        Spacer(Modifier.height(12.dp))
        val prompts = listOf(
            "Build a rotating 3D solar system with Three.js" to "Build a rotating 3D solar system (three)",
            "Python: primes table" to "Python: compute the first 40 primes and print a neat table",
            "SQLite demo" to "SQL: create a demo users table, insert rows and query them",
            "PHP greeting card" to "PHP: render a warm greeting card with the current time"
        )
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            prompts.forEach { pair -> SuitChip(pair.first) { onPrompt(pair.second) } }
        }
    }
}

@Composable
private fun ChatScreen(engine: AiAgentEngine) {
    val msgs by engine.messages.collectAsState()
    val busy by engine.busy.collectAsState()
    val status by engine.status.collectAsState()
    val listState = rememberLazyListState()
    var input by remember { mutableStateOf("") }

    LaunchedEffect(msgs.size) {
        if (msgs.isNotEmpty()) listState.animateScrollToItem(msgs.size - 1)
    }

    Column(Modifier.fillMaxSize().background(Suit.Bg)) {
        Header("AI Suit OS", status, busy)
        HorizontalDivider(color = Suit.Border)
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            state = listState,
            contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (msgs.isEmpty()) {
                item { WelcomeCard { p -> engine.scope.launch { engine.send(p) } } }
            }
            items(msgs, key = { it.id }) { m -> MessageBubble(m) }
        }
        Row(
            Modifier.fillMaxWidth().background(Suit.Bg).padding(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                placeholder = { Text("Message AI Suit…", color = Suit.Muted, fontSize = 14.sp) },
                maxLines = 4,
                shape = RoundedCornerShape(24.dp),
                modifier = Modifier.weight(1f),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = Suit.Text,
                    unfocusedTextColor = Suit.Text,
                    focusedBorderColor = Suit.Accent,
                    unfocusedBorderColor = Suit.Border,
                    cursorColor = Suit.Accent,
                    focusedContainerColor = Suit.Card,
                    unfocusedContainerColor = Suit.Card
                )
            )
            Spacer(Modifier.width(8.dp))
            Button(
                onClick = {
                    val t = input
                    input = ""
                    engine.scope.launch { engine.send(t) }
                },
                enabled = !busy && input.isNotBlank(),
                shape = CircleShape,
                modifier = Modifier.size(52.dp),
                contentPadding = PaddingValues(0.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Suit.Accent,
                    contentColor = Suit.OnAccent,
                    disabledContainerColor = Suit.Border,
                    disabledContentColor = Suit.Muted
                )
            ) {
                Text("↑", fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
private fun StudioLayer(engine: AiAgentEngine, sandbox: SandboxManager) {
    val context = LocalContext.current
    val activity = context as? Activity
    val stage by engine.stage.collectAsState()
    val console by engine.console.collectAsState()
    val shotTick by engine.screenshotTick.collectAsState()
    val webRef = remember { arrayOfNulls<WebView>(1) }
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    var consoleOpen by remember { mutableStateOf(false) }
    var recording by remember { mutableStateOf(false) }

    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted -> engine.logLine("storage permission: " + granted, !granted) }

    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT < 29) {
            permLauncher.launch(android.Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }
    }

    val bridge = remember {
        object {
            @JavascriptInterface
            fun onError(msg: String) {
                mainHandler.post {
                    engine.logLine(msg, true)
                    engine.deliverStageOutcome(false, msg)
                }
            }
            @JavascriptInterface
            fun onLog(msg: String) {
                mainHandler.post { engine.logLine(msg, false) }
            }
            @JavascriptInterface
            fun onDone(msg: String) {
                mainHandler.post {
                    engine.logLine(msg, false)
                    engine.deliverStageOutcome(true, msg)
                }
            }
            @JavascriptInterface
            fun onReady() {
                mainHandler.post { engine.logLine("stage ready", false) }
            }
            @JavascriptInterface
            fun onMedia(b64: String, mime: String) {
                engine.scope.launch {
                    val res = withContext(Dispatchers.IO) {
                        try {
                            val bytes = Base64.decode(b64, Base64.DEFAULT)
                            val name = "suit_" + System.currentTimeMillis() + ".webm"
                            sandbox.saveExport(bytes, name, mime)
                        } catch (e: Exception) {
                            "export failed: " + (e.message ?: "decode error")
                        }
                    }
                    engine.logLine("export: " + res, res.startsWith("export failed"))
                    Toast.makeText(context, res, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    fun startRecord() {
        val act = activity ?: return
        val wv = webRef[0] ?: return
        if (recording) return
        recording = true
        engine.logLine("recording 6s mp4 via PixelCopy…", false)
        val out = File(sandbox.root, "suit_" + System.currentTimeMillis() + ".mp4")
        StageRecorder.record(act, wv, 6, out) { ok, msg ->
            mainHandler.post {
                recording = false
                if (ok) {
                    engine.scope.launch {
                        val res = withContext(Dispatchers.IO) {
                            sandbox.saveExport(out.readBytes(), out.name, "video/mp4")
                        }
                        engine.logLine("export: " + res, res.startsWith("export failed"))
                        Toast.makeText(context, res, Toast.LENGTH_SHORT).show()
                    }
                } else {
                    engine.logLine("record failed: " + msg, true)
                }
            }
        }
    }

    LaunchedEffect(stage?.id) {
        val s = stage ?: return@LaunchedEffect
        webRef[0]?.loadDataWithBaseURL("https://localhost/", s.html, "text/html", "utf-8", null)
    }

    LaunchedEffect(shotTick) {
        if (shotTick == 0L) return@LaunchedEffect
        delay(800)
        val wv = webRef[0]
        val act = activity
        if (wv == null || act == null || wv.width == 0 || wv.height == 0) {
            engine.deliverScreenshot("")
            return@LaunchedEffect
        }
        val loc = IntArray(2)
        wv.getLocationInWindow(loc)
        val decor = act.window.decorView
        val left = loc[0].coerceIn(0, (decor.width - 1).coerceAtLeast(0))
        val top = loc[1].coerceIn(0, (decor.height - 1).coerceAtLeast(0))
        val right = (loc[0] + wv.width).coerceIn(left + 1, decor.width.coerceAtLeast(left + 1))
        val bottom = (loc[1] + wv.height).coerceIn(top + 1, decor.height.coerceAtLeast(top + 1))
        val rect = Rect(left, top, right, bottom)
        val bmp = Bitmap.createBitmap(wv.width, wv.height, Bitmap.Config.ARGB_8888)
        PixelCopy.request(act.window, rect, bmp, { result ->
            if (result == PixelCopy.SUCCESS) {
                try {
                    val scale = 512f / maxOf(bmp.width, bmp.height)
                    val scaled = if (scale < 1f) {
                        Bitmap.createScaledBitmap(
                            bmp,
                            (bmp.width * scale).toInt().coerceAtLeast(1),
                            (bmp.height * scale).toInt().coerceAtLeast(1),
                            true
                        )
                    } else bmp
                    val bos = ByteArrayOutputStream()
                    scaled.compress(Bitmap.CompressFormat.JPEG, 60, bos)
                    if (scaled !== bmp) bmp.recycle()
                    engine.deliverScreenshot(Base64.encodeToString(bos.toByteArray(), Base64.NO_WRAP))
                } catch (e: Exception) {
                    engine.deliverScreenshot("")
                }
            } else {
                bmp.recycle()
                engine.deliverScreenshot("")
            }
        }, mainHandler)
    }

    Column(Modifier.fillMaxSize().background(Suit.Bg)) {
        Row(
            Modifier.fillMaxWidth().background(Suit.Card).padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                stage?.label ?: "Studio",
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = Suit.Text,
                maxLines = 1,
                modifier = Modifier.weight(1f)
            )
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                TextButton(onClick = {
                    val s = stage
                    if (s != null) webRef[0]?.loadDataWithBaseURL("https://localhost/", s.html, "text/html", "utf-8", null)
                }, contentPadding = PaddingValues(6.dp)) { Text("Reload", fontSize = 12.sp, color = Suit.Muted) }
                TextButton(onClick = {
                    webRef[0]?.evaluateJavascript("window.__suitRecord && window.__suitRecord(5)", null)
                }, contentPadding = PaddingValues(6.dp)) { Text("WebM", fontSize = 12.sp, color = Suit.Muted) }
                TextButton(onClick = { startRecord() }, enabled = !recording, contentPadding = PaddingValues(6.dp)) {
                    Text(if (recording) "Rec…" else "MP4", fontSize = 12.sp, color = Suit.Accent)
                }
                TextButton(onClick = { consoleOpen = !consoleOpen }, contentPadding = PaddingValues(6.dp)) {
                    Text("Logs", fontSize = 12.sp, color = if (consoleOpen) Suit.Sage else Suit.Muted)
                }
            }
        }
        HorizontalDivider(color = Suit.Border)
        AndroidView(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            factory = { ctx ->
                WebView(ctx).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.allowFileAccess = true
                    settings.mediaPlaybackRequiresUserGesture = false
                    settings.setSupportZoom(true)
                    settings.builtInZoomControls = true
                    settings.displayZoomControls = false
                    settings.userAgentString = settings.userAgentString + " AiSuitOS/1.0"
                    webViewClient = WebViewClient()
                    addJavascriptInterface(bridge, "AndroidBridge")
                    setBackgroundColor(0xFF181715.toInt())
                    loadDataWithBaseURL("https://localhost/", StageBuilder.idlePage(), "text/html", "utf-8", null)
                    webRef[0] = this
                }
            }
        )
        AnimatedVisibility(visible = consoleOpen) {
            Column(
                Modifier.fillMaxWidth().heightIn(max = 170.dp)
                    .background(Suit.CardHigh).border(1.dp, Suit.Border)
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Console", fontSize = 11.sp, color = Suit.Muted, modifier = Modifier.weight(1f))
                    TextButton(onClick = { engine.clearConsole() }, contentPadding = PaddingValues(4.dp)) {
                        Text("Clear", fontSize = 11.sp, color = Suit.Muted)
                    }
                }
                LazyColumn(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
                    items(console) { line ->
                        Text(
                            line.text,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            lineHeight = 15.sp,
                            color = if (line.error) Suit.Danger else Suit.Muted
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FileRow(
    file: File,
    onRun: () -> Unit,
    onView: () -> Unit,
    onAsk: () -> Unit,
    onDelete: () -> Unit
) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
            .background(Suit.Card).border(1.dp, Suit.Border, RoundedCornerShape(14.dp))
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.clip(RoundedCornerShape(8.dp)).background(Suit.AccentSoft)
                .padding(horizontal = 8.dp, vertical = 6.dp)
        ) {
            Text(
                file.extension.uppercase().ifBlank { "FILE" }.take(4),
                fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = Suit.Accent
            )
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(file.name, fontSize = 13.sp, color = Suit.Text, maxLines = 1)
            Text(fmtSize(file.length()), fontSize = 11.sp, color = Suit.Muted)
        }
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            TextButton(onClick = onRun, contentPadding = PaddingValues(6.dp)) { Text("Run", fontSize = 12.sp, color = Suit.Sage) }
            TextButton(onClick = onView, contentPadding = PaddingValues(6.dp)) { Text("View", fontSize = 12.sp, color = Suit.Muted) }
            TextButton(onClick = onAsk, contentPadding = PaddingValues(6.dp)) { Text("Ask", fontSize = 12.sp, color = Suit.Accent) }
            TextButton(onClick = onDelete, contentPadding = PaddingValues(6.dp)) { Text("✕", fontSize = 12.sp, color = Suit.Danger) }
        }
    }
}

@Composable
private fun FilesScreen(engine: AiAgentEngine, sandbox: SandboxManager) {
    var files by remember { mutableStateOf(sandbox.listFiles()) }
    var viewing by remember { mutableStateOf<File?>(null) }
    val scope = rememberCoroutineScope()

    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            scope.launch {
                val names = withContext(Dispatchers.IO) { sandbox.importUris(uris) }
                files = sandbox.listFiles()
                engine.logLine("imported: " + names.joinToString(", "), false)
            }
        }
    }

    Column(Modifier.fillMaxSize().background(Suit.Bg)) {
        Header("Files", sandbox.root.absolutePath)
        HorizontalDivider(color = Suit.Border)
        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Button(
                onClick = { picker.launch(arrayOf("*/*")) },
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Suit.Accent, contentColor = Suit.OnAccent)
            ) { Text("Import files", fontSize = 13.sp) }
            Spacer(Modifier.width(8.dp))
            TextButton(onClick = { files = sandbox.listFiles() }) { Text("Refresh", fontSize = 13.sp, color = Suit.Muted) }
        }
        if (files.isEmpty()) {
            Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                Text(
                    "Sandbox is empty.\nImport any file: .py .php .cpp .java .kt .js .html .sql .json .csv .pdf .glb .obj images, video, audio…",
                    fontSize = 13.sp, color = Suit.Muted, lineHeight = 20.sp
                )
            }
        }
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(files, key = { it.absolutePath }) { f ->
                FileRow(
                    f,
                    onRun = { engine.runFile(f) },
                    onView = { viewing = f },
                    onAsk = {
                        engine.scope.launch {
                            engine.send("Analyze this file (" + f.name + "):\n\n" + sandbox.readText(f, 3000))
                        }
                    },
                    onDelete = { sandbox.delete(f); files = sandbox.listFiles() }
                )
            }
        }
    }

    val vf = viewing
    if (vf != null) {
        AlertDialog(
            onDismissRequest = { viewing = null },
            confirmButton = { TextButton(onClick = { viewing = null }) { Text("Close", color = Suit.Accent) } },
            title = { Text(vf.name, fontSize = 15.sp, color = Suit.Text) },
            text = {
                Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                    Text(
                        NativeCore.nativeFileMeta(vf.absolutePath),
                        fontFamily = FontFamily.Monospace, fontSize = 10.sp, color = Suit.Sage
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        sandbox.readText(vf, 4000),
                        fontFamily = FontFamily.Monospace, fontSize = 11.sp, lineHeight = 16.sp, color = Suit.Text
                    )
                }
            },
            containerColor = Suit.Card,
            titleContentColor = Suit.Text,
            textContentColor = Suit.Text
        )
    }
}

@Composable
private fun TerminalScreen(engine: AiAgentEngine, sandbox: SandboxManager) {
    val lines = remember { mutableStateListOf(TermLine("", "AI Suit OS terminal - type `help`")) }
    var input by remember { mutableStateOf("") }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()

    val helpText = """
AI Suit OS - sandbox commands:
  ls / cat <f> / mkdir <d> / rm <f> / sh -c "..." / curl <url>
  install <python|js|ts|php|sql|three|media>
  packages
  run <file> | python <file.py> | js <file.js> | sql <file.sql> | php <file.php>
  env / help / clear
""".trimIndent()

    fun handle(cmd: String): String = when {
        cmd == "help" -> helpText
        cmd == "packages" ->
            sandbox.installedPackages().joinToString(", ").ifEmpty { "none yet - try `install python`" }
        cmd == "env" -> "sandbox: " + sandbox.root.absolutePath + "\n" + NativeCore.nativeVersion()
        cmd == "install" -> "usage: install <pkg> - available: python, js, ts, php, sql, three, media"
        cmd.startsWith("install ") -> sandbox.install(cmd.removePrefix("install ").trim())
        cmd.startsWith("run ") || cmd.startsWith("python ") || cmd.startsWith("js ") ||
        cmd.startsWith("ts ") || cmd.startsWith("sql ") || cmd.startsWith("php ") -> {
            val name = cmd.substringAfter(' ').trim()
            val f = File(sandbox.root, name)
            if (f.exists()) {
                engine.runFile(f)
                "-> opening " + name + " in Studio"
            } else "not found: " + name
        }
        cmd == "python" || cmd == "js" || cmd == "run" -> "usage: " + cmd + " <file>"
        else -> sandbox.exec(cmd)
    }

    fun submit() {
        val cmd = input.trim()
        if (cmd.isEmpty()) return
        input = ""
        if (cmd == "clear") {
            lines.clear()
            return
        }
        scope.launch {
            val out = withContext(Dispatchers.IO) { handle(cmd) }
            lines.add(TermLine(cmd, out))
        }
    }

    LaunchedEffect(lines.size) {
        if (lines.isNotEmpty()) listState.animateScrollToItem(lines.size - 1)
    }

    Column(Modifier.fillMaxSize().background(Suit.Bg)) {
        Header("Terminal", "native C++ engine - " + sandbox.root.absolutePath)
        HorizontalDivider(color = Suit.Border)
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth(),
            state = listState,
            contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(lines) { line ->
                Column {
                    if (line.cmd.isNotEmpty()) {
                        Row {
                            Text("> ", fontFamily = FontFamily.Monospace, fontSize = 13.sp, color = Suit.Sage, fontWeight = FontWeight.Bold)
                            Text(line.cmd, fontFamily = FontFamily.Monospace, fontSize = 13.sp, color = Suit.Text)
                        }
                    }
                    if (line.out.isNotEmpty()) {
                        Text(
                            line.out,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp,
                            lineHeight = 17.sp,
                            color = Suit.Muted,
                            modifier = Modifier.padding(top = 2.dp)
                        )
                    }
                }
            }
        }
        Row(
            Modifier.fillMaxWidth().background(Suit.Card).border(1.dp, Suit.Border)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("> ", fontFamily = FontFamily.Monospace, fontSize = 14.sp, color = Suit.Sage, fontWeight = FontWeight.Bold)
            BasicTextField(
                value = input,
                onValueChange = { input = it },
                singleLine = true,
                textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 14.sp, color = Suit.Text),
                cursorBrush = SolidColor(Suit.Accent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { submit() }),
                modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.width(8.dp))
            TextButton(onClick = { submit() }) { Text("Run", fontSize = 13.sp, color = Suit.Accent) }
        }
    }
}

@Composable
private fun SuitField(
    value: String,
    onValue: (String) -> Unit,
    label: String,
    visual: VisualTransformation = VisualTransformation.None,
    trailing: (@Composable () -> Unit)? = null
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValue,
        label = { Text(label, fontSize = 12.sp) },
        singleLine = true,
        visualTransformation = visual,
        trailingIcon = trailing,
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth(),
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = Suit.Text,
            unfocusedTextColor = Suit.Text,
            focusedBorderColor = Suit.Accent,
            unfocusedBorderColor = Suit.Border,
            cursorColor = Suit.Accent,
            focusedContainerColor = Suit.Card,
            unfocusedContainerColor = Suit.Card,
            focusedLabelColor = Suit.Muted,
            unfocusedLabelColor = Suit.Muted
        )
    )
}

@Composable
private fun SettingsScreen(engine: AiAgentEngine, sandbox: SandboxManager) {
    val cfg by engine.config.collectAsState()
    val context = LocalContext.current
    var baseUrl by remember(cfg) { mutableStateOf(cfg.baseUrl) }
    var apiKey by remember(cfg) { mutableStateOf(cfg.apiKey) }
    var model by remember(cfg) { mutableStateOf(cfg.model) }
    var maxTokens by remember(cfg) { mutableStateOf(cfg.maxTokens.toFloat()) }
    var vision by remember(cfg) { mutableStateOf(cfg.vision) }
    var showKey by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().background(Suit.Bg).verticalScroll(rememberScrollState())) {
        Header("Settings", "BYOK - any OpenAI-compatible endpoint")
        HorizontalDivider(color = Suit.Border)
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Provider presets", fontSize = 12.sp, color = Suit.Muted, fontWeight = FontWeight.Medium)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PROVIDER_PRESETS.forEach { p ->
                    SuitChip(p.name, selected = baseUrl == p.baseUrl) {
                        baseUrl = p.baseUrl
                        model = p.model
                    }
                }
            }
            SuitField(baseUrl, { baseUrl = it }, "Base URL")
            SuitField(model, { model = it }, "Model")
            SuitField(
                apiKey, { apiKey = it }, "API key",
                visual = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                trailing = {
                    TextButton(onClick = { showKey = !showKey }) {
                        Text(if (showKey) "Hide" else "Show", fontSize = 11.sp, color = Suit.Muted)
                    }
                }
            )
            Text("max_tokens: " + maxTokens.toInt(), fontSize = 13.sp, color = Suit.Text)
            Slider(
                value = maxTokens,
                onValueChange = { maxTokens = it },
                valueRange = 256f..8192f,
                colors = SliderDefaults.colors(thumbColor = Suit.Accent, activeTrackColor = Suit.Accent)
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Switch(
                    checked = vision,
                    onCheckedChange = { vision = it },
                    colors = SwitchDefaults.colors(checkedThumbColor = Suit.Sage, checkedTrackColor = Suit.SageSoft)
                )
                Spacer(Modifier.width(10.dp))
                Text("Vision inspection (screenshots sent to the model)", fontSize = 13.sp, color = Suit.Text)
            }
            Button(
                onClick = {
                    engine.updateConfig(
                        AgentConfig(baseUrl.trim(), apiKey.trim(), model.trim(), maxTokens.toInt(), vision)
                    )
                    Toast.makeText(context, "Settings saved", Toast.LENGTH_SHORT).show()
                },
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Suit.Accent, contentColor = Suit.OnAccent)
            ) { Text("Save settings", fontSize = 14.sp) }

            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                    .background(Suit.Card).border(1.dp, Suit.Border, RoundedCornerShape(16.dp))
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text("System", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Suit.Sage)
                Text(NativeCore.nativeVersion(), fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = Suit.Muted)
                Text("Sandbox: " + sandbox.root.absolutePath, fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = Suit.Muted)
                Text(
                    "Keys are stored with EncryptedSharedPreferences (AES-256). " +
                    "Context keeps the last 4 turns verbatim; older history is compressed. " +
                    "Runtime errors are truncated to 300 chars; up to 4 silent self-heal retries.",
                    fontSize = 11.sp, lineHeight = 16.sp, color = Suit.Muted
                )
            }
            TextButton(onClick = { engine.clearChat() }) {
                Text("Clear conversation", fontSize = 13.sp, color = Suit.Danger)
            }
            Spacer(Modifier.height(20.dp))
        }
    }
}
