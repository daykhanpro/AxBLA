package com.axonai.blade

import android.content.Context
import android.content.SharedPreferences
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

val Accent = Color(0xFFD97757)

class Pal(val bg: Color, val user: Color, val text: Color, val muted: Color, val input: Color, val line: Color)

val LightPal = Pal(Color(0xFFFAF9F5), Color(0xFFF0EEE6), Color(0xFF141413), Color(0xFF83827D), Color.White, Color(0xFFE5E3DB))
val DarkPal = Pal(Color(0xFF262624), Color(0xFF3A3A37), Color(0xFFF5F4ED), Color(0xFF9C9A92), Color(0xFF30302E), Color(0xFF4A4A46))

class Conv(val id: Long, t: String) {
    var title by mutableStateOf(t)
    val msgs = mutableStateListOf<Pair<String, String>>()
}

fun loadConvs(prefs: SharedPreferences): List<Conv> = runCatching {
    val a = JSONArray(prefs.getString("h", "[]") ?: "[]")
    (0 until a.length()).map { i ->
        val o = a.getJSONObject(i)
        val c = Conv(o.getLong("id"), o.getString("t"))
        val m = o.getJSONArray("m")
        for (k in 0 until m.length()) {
            val x = m.getJSONArray(k)
            c.msgs.add(x.getString(0) to x.getString(1))
        }
        c
    }
}.getOrDefault(emptyList())

fun saveConvs(prefs: SharedPreferences, convs: List<Conv>) {
    val a = JSONArray()
    convs.forEach { c ->
        val m = JSONArray()
        c.msgs.forEach { m.put(JSONArray().put(it.first).put(it.second)) }
        a.put(JSONObject().put("id", c.id).put("t", c.title).put("m", m))
    }
    prefs.edit().putString("h", a.toString()).apply()
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val dark = isSystemInDarkTheme()
            val p = if (dark) DarkPal else LightPal
            val scheme = if (dark) darkColorScheme(primary = Accent) else lightColorScheme(primary = Accent)
            MaterialTheme(colorScheme = scheme) { Chat(p) }
        }
    }
}

@Composable
fun Spin(size: Int = 24) {
    val t = rememberInfiniteTransition(label = "spin")
    val a by t.animateFloat(
        initialValue = 0f, targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(2400, easing = LinearEasing)), label = "rot"
    )
    Text("✻", color = Accent, fontSize = size.sp, modifier = Modifier.rotate(a))
}

@Composable
fun Act(label: String, p: Pal, onClick: () -> Unit) {
    Text(label, color = p.muted, fontSize = 13.sp, modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { onClick() }.padding(horizontal = 8.dp, vertical = 6.dp))
}

@Composable
fun Chat(p: Pal) {
    val ctx = LocalContext.current
    val prefs = remember { ctx.getSharedPreferences("axon", Context.MODE_PRIVATE) }
    var saved by remember { mutableStateOf(prefs.getString("k", "") ?: "") }
    val convs = remember { mutableStateListOf<Conv>().apply { addAll(loadConvs(prefs)) } }
    var cur by remember { mutableStateOf<Conv?>(null) }
    var dialog by remember { mutableStateOf(false) }
    var input by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var job by remember { mutableStateOf<Job?>(null) }
    val gen = remember { IntArray(1) }
    val scope = rememberCoroutineScope()
    val list = rememberLazyListState()
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val key = saved.ifBlank { BuildConfig.DEFAULT_KEY.ifBlank { Cfg.API_KEY } }
    val ms: List<Pair<String, String>> = cur?.msgs ?: emptyList()
    val lastLen = ms.lastOrNull()?.second?.length ?: 0

    LaunchedEffect(ms.size, lastLen) {
        if (ms.isNotEmpty()) list.scrollBy(100000f)
    }

    fun stop() {
        gen[0]++
        abort()
        job?.cancel()
        busy = false
        cur?.msgs?.let {
            if (it.isNotEmpty() && it.last().first == "model" && it.last().second.isEmpty()) it.removeAt(it.lastIndex)
        }
        saveConvs(prefs, convs)
    }

    fun reply(c: Conv) {
        gen[0]++
        val my = gen[0]
        busy = true
        val hist = c.msgs.toList()
        c.msgs.add("model" to "")
        val idx = c.msgs.lastIndex
        job = scope.launch {
            val sb = StringBuilder()
            try {
                withContext(Dispatchers.IO) {
                    stream(key, hist) { t ->
                        sb.append(t)
                        if (gen[0] == my && idx < c.msgs.size) c.msgs[idx] = "model" to sb.toString()
                    }
                }
                if (sb.isEmpty() && gen[0] == my) c.msgs[idx] = "model" to "⚠ Jogap gelmedi."
            } catch (e: Exception) {
                if (isActive && gen[0] == my && idx < c.msgs.size) {
                    c.msgs[idx] = "model" to (sb.toString() + "\n\n⚠ " + (e.message ?: "Error")).trim()
                }
            }
            if (gen[0] == my) {
                busy = false
                if (idx < c.msgs.size && c.msgs[idx].second.isEmpty()) c.msgs.removeAt(idx)
            }
            saveConvs(prefs, convs)
        }
    }

    fun send() {
        val q = input.trim()
        if (q.isEmpty() || busy) return
        if (key.isBlank()) { dialog = true; return }
        var c = cur
        if (c == null) {
            c = Conv(System.currentTimeMillis(), q.take(40).replace("\n", " "))
            convs.add(0, c)
            cur = c
        }
        input = ""
        c.msgs.add("user" to q)
        reply(c)
    }

    fun retry() {
        val c = cur ?: return
        if (busy || c.msgs.isEmpty()) return
        if (c.msgs.last().first == "model") c.msgs.removeAt(c.msgs.lastIndex)
        if (c.msgs.isNotEmpty() && c.msgs.last().first == "user") reply(c)
    }

    BackHandler(enabled = drawer.isOpen) { scope.launch { drawer.close() } }

    ModalNavigationDrawer(
        drawerState = drawer,
        drawerContent = {
            ModalDrawerSheet(drawerContainerColor = p.bg) {
                Column(Modifier.fillMaxHeight().padding(16.dp)) {
                    Text("Axon Ai", color = p.text, fontSize = 22.sp, fontFamily = FontFamily.Serif)
                    Spacer(Modifier.height(12.dp))
                    Text(
                        "+ Täze çat", color = Accent, fontSize = 16.sp,
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                            .clickable { stop(); cur = null; scope.launch { drawer.close() } }.padding(12.dp)
                    )
                    Text("Çatlar", color = p.muted, fontSize = 13.sp, modifier = Modifier.padding(start = 12.dp, top = 12.dp, bottom = 4.dp))
                    LazyColumn(Modifier.weight(1f)) {
                        items(convs, key = { it.id }) { c ->
                            Row(
                                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                                    .background(if (c === cur) p.user else Color.Transparent)
                                    .clickable { stop(); cur = c; scope.launch { drawer.close() } }
                                    .padding(start = 12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(c.title, color = p.text, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(vertical = 12.dp))
                                Text(
                                    "✕", color = p.muted, fontSize = 14.sp,
                                    modifier = Modifier.clickable {
                                        if (c === cur) { stop(); cur = null }
                                        convs.remove(c)
                                        saveConvs(prefs, convs)
                                    }.padding(12.dp)
                                )
                            }
                        }
                    }
                    Text(
                        "API açar", color = p.muted, fontSize = 15.sp,
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                            .clickable { dialog = true; scope.launch { drawer.close() } }.padding(12.dp)
                    )
                }
            }
        }
    ) {
        Column(Modifier.fillMaxSize().background(p.bg).safeDrawingPadding()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(
                    Modifier.size(44.dp).clip(CircleShape).clickable { scope.launch { drawer.open() } },
                    verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    repeat(3) { Box(Modifier.width(18.dp).height(2.dp).background(p.text)) }
                }
                Text(
                    cur?.title ?: "Axon Ai", color = p.text, fontSize = 17.sp, fontFamily = FontFamily.Serif,
                    textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(horizontal = 8.dp)
                )
                Text(
                    "+", color = Accent, fontSize = 28.sp, textAlign = TextAlign.Center,
                    modifier = Modifier.size(44.dp).clip(CircleShape).clickable { stop(); cur = null }.wrapContentSize()
                )
            }

            Box(Modifier.weight(1f).fillMaxWidth()) {
                if (ms.isEmpty()) {
                    Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("✻", color = Accent, fontSize = 48.sp)
                        Spacer(Modifier.height(12.dp))
                        Text("Salam! Näme kömek edeýin?", color = p.text, fontSize = 24.sp, fontFamily = FontFamily.Serif)
                        Spacer(Modifier.height(4.dp))
                        Text("Axon Ai", color = p.muted, fontSize = 14.sp)
                    }
                } else {
                    LazyColumn(
                        Modifier.fillMaxSize(), state = list,
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(18.dp)
                    ) {
                        itemsIndexed(ms) { i, m ->
                            if (m.first == "user") {
                                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
                                    Text(
                                        m.second, color = p.text, fontSize = 16.sp,
                                        modifier = Modifier.widthIn(max = 300.dp).clip(RoundedCornerShape(18.dp)).background(p.user).padding(horizontal = 14.dp, vertical = 10.dp)
                                    )
                                }
                            } else {
                                val streaming = busy && i == ms.lastIndex
                                Column {
                                    if (m.second.isEmpty()) Spin() else SelectionContainer { Md(m.second, p) }
                                    if (streaming && m.second.isNotEmpty()) {
                                        Spacer(Modifier.height(8.dp))
                                        Spin(18)
                                    }
                                    if (!streaming && m.second.isNotEmpty()) {
                                        Row(Modifier.padding(top = 4.dp, start = (-8).dp)) {
                                            Act("Göçür", p) {
                                                copyText(ctx, m.second)
                                                Toast.makeText(ctx, "Göçürildi", Toast.LENGTH_SHORT).show()
                                            }
                                            if (i == ms.lastIndex) Act("Gaýtala", p) { retry() }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            val shape = RoundedCornerShape(26.dp)
            Row(
                Modifier.fillMaxWidth().padding(12.dp).clip(shape).background(p.input).border(1.dp, p.line, shape)
                    .padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.Bottom
            ) {
                BasicTextField(
                    value = input, onValueChange = { input = it },
                    modifier = Modifier.weight(1f).padding(bottom = 7.dp),
                    textStyle = TextStyle(color = p.text, fontSize = 16.sp),
                    cursorBrush = SolidColor(Accent), maxLines = 6,
                    decorationBox = { inner ->
                        Box {
                            if (input.isEmpty()) Text("Axon Ai-a ýaz", color = p.muted, fontSize = 16.sp)
                            inner()
                        }
                    }
                )
                Spacer(Modifier.width(8.dp))
                Box(
                    Modifier.size(36.dp).clip(CircleShape)
                        .background(if (!busy && input.isBlank()) p.line else Accent)
                        .clickable { if (busy) stop() else send() },
                    contentAlignment = Alignment.Center
                ) {
                    if (busy) Box(Modifier.size(12.dp).background(Color.White, RoundedCornerShape(2.dp)))
                    else Text("↑", color = Color.White, fontSize = 18.sp)
                }
            }
        }
    }

    if (dialog) {
        var tmp by remember { mutableStateOf(saved) }
        AlertDialog(
            onDismissRequest = { dialog = false },
            containerColor = p.bg, titleContentColor = p.text, textContentColor = p.text,
            title = { Text("Gemini API açar") },
            text = {
                OutlinedTextField(
                    value = tmp, onValueChange = { tmp = it }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    placeholder = { Text("AIza…") }
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    saved = tmp.trim()
                    prefs.edit().putString("k", saved).apply()
                    dialog = false
                }) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { dialog = false }) { Text("Ýap") } }
        )
    }
}
