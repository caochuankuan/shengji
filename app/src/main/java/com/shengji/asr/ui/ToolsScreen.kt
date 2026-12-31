package com.shengji.asr.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.view.inputmethod.InputMethodManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.outlined.ClosedCaption
import androidx.compose.material.icons.outlined.Keyboard
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.shengji.asr.app
import kotlin.math.roundToInt

@Composable
fun ToolsScreen(host: Host, tick: Int, onPacks: () -> Unit) {
    val ctx = LocalContext.current
    val app = ctx.app
    val prefs by app.settings.flow.collectAsStateWithLifecycle()
    val captionOn by app.work.captionActive.collectAsStateWithLifecycle()
    val imm = ctx.getSystemService(InputMethodManager::class.java)
    val hasMic = remember(tick) { ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED }
    val imeEnabled = remember(tick) { imm.enabledInputMethodList.any { it.packageName == ctx.packageName } }
    val imeActive = remember(tick) { Settings.Secure.getString(ctx.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)?.startsWith(ctx.packageName + "/") == true }
    var trial by rememberSaveable { mutableStateOf("") }
    val deviceSupported = Build.VERSION.SDK_INT >= 29
    var device by rememberSaveable { mutableStateOf(deviceSupported) }

    Column(Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
        ScreenTitle("工具") { Box(Modifier.padding(end = 8.dp)) { LanguageChip(onPacks = onPacks) } }

        Section {
            Header(Icons.Outlined.ClosedCaption, "悬浮实时字幕", "在其他应用上方显示字幕，适合看视频、网课和直播")
            Column(Modifier.padding(horizontal = 16.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(device, { device = true }, { Text("手机内部声音") }, enabled = deviceSupported && !captionOn)
                    FilterChip(!device, { device = false }, { Text("麦克风") }, enabled = !captionOn)
                }
                Text(
                    when {
                        !deviceSupported -> "识别手机内部声音需要 Android 10 及以上"
                        device -> "系统会请求录制或投射屏幕的授权，声记只读取声音。部分应用禁止录制其播放内容。"
                        else -> "识别周围的人说话，或外放的声音。"
                    },
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Box(Modifier.fillMaxWidth().padding(vertical = 12.dp).background(Color(0xFF5B6B73), RoundedCornerShape(12.dp)).padding(12.dp)) {
                    Text("字幕会像这样显示", color = Color.White, fontSize = prefs.captionSize.sp,
                        modifier = Modifier.fillMaxWidth().background(Color(0xFF101216).copy(alpha = prefs.captionOpacity), RoundedCornerShape(12.dp)).padding(12.dp))
                }
                if (captionOn) Button(host::stopCaptions, Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = RecordRed, contentColor = Color.White)) { Text("关闭字幕") }
                else Button({ host.startCaptions(device) }, Modifier.fillMaxWidth()) { Text("开启字幕") }
            }
            SliderRow("字号", "${prefs.captionSize}", prefs.captionSize.toFloat(), 12f..36f) { v -> app.settings.update { it.copy(captionSize = v.roundToInt()) } }
            SliderRow("行数", "${prefs.captionLines} 行", prefs.captionLines.toFloat(), 1f..6f, 4) { v -> app.settings.update { it.copy(captionLines = v.roundToInt()) } }
            SliderRow("背景不透明度", "${(prefs.captionOpacity * 100).roundToInt()}%", prefs.captionOpacity, 0.2f..1f) { v -> app.settings.update { it.copy(captionOpacity = v) } }
            SwitchRow("保存字幕到记录", "关闭字幕后自动保存，可导出 SRT", prefs.saveCaptions) { v -> app.settings.update { it.copy(saveCaptions = v) } }
        }

        Section {
            Header(Icons.Outlined.Keyboard, "离线语音输入法", "在任何应用的输入框里用语音打字")
            Step(1, "授予麦克风权限", hasMic, "授权", onClick = host::requestMic)
            Step(2, "启用「声记语音输入」", imeEnabled, "去启用") { host.openSettings(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)) }
            Step(3, "切换到声记语音输入", imeActive, "切换", enabled = imeEnabled) { imm.showInputMethodPicker() }
            OutlinedTextField(trial, { trial = it }, Modifier.fillMaxWidth().padding(16.dp), placeholder = { Text("点这里试一试") }, minLines = 2)
            SwitchRow("弹出键盘时自动开始", null, prefs.imeAutoStart) { v -> app.settings.update { it.copy(imeAutoStart = v) } }
            SwitchRow("说完自动停止", "检测到一句话说完或停顿后结束收音", prefs.imeAutoStop) { v -> app.settings.update { it.copy(imeAutoStop = v) } }
        }
    }
}

@Composable
private fun Header(icon: ImageVector, title: String, desc: String) {
    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(28.dp))
        Spacer(Modifier.width(14.dp))
        Column {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(desc, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun Step(n: Int, title: String, done: Boolean, action: String, enabled: Boolean = true, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(28.dp).background(if (done) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHighest, CircleShape), contentAlignment = Alignment.Center) {
            if (done) Icon(Icons.Filled.Check, "已完成", Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onPrimary)
            else Text("$n", style = MaterialTheme.typography.labelLarge)
        }
        Spacer(Modifier.width(14.dp))
        Text(title, Modifier.weight(1f))
        if (!done) FilledTonalButton(onClick, enabled = enabled) { Text(action) }
    }
}
