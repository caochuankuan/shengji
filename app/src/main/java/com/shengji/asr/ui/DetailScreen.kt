package com.shengji.asr.ui

import android.content.Context
import android.content.Intent
import android.media.MediaPlayer
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Button
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.shengji.asr.app
import com.shengji.asr.core.ExportFormat
import com.shengji.asr.core.Languages
import com.shengji.asr.core.Segment
import com.shengji.asr.core.Segments
import com.shengji.asr.core.Subtitles
import com.shengji.asr.core.Text as Txt
import com.shengji.asr.data.Record
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt

private class Player(ctx: Context, uri: Uri) {
    var ready by mutableStateOf(false)
    var playing by mutableStateOf(false)
    var position by mutableFloatStateOf(0f)
    var duration by mutableFloatStateOf(0f)
    private val mp = MediaPlayer()

    init {
        try {
            mp.setDataSource(ctx, uri)
            mp.setOnPreparedListener { duration = it.duration / 1000f; ready = true }
            mp.setOnCompletionListener { playing = false }
            mp.setOnErrorListener { _, _, _ -> ready = false; playing = false; true }
            mp.prepareAsync()
        } catch (e: Exception) { ready = false }
    }

    fun toggle() {
        if (!ready) return
        if (playing) mp.pause() else mp.start()
        playing = !playing
    }

    fun seek(t: Float, play: Boolean = false) {
        if (!ready) return
        mp.seekTo((t * 1000).toInt())
        position = t
        if (play && !playing) { mp.start(); playing = true }
    }

    fun tick() { if (ready && playing) position = mp.currentPosition / 1000f }
    fun release() { ready = false; mp.release() }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun DetailScreen(id: String, snack: SnackbarHostState, onBack: () -> Unit, onRetranscribe: (Uri, String) -> Unit) {
    val ctx = LocalContext.current
    val app = ctx.app
    val scope = rememberCoroutineScope()
    var record by remember(id) { mutableStateOf<Record?>(null) }
    var loaded by remember(id) { mutableStateOf(false) }
    LaunchedEffect(id) {
        record = withContext(Dispatchers.IO) { app.records.get(id) }
        loaded = true
    }
    val r = record
    if (r == null) {
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background), contentAlignment = Alignment.Center) {
            if (loaded) Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("这条记录已不存在"); TextButton(onBack) { Text("返回") }
            } else CircularProgressIndicator()
        }
        return
    }

    val media = remember(id) {
        val wav = app.records.audioFile(id)
        if (wav.exists()) Uri.fromFile(wav) else r.meta.media?.let(Uri::parse)
    }
    val player = remember(media) { media?.let { Player(ctx, it) } }
    DisposableEffect(player) { onDispose { player?.release() } }
    LaunchedEffect(player?.playing) { while (player?.playing == true) { player.tick(); delay(100) } }

    val segments = remember(r.words) { Segments.split(r.words) }
    var menu by remember { mutableStateOf(false) }
    var exporting by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var relang by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<Segment?>(null) }
    var saveFormat by rememberSaveable { mutableStateOf(ExportFormat.TXT) }

    fun say(s: String) { scope.launch { snack.currentSnackbarData?.dismiss(); snack.showSnackbar(s) } }
    fun update(n: Record) { record = n; scope.launch(Dispatchers.IO) { app.records.save(n) } }
    fun render(f: ExportFormat): String { val p = app.settings.value; return Subtitles.export(f, r.words, p.cueWidth, p.tidyCues) }

    val saver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri != null) scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching { ctx.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(render(saveFormat).toByteArray()) } }.isSuccess
            }
            say(if (ok) "已保存" else "保存失败")
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snack) },
        topBar = {
            TopAppBar(
                title = { Text(r.meta.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") } },
                actions = {
                    IconButton({ copyText(ctx, Txt.render(r.words).trim()); say("已复制全文") }) { Icon(Icons.Outlined.ContentCopy, "复制全文") }
                    IconButton({ exporting = true }) { Icon(Icons.Outlined.FileDownload, "导出") }
                    Box {
                        IconButton({ menu = true }) { Icon(Icons.Outlined.MoreVert, "更多") }
                        DropdownMenu(menu, { menu = false }) {
                            DropdownMenuItem({ Text("重命名") }, { menu = false; renaming = true })
                            if (media != null) DropdownMenuItem({ Text("换种语言重新转写") }, { menu = false; relang = true })
                            DropdownMenuItem({ Text("删除", color = MaterialTheme.colorScheme.error) }, { menu = false; deleting = true })
                        }
                    }
                },
            )
        },
        bottomBar = {
            if (player != null && player.ready) Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
                Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 8.dp).navigationBarsPadding(), verticalAlignment = Alignment.CenterVertically) {
                    FilledIconButton(player::toggle) {
                        if (player.playing) Icon(Icons.Filled.Pause, "暂停") else Icon(Icons.Filled.PlayArrow, "播放")
                    }
                    Spacer(Modifier.width(12.dp))
                    Text(Txt.clock(player.position), style = MaterialTheme.typography.labelMedium)
                    Slider(player.position.coerceIn(0f, player.duration.coerceAtLeast(0.1f)), { player.seek(it) }, Modifier.weight(1f).padding(horizontal = 8.dp), valueRange = 0f..player.duration.coerceAtLeast(0.1f))
                    Text(Txt.clock(player.duration), style = MaterialTheme.typography.labelMedium)
                }
            }
        },
    ) { pad ->
        val canPlay = player?.ready == true
        val active = if (canPlay && (player!!.playing || player.position > 0)) segments.indexOfLast { it.start <= player.position + 0.05f } else -1
        LazyColumn(Modifier.fillMaxSize().padding(pad), contentPadding = PaddingValues(12.dp)) {
            item {
                Text("${formatDate(r.meta.created)} · ${r.meta.source.label} · ${Languages.name(r.meta.lang)} · ${Txt.clock(r.meta.duration)}",
                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 8.dp))
                Text(if (canPlay) "点按段落从这里播放，长按修改文字" else "点按段落修改文字",
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline, modifier = Modifier.padding(8.dp))
            }
            itemsIndexed(segments) { i, s ->
                Row(
                    Modifier.padding(top = if (s.paragraph) 14.dp else 0.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp))
                        .background(if (i == active) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.background)
                        .combinedClickable(onClick = { if (canPlay) player!!.seek(s.start, true) else editing = s }, onLongClick = { editing = s })
                        .padding(8.dp),
                ) {
                    Text(Txt.clock(s.start), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, modifier = Modifier.width(56.dp).padding(top = 5.dp))
                    Text(s.text, fontSize = 17.sp, lineHeight = 28.sp)
                }
            }
        }
    }

    if (exporting) ExportSheet(r, onDismiss = { exporting = false },
        onSave = { f -> saveFormat = f; exporting = false; saver.launch(fileName(r.meta.title, f)) },
        onShare = { f ->
            exporting = false
            scope.launch {
                val file = withContext(Dispatchers.IO) {
                    val dir = File(ctx.cacheDir, "exports").apply { deleteRecursively(); mkdirs() }
                    File(dir, fileName(r.meta.title, f)).apply { writeText(render(f)) }
                }
                val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", file)
                val send = Intent(Intent.ACTION_SEND).setType(f.mime).putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                ctx.startActivity(Intent.createChooser(send, "分享"))
            }
        },
        onCopy = { f -> exporting = false; copyText(ctx, render(f)); say("已复制") })

    editing?.let { s ->
        TextDialog("修改文字", s.text, onDismiss = { editing = null }) { t ->
            editing = null
            if (t.trim() != s.text) update(r.copy(words = Segments.replace(r.words, s, t)))
        }
    }
    if (renaming) TextDialog("重命名", r.meta.title, single = true, onDismiss = { renaming = false }) { t ->
        renaming = false
        if (t.isNotBlank()) update(r.copy(meta = r.meta.copy(title = t.trim())))
    }
    if (deleting) AlertDialog(
        onDismissRequest = { deleting = false },
        title = { Text("删除这条记录？") },
        text = { Text("文字和应用内保存的录音都会被删除，无法恢复。") },
        confirmButton = { TextButton({ deleting = false; if (player?.playing == true) player.toggle(); app.records.delete(id); onBack() }) { Text("删除", color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton({ deleting = false }) { Text("取消") } },
    )
    if (relang && media != null) LanguageSheet(r.meta.lang, { relang = false }, null) { relang = false; onRetranscribe(media, it) }
}

fun fileName(title: String, f: ExportFormat): String =
    title.replace(Regex("[\\\\/:*?\"<>|\\s]+"), "_").take(60).ifBlank { "transcript" } + "." + f.ext

@Composable
fun TextDialog(title: String, initial: String, single: Boolean = false, hint: String? = null, onDismiss: () -> Unit, onOk: (String) -> Unit) {
    var t by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                if (hint != null) { Text(hint, style = MaterialTheme.typography.bodySmall); Spacer(Modifier.height(8.dp)) }
                OutlinedTextField(t, { t = it }, Modifier.fillMaxWidth(), singleLine = single, maxLines = if (single) 1 else 8)
            }
        },
        confirmButton = { TextButton({ onOk(t) }) { Text("保存") } },
        dismissButton = { TextButton(onDismiss) { Text("取消") } },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ExportSheet(r: Record, onDismiss: () -> Unit, onSave: (ExportFormat) -> Unit, onShare: (ExportFormat) -> Unit, onCopy: (ExportFormat) -> Unit) {
    val settings = LocalContext.current.app.settings
    val prefs by settings.flow.collectAsStateWithLifecycle()
    var format by remember { mutableStateOf(ExportFormat.SRT) }
    val preview = remember(format, prefs.cueWidth, prefs.tidyCues) {
        Subtitles.export(format, r.words.take(300), prefs.cueWidth, prefs.tidyCues).take(600)
    }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 20.dp)) {
            Text("导出", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(horizontal = 16.dp))
            Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ExportFormat.entries.forEach { f -> FilterChip(format == f, { format = f }, { Text(f.ext.uppercase()) }) }
            }
            if (format != ExportFormat.TXT) {
                SliderRow("每条字幕长度", "约 ${prefs.cueWidth / 2} 个汉字", prefs.cueWidth.toFloat(), 20f..84f) { v -> settings.update { it.copy(cueWidth = v.roundToInt()) } }
                SwitchRow("去掉句尾标点", "移除每条字幕末尾的逗号和句号", prefs.tidyCues) { v -> settings.update { it.copy(tidyCues = v) } }
            }
            Surface(Modifier.fillMaxWidth().padding(16.dp).height(180.dp), shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceContainerHighest) {
                Text(preview, Modifier.verticalScroll(rememberScrollState()).padding(12.dp), fontFamily = FontFamily.Monospace, fontSize = 12.sp, lineHeight = 18.sp)
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton({ onCopy(format) }, Modifier.weight(1f)) { Text("复制") }
                OutlinedButton({ onShare(format) }, Modifier.weight(1f)) { Text("分享") }
                Button({ onSave(format) }, Modifier.weight(1.4f)) { Text("保存文件") }
            }
        }
    }
}
