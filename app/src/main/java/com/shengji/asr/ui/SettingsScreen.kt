package com.shengji.asr.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.FileOpen
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.shengji.asr.app
import com.shengji.asr.core.LanguagePack
import com.shengji.asr.core.Languages
import com.shengji.asr.data.PackState

@Composable
fun SettingsScreen(onPacks: () -> Unit) {
    val ctx = LocalContext.current
    val app = ctx.app
    val s = app.settings
    val prefs by s.flow.collectAsStateWithLifecycle()
    val installed by app.models.installed.collectAsStateWithLifecycle()
    var hot by remember { mutableStateOf(false) }
    var about by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
        ScreenTitle("设置")
        Section("识别") {
            ClickRow("语言包", "已安装 ${installed.size} 个，共 ${Languages.packs.size} 个", Icons.Outlined.Translate, onClick = onPacks)
            SwitchRow("高精度模式", "识别更准；关闭后速度更快", prefs.accurate) { v -> s.update { it.copy(accurate = v) } }
            SwitchRow("省电模式", "降低实时转写的处理器占用，适合较旧的手机", prefs.lowCpu) { v -> s.update { it.copy(lowCpu = v) } }
            SwitchRow("自动分段", "长文本按语义分成段落", prefs.paragraphs) { v -> s.update { it.copy(paragraphs = v) } }
            ClickRow("专有名词提示", prefs.hotwords.ifBlank { "填入人名、品牌等，提高识别准确率" }, Icons.Outlined.EditNote) { hot = true }
        }
        Section("存储") {
            SwitchRow("保留录音音频", "可回放和点按跳转，每小时约 110 MB", prefs.keepAudio) { v -> s.update { it.copy(keepAudio = v) } }
        }
        Section("关于") {
            ClickRow("声记 1.0.3", "开源许可与致谢", Icons.Outlined.Info) { about = true }
        }
    }

    if (hot) TextDialog("专有名词提示", prefs.hotwords, hint = "支持中文和英文，例如人名、公司名、产品名。用逗号、顿号、空格或换行分隔，中文词至少两个字。需开启高精度模式。", onDismiss = { hot = false }) { v ->
        hot = false; s.update { it.copy(hotwords = v.trim()) }
    }
    if (about) {
        val text = remember {
            "语音识别引擎与模型：TinyASR（github.com/dkaraush/tinyasr），Apache License 2.0。\n" +
                "模型主要使用 YODAS v3（ESPnet，CC BY 3.0）训练。乌兹别克语模型与 kotib.ai 合作训练。\n" +
                "人声检测：Silero VAD，MIT License。\n\n" +
                listOf("LICENSE-silero.txt", "LICENSE-tinyasr.txt").joinToString("\n\n") { f -> ctx.assets.open(f).bufferedReader().use { it.readText() } }
        }
        AlertDialog(onDismissRequest = { about = false }, title = { Text("开源许可") },
            text = { Text(text, Modifier.verticalScroll(rememberScrollState()), fontSize = 12.sp, lineHeight = 17.sp) },
            confirmButton = { TextButton({ about = false }) { Text("关闭") } })
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PacksScreen(onBack: () -> Unit, onImport: () -> Unit) {
    val app = LocalContext.current.app
    val store = app.models
    val installed by store.installed.collectAsStateWithLifecycle()
    val states by store.states.collectAsStateWithLifecycle()
    var query by remember { mutableStateOf("") }
    var removing by remember { mutableStateOf<LanguagePack?>(null) }
    val shown = Languages.packs.filter { p ->
        val q = query.trim()
        q.isEmpty() || p.id.contains(q, true) || p.langs.any { Languages.name(it).contains(q, true) || it.contains(q, true) }
    }.sortedBy { it.id !in installed }

    Scaffold(topBar = {
        TopAppBar(title = { Text("语言包") },
            navigationIcon = { IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") } },
            actions = { IconButton(onImport) { Icon(Icons.Outlined.FileOpen, "从文件导入语言包") } })
    }) { pad ->
        Column(Modifier.padding(pad)) {
            OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp), placeholder = { Text("搜索语言") },
                leadingIcon = { Icon(Icons.Outlined.Search, null) }, singleLine = true, shape = RoundedCornerShape(28.dp))
            Text("只有下载语言包时需要联网。下载困难时，可在电脑上下载 .tzf.gz 文件，再点右上角导入。",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(16.dp, 10.dp))
            if (shown.isEmpty()) Empty("没有找到这种语言")
            LazyColumn(Modifier.fillMaxSize()) {
                items(shown, key = { it.id }) { p ->
                    val st = states[p.id]
                    val have = p.id in installed
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(p.title)
                            when {
                                st is PackState.Downloading -> LinearProgressIndicator({ st.progress }, Modifier.fillMaxWidth().padding(top = 8.dp))
                                st is PackState.Failed -> Text(st.message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                                else -> Text(if (p.id == Languages.BUNDLED) "内置 · 简体和繁体" else if (have) "已下载" else "${p.mb} MB",
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        Spacer(Modifier.width(12.dp))
                        when {
                            p.id == Languages.BUNDLED -> {}
                            st is PackState.Downloading -> IconButton({ store.cancel(p) }) { Icon(Icons.Outlined.Close, "取消下载") }
                            have -> IconButton({ removing = p }) { Icon(Icons.Outlined.Delete, "删除${p.title}") }
                            else -> IconButton({ store.download(p) }) { Icon(Icons.Outlined.Download, "下载${p.title}", tint = MaterialTheme.colorScheme.primary) }
                        }
                    }
                }
            }
        }
    }
    removing?.let { p ->
        AlertDialog(onDismissRequest = { removing = null }, title = { Text("删除语言包？") }, text = { Text(p.title) },
            confirmButton = {
                TextButton({
                    removing = null
                    store.delete(p)
                    app.settings.update {
                        it.copy(lang = if (it.lang in p.langs) Languages.DEFAULT else it.lang, lastLang = if (it.lastLang in p.langs) Languages.DEFAULT else it.lastLang)
                    }
                }) { Text("删除") }
            },
            dismissButton = { TextButton({ removing = null }) { Text("取消") } })
    }
}
