package com.shengji.asr.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.AudioFile
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.shengji.asr.app
import com.shengji.asr.core.Languages
import com.shengji.asr.core.Text as Txt
import com.shengji.asr.data.Source
import com.shengji.asr.service.Phase
import com.shengji.asr.service.WorkState

@Composable
fun HomeScreen(host: Host, work: WorkState, onPacks: () -> Unit, onOpen: (String) -> Unit) {
    val app = LocalContext.current.app
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 720.dp).fillMaxSize()) {
            ScreenTitle(if (work.busy && work.source == Source.FILE) "文件转写" else "声记") {
                if (!work.busy) Box(Modifier.padding(end = 8.dp)) { LanguageChip(onPacks = onPacks) }
            }
            if (work.busy) {
                StatusLine(work)
                LiveText(work, Modifier.weight(1f).fillMaxWidth())
            } else {
                Idle(Modifier.weight(1f).fillMaxWidth(), onOpen)
            }
            Column(Modifier.fillMaxWidth().padding(bottom = 20.dp, top = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                if (work.busy && work.source == Source.FILE) {
                    FileProgress(work) { app.work.stop() }
                } else {
                    if (work.busy) Text(Txt.clock(work.seconds), fontSize = 28.sp, fontWeight = FontWeight.Light)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                        Box(Modifier.size(56.dp))
                        RecordButton(work) { if (work.busy) app.work.stop() else host.record() }
                        Box(Modifier.size(56.dp), contentAlignment = Alignment.Center) {
                            if (work.phase == Phase.RUNNING || work.phase == Phase.PAUSED) {
                                FilledTonalIconButton({ app.work.togglePause() }, Modifier.size(52.dp)) {
                                    if (work.phase == Phase.PAUSED) Icon(Icons.Filled.PlayArrow, "继续录音") else Icon(Icons.Filled.Pause, "暂停录音")
                                }
                            }
                        }
                    }
                    if (!work.busy) {
                        Text("点击开始录音", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.height(16.dp))
                        FilledTonalButton(host::pickFile) {
                            Icon(Icons.Outlined.AudioFile, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("导入音频或视频")
                        }
                    } else Text(if (work.phase == Phase.FINISHING) "正在精修文字…" else "点击结束并保存", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun Idle(modifier: Modifier, onOpen: (String) -> Unit) {
    val records by LocalContext.current.app.records.list.collectAsStateWithLifecycle()
    if (records.isEmpty()) {
        Column(modifier.padding(32.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
            Text("把声音变成文字", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(10.dp))
            Text("边说边出字，自动加标点和分段。\n也可以导入录音、视频，生成字幕文件。", textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant, lineHeight = 24.sp)
            Spacer(Modifier.height(16.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Lock, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(6.dp))
                Text("全程在本机识别，无需联网", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            }
        }
    } else {
        Column(modifier.verticalScroll(rememberScrollState())) {
            Text("最近记录", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
            records.take(3).forEach { RecordItem(it) { onOpen(it.id) } }
        }
    }
}

@Composable
private fun StatusLine(w: WorkState) {
    val s = when {
        w.phase == Phase.LOADING && w.detecting && w.source == Source.FILE -> "正在识别语言…"
        w.phase == Phase.LOADING -> "正在加载模型…"
        w.phase == Phase.PAUSED -> "已暂停"
        w.note != null -> w.note
        w.detecting -> "正在识别语言…"
        else -> Languages.name(w.lang)
    }
    Column(Modifier.padding(horizontal = 20.dp)) {
        if (w.source == Source.FILE) Text(w.title, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(s, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
    }
}

@Composable
private fun LiveText(w: WorkState, modifier: Modifier) {
    val scroll = rememberScrollState()
    val dim = MaterialTheme.colorScheme.onSurfaceVariant
    val shown = if (w.committed.length > 6000) "…" + w.committed.takeLast(6000) else w.committed
    val text = buildAnnotatedString {
        append(shown)
        withStyle(SpanStyle(color = dim)) { append(w.open) }
        withStyle(SpanStyle(color = dim.copy(alpha = 0.6f))) { append(w.tail) }
    }
    LaunchedEffect(scroll.maxValue) { scroll.animateScrollTo(scroll.maxValue) }
    Surface(modifier.padding(16.dp), shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Box(Modifier.verticalScroll(scroll).padding(20.dp)) {
            if (text.isEmpty()) Text(if (w.source == Source.FILE) "转写结果会显示在这里" else "请开始说话…", color = dim, fontSize = 18.sp)
            else Text(text, fontSize = 19.sp, lineHeight = 31.sp)
        }
    }
}

@Composable
private fun RecordButton(w: WorkState, onClick: () -> Unit) {
    val level by animateFloatAsState(if (w.phase == Phase.RUNNING) w.level else 0f, label = "level")
    val color = if (w.busy) RecordRed else MaterialTheme.colorScheme.primary
    Box(Modifier.size(128.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            drawCircle(color.copy(alpha = 0.14f), radius = size.minDimension / 2 * (0.72f + 0.28f * level))
        }
        Box(
            Modifier.size(80.dp).clip(CircleShape).background(color)
                .clickable(enabled = w.phase != Phase.FINISHING, role = Role.Button, onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            when {
                w.phase == Phase.FINISHING -> CircularProgressIndicator(Modifier.size(32.dp), color = Color.White, strokeWidth = 3.dp)
                w.busy -> Icon(Icons.Filled.Stop, "结束录音", Modifier.size(36.dp), tint = Color.White)
                else -> Icon(Icons.Filled.Mic, "开始录音", Modifier.size(36.dp), tint = MaterialTheme.colorScheme.onPrimary)
            }
        }
    }
}

@Composable
private fun FileProgress(w: WorkState, onStop: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        if (w.total > 0 && w.phase == Phase.RUNNING) {
            val p = (w.seconds / w.total).coerceIn(0f, 1f)
            LinearProgressIndicator({ p }, Modifier.fillMaxWidth())
            Spacer(Modifier.height(8.dp))
            Text("${(p * 100).toInt()}%  ·  ${Txt.clock(w.seconds)} / ${Txt.clock(w.total)}", color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            Spacer(Modifier.height(8.dp))
            Text(if (w.phase == Phase.FINISHING) "正在收尾…" else if (w.seconds > 0) "已处理 ${Txt.clock(w.seconds)}" else "准备中…", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.height(12.dp))
        OutlinedButton(onStop, enabled = w.phase != Phase.FINISHING) { Text("停止转写") }
    }
}
