package com.axonai.blade

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.withStyle
import kotlinx.coroutines.delay

sealed class B {
    class P(val t: String) : B()
    class H(val lvl: Int, val t: String) : B()
    class Li(val mark: String, val t: String, val ind: Int) : B()
    class Q(val t: String) : B()
    class Code(val lang: String, val code: String) : B()
    class Tbl(val rows: List<List<String>>) : B()
    object Hr : B()
}

private val reH = Regex("^(#{1,6})\\s+(.*)$")
private val reHr = Regex("^\\s*([-*_])\\1{2,}\\s*$")
private val reUl = Regex("^(\\s*)[-*•]\\s+(.*)$")
private val reOl = Regex("^(\\s*)(\\d+)[.)]\\s+(.*)$")

fun parse(src: String): List<B> {
    val out = ArrayList<B>()
    val lines = src.split("\n")
    val para = StringBuilder()
    fun flush() {
        if (para.isNotEmpty()) { out.add(B.P(para.toString())); para.clear() }
    }
    var i = 0
    while (i < lines.size) {
        val l = lines[i]
        val tl = l.trimStart()
        if (tl.startsWith("```")) {
            flush()
            val lang = tl.removePrefix("```").trim()
            val sb = StringBuilder()
            i++
            while (i < lines.size && !lines[i].trimStart().startsWith("```")) {
                if (sb.isNotEmpty()) sb.append('\n')
                sb.append(lines[i])
                i++
            }
            out.add(B.Code(lang, sb.toString()))
            i++
            continue
        }
        if (tl.startsWith("|")) {
            flush()
            val rows = ArrayList<List<String>>()
            while (i < lines.size && lines[i].trim().startsWith("|")) {
                val cells = lines[i].trim().trim('|').split("|").map { it.trim() }
                val sep = cells.all { c -> c.isNotEmpty() && c.all { ch -> ch == '-' || ch == ':' } }
                if (!sep) rows.add(cells)
                i++
            }
            if (rows.isNotEmpty()) out.add(B.Tbl(rows))
            continue
        }
        if (l.isBlank()) { flush(); i++; continue }
        val mh = reH.find(tl)
        if (mh != null) {
            flush()
            out.add(B.H(mh.groupValues[1].length, mh.groupValues[2]))
            i++; continue
        }
        if (reHr.matches(l)) { flush(); out.add(B.Hr); i++; continue }
        val mu = reUl.find(l)
        if (mu != null) {
            flush()
            out.add(B.Li("•", mu.groupValues[2], mu.groupValues[1].length / 2))
            i++; continue
        }
        val mo = reOl.find(l)
        if (mo != null) {
            flush()
            out.add(B.Li(mo.groupValues[2] + ".", mo.groupValues[3], mo.groupValues[1].length / 2))
            i++; continue
        }
        if (tl.startsWith(">")) {
            flush()
            out.add(B.Q(tl.removePrefix(">").trim()))
            i++; continue
        }
        if (para.isNotEmpty()) para.append('\n')
        para.append(l.trimEnd())
        i++
    }
    flush()
    return out
}

fun AnnotatedString.Builder.md(s: String, accent: Color, codeBg: Color) {
    var i = 0
    val n = s.length
    while (i < n) {
        val ch = s[i]
        if (ch == '`') {
            val e = s.indexOf('`', i + 1)
            if (e > i) {
                withStyle(SpanStyle(fontFamily = FontFamily.Monospace, fontSize = 14.sp, background = codeBg)) {
                    append(s.substring(i + 1, e))
                }
                i = e + 1
                continue
            }
        }
        if (s.startsWith("**", i)) {
            val e = s.indexOf("**", i + 2)
            if (e > i + 2) {
                withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { md(s.substring(i + 2, e), accent, codeBg) }
                i = e + 2
                continue
            }
        }
        if ((ch == '*' || ch == '_') && i + 1 < n && s[i + 1] != ' ' && s[i + 1] != ch &&
            (ch == '*' || i == 0 || !s[i - 1].isLetterOrDigit())
        ) {
            val e = s.indexOf(ch, i + 1)
            if (e > i + 1 && s[e - 1] != ' ') {
                withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { md(s.substring(i + 1, e), accent, codeBg) }
                i = e + 1
                continue
            }
        }
        if (ch == '[') {
            val m = s.indexOf("](", i)
            val e = if (m > i) s.indexOf(')', m) else -1
            if (m > i && e > m) {
                withStyle(SpanStyle(color = accent, textDecoration = TextDecoration.Underline)) {
                    append(s.substring(i + 1, m))
                }
                i = e + 1
                continue
            }
        }
        append(ch)
        i++
    }
}

fun rich(t: String, p: Pal): AnnotatedString = buildAnnotatedString { md(t, Accent, p.user) }

fun copyText(ctx: Context, t: String) {
    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText("axon", t))
}

@Composable
fun Md(text: String, p: Pal) {
    val blocks = remember(text) { parse(text) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (b in blocks) {
            when (b) {
                is B.P -> Text(
                    text = rich(b.t, p), color = p.text, fontSize = 16.sp,
                    lineHeight = 25.sp, fontFamily = FontFamily.Serif
                )
                is B.H -> Text(
                    text = rich(b.t, p), color = p.text,
                    fontSize = when (b.lvl) {
                        1 -> 22.sp
                        2 -> 20.sp
                        3 -> 18.sp
                        else -> 16.sp
                    },
                    fontWeight = FontWeight.SemiBold, fontFamily = FontFamily.Serif,
                    modifier = Modifier.padding(top = 6.dp)
                )
                is B.Li -> Row(Modifier.padding(start = (b.ind * 18).dp)) {
                    Text(
                        b.mark, color = p.muted, fontSize = 16.sp, lineHeight = 25.sp,
                        modifier = Modifier.width(if (b.mark == "•") 18.dp else 26.dp)
                    )
                    Text(
                        text = rich(b.t, p), color = p.text, fontSize = 16.sp, lineHeight = 25.sp,
                        fontFamily = FontFamily.Serif, modifier = Modifier.weight(1f)
                    )
                }
                is B.Q -> Row(Modifier.height(IntrinsicSize.Min)) {
                    Box(Modifier.width(3.dp).fillMaxHeight().background(p.line))
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = rich(b.t, p), color = p.muted, fontSize = 16.sp,
                        lineHeight = 25.sp, fontFamily = FontFamily.Serif
                    )
                }
                is B.Hr -> Box(Modifier.fillMaxWidth().height(1.dp).background(p.line))
                is B.Code -> CodeBlock(b.lang, b.code, p)
                is B.Tbl -> {
                    val shape = RoundedCornerShape(10.dp)
                    Column(Modifier.fillMaxWidth().clip(shape).border(1.dp, p.line, shape)) {
                        b.rows.forEachIndexed { ri, row ->
                            if (ri > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(p.line))
                            Row(Modifier.fillMaxWidth().background(if (ri == 0) p.user else Color.Transparent)) {
                                row.forEach { cell ->
                                    Text(
                                        text = rich(cell, p), color = p.text, fontSize = 14.sp,
                                        fontWeight = if (ri == 0) FontWeight.SemiBold else FontWeight.Normal,
                                        modifier = Modifier.weight(1f).padding(8.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun CodeBlock(lang: String, code: String, p: Pal) {
    val ctx = LocalContext.current
    var done by remember { mutableStateOf(false) }
    LaunchedEffect(done) {
        if (done) { delay(1500); done = false }
    }
    val shape = RoundedCornerShape(12.dp)
    Column(Modifier.fillMaxWidth().clip(shape).background(p.user).border(1.dp, p.line, shape)) {
        Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(lang.ifBlank { "code" }, color = p.muted, fontSize = 12.sp, modifier = Modifier.weight(1f))
            Text(
                if (done) "Göçürildi ✓" else "Göçür", color = p.muted, fontSize = 12.sp,
                modifier = Modifier.clickable { copyText(ctx, code); done = true }.padding(8.dp)
            )
        }
        Text(
            code, color = p.text, fontSize = 13.sp, lineHeight = 19.sp, fontFamily = FontFamily.Monospace,
            modifier = Modifier.horizontalScroll(rememberScrollState()).padding(start = 12.dp, end = 12.dp, bottom = 12.dp)
        )
    }
}
