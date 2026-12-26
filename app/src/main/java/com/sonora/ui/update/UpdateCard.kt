package com.sonora.ui.update

import com.sonora.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sonora.BuildConfig
import com.sonora.data.*
import java.util.Locale

private val gold = Color(0xFFE9CA94)
private val muted = Color(0xFFC0BDBA)
private val line = Color.White.copy(.1f)
private fun mb(bytes: Long) = String.format(Locale.ROOT, "%.1f MB", bytes / 1_000_000.0)

internal data class Note(val heading: Boolean, val bullet: Boolean, val spans: List<Span>)
internal data class Span(val text: String, val bold: Boolean = false, val code: Boolean = false)
private val inline = Regex("""\*\*([^*]+)\*\*|`([^`]+)`""")
private val prefix = Regex("""^(#{1,6}|[-*+])\s+""")
internal fun notes(body: String) = body.take(6000).lineSequence().map { it.trim().take(500) }
    .filter { it.isNotEmpty() && it != "---" }.take(50).map { raw ->
        val marker = prefix.find(raw)?.value.orEmpty()
        val content = raw.drop(marker.length)
        val pieces = buildList {
            var start = 0
            inline.findAll(content).forEach { match ->
                if (match.range.first > start) add(Span(content.substring(start, match.range.first)))
                val bold = match.groups[1] != null
                add(Span(match.groupValues[if (bold) 1 else 2], bold, !bold))
                start = match.range.last + 1
            }
            if (start < content.length) add(Span(content.substring(start)))
        }
        Note(marker.startsWith('#'), marker.isNotEmpty() && !marker.startsWith('#'), pieces)
    }.toList()

@Composable
private fun ChangeLog(body: String) {
    for (note in remember(body) { notes(body) }) {
        Row(Modifier.padding(top = if (note.heading) 14.dp else 8.dp)) {
            if (note.bullet) Text("•", Modifier.width(18.dp), color = gold)
            Text(buildAnnotatedString {
                note.spans.forEach {
                    when {
                        it.code -> withStyle(SpanStyle(color = gold, fontFamily = FontFamily.Monospace, background = Color.White.copy(.06f))) { append(it.text) }
                        it.bold -> withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = Color.White)) { append(it.text) }
                        else -> append(it.text)
                    }
                }
            }, color = if (note.heading) Color.White else muted, fontSize = if (note.heading) 16.sp else 14.sp,
                fontWeight = if (note.heading) FontWeight.SemiBold else FontWeight.Normal, lineHeight = 21.sp)
        }
    }
}

@Composable
internal fun UpdateCard(
    release: Release, state: UpdateState, action: () -> Unit, later: () -> Unit, github: () -> Unit,
    banner: @Composable () -> Unit = {},
) {
    val shape = RoundedCornerShape(28.dp)
    val apk = release.apk
    val blocked = apk != null && apk.digest == null && release.sums == null
    val fallback = apk == null || blocked
    CompositionLocalProvider(LocalContentColor provides Color.White) {
        Column(Modifier.widthIn(max = 420.dp).fillMaxWidth().heightIn(max = 720.dp)
            .background(Brush.linearGradient(listOf(Color(0xFF312D28), Color(0xFF18181B), Color(0xFF101014))), shape)
            .border(1.dp, line, shape).padding(horizontal = 22.dp)) {
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(vertical = 24.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.width(24.dp).height(2.dp).background(gold))
                    Text("SONORA", Modifier.padding(start = 10.dp), letterSpacing = 3.sp, fontSize = 11.sp, color = gold, fontWeight = FontWeight.Bold)
                }
                Text(stringResource(R.string.upd_title), Modifier.padding(top = 10.dp), fontSize = 27.sp, lineHeight = 32.sp, letterSpacing = (-.6).sp, fontWeight = FontWeight.SemiBold)
                Text(stringResource(if (fallback) R.string.upd_info else R.string.upd_subtitle, release.tag),
                    Modifier.padding(top = 5.dp), fontSize = 14.sp, color = muted)
                Text(BuildConfig.VERSION_NAME + "  →  " + release.tag.removePrefix("v") + (apk?.let { "   ·   " + mb(it.size) } ?: ""),
                    Modifier.padding(top = 14.dp).background(gold.copy(.08f), CircleShape).border(1.dp, gold.copy(.22f), CircleShape)
                        .padding(horizontal = 12.dp, vertical = 6.dp), color = gold, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                if (blocked || apk == null) Text(if (blocked) stringResource(R.string.upd_no_sum) else stringResource(R.string.upd_none), Modifier.padding(top = 12.dp), color = gold)
                HorizontalDivider(Modifier.padding(vertical = 20.dp), color = line)
                Text(stringResource(R.string.upd_notes), fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
                banner()
                ChangeLog(release.notes.ifBlank { stringResource(R.string.upd_more) })
            }
            HorizontalDivider(color = line)
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(top = 16.dp, bottom = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                when (state) {
                    is UpdateState.Downloading -> {
                        val total = requireNotNull(apk).size.coerceAtLeast(1)
                        val fraction = state.bytes.toFloat() / total
                        LinearProgressIndicator({ fraction }, Modifier.fillMaxWidth(), color = gold, trackColor = line)
                        Text("" + (fraction * 100).toInt() + "%   ·   " + mb(state.bytes) + " / " + mb(total), Modifier.padding(top = 8.dp), color = gold)
                        TextButton(action) { Text(stringResource(R.string.upd_cancel), color = Color.White) }
                    }
                    UpdateState.Verifying, UpdateState.Checking -> {
                        CircularProgressIndicator(Modifier.size(22.dp), color = gold, strokeWidth = 2.dp)
                        Text(if (state == UpdateState.Verifying) stringResource(R.string.upd_verify) else stringResource(R.string.upd_checking), Modifier.padding(12.dp))
                    }
                    else -> {
                        if (state is UpdateState.Error) Text(stringResource(state.reason.label, state.reason.status), Modifier.padding(bottom = 12.dp), color = Color(0xFFFFBDA9))
                        val ready = state is UpdateState.ReadyToInstall
                        val web = fallback && state !is UpdateState.Error
                        Button(if (web) github else action, Modifier.fillMaxWidth().heightIn(min = 50.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = gold, contentColor = Color(0xFF211C15))) {
                            Text(when {
                                ready -> stringResource(R.string.upd_install)
                                state is UpdateState.Error -> stringResource(R.string.upd_retry)
                                web -> stringResource(R.string.upd_web)
                                else -> stringResource(R.string.upd_download)
                            }, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        }
                        TextButton(later) { Text(if (ready) stringResource(R.string.upd_later) else stringResource(R.string.upd_remind), color = Color.White) }
                        if (!web) TextButton(github) { Text(stringResource(R.string.upd_web), color = muted, fontSize = 12.sp) }
                    }
                }
            }
        }
    }
}
