package com.shengji.asr.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.shengji.asr.app
import com.shengji.asr.core.Languages

@Composable
fun ScreenTitle(title: String, actions: @Composable RowScope.() -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 16.dp, bottom = 8.dp).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        actions()
    }
}

@Composable
fun Section(title: String? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        if (title != null) Text(title, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 4.dp, bottom = 8.dp))
        Card(shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(vertical = 6.dp), content = content)
        }
    }
}

@Composable
fun SwitchRow(title: String, desc: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().toggleable(checked, role = Role.Switch, onValueChange = onChange).padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (desc != null) Text(desc, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked, null)
    }
}

@Composable
fun ClickRow(title: String, desc: String? = null, icon: ImageVector? = null, trailing: @Composable (() -> Unit)? = null, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) { Icon(icon, null, tint = MaterialTheme.colorScheme.primary); Spacer(Modifier.width(14.dp)) }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (desc != null) Text(desc, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        trailing?.invoke()
    }
}

@Composable
fun SliderRow(title: String, value: String, current: Float, range: ClosedFloatingPointRange<Float>, steps: Int = 0, onChange: (Float) -> Unit) {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(value, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Slider(current, onChange, valueRange = range, steps = steps)
    }
}

@Composable
fun LanguageChip(enabled: Boolean = true, onPacks: (() -> Unit)?) {
    val app = LocalContext.current.app
    val prefs by app.settings.flow.collectAsStateWithLifecycle()
    var open by remember { mutableStateOf(false) }
    AssistChip(
        onClick = { open = true }, enabled = enabled,
        label = { Text(Languages.name(prefs.lang)) },
        leadingIcon = { Icon(if (prefs.lang == Languages.AUTO) Icons.Outlined.AutoAwesome else Icons.Outlined.Translate, null, Modifier.size(18.dp)) },
        trailingIcon = { Icon(Icons.Outlined.ExpandMore, null, Modifier.size(18.dp)) },
    )
    if (open) LanguageSheet(prefs.lang, onDismiss = { open = false }, onPacks = onPacks?.let { { open = false; it() } }) {
        app.settings.selectLang(it); app.warmUp(); open = false
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LanguageSheet(selected: String?, onDismiss: () -> Unit, onPacks: (() -> Unit)?, onPick: (String) -> Unit) {
    val installed by LocalContext.current.app.models.installed.collectAsStateWithLifecycle()
    val langs = Languages.packs.filter { it.id in installed }.flatMap { it.langs }
    val colors = ListItemDefaults.colors(containerColor = Color.Transparent)
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Text("识别语言", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
        LazyColumn(Modifier.padding(bottom = 16.dp)) {
            item {
                ListItem(
                    headlineContent = { Text("自动识别语言") },
                    supportingContent = { Text(if (installed.size > 1) "在已下载的语言中自动判断" else "目前只有中文，下载其他语言包后更有用") },
                    leadingContent = { Icon(Icons.Outlined.AutoAwesome, null) },
                    trailingContent = { if (selected == Languages.AUTO) Icon(Icons.Outlined.Check, "已选") },
                    colors = colors, modifier = Modifier.clickable { onPick(Languages.AUTO) },
                )
            }
            items(langs) { l ->
                ListItem(
                    headlineContent = { Text(Languages.name(l)) },
                    leadingContent = { Icon(Icons.Outlined.Translate, null) },
                    trailingContent = { if (selected == l) Icon(Icons.Outlined.Check, "已选") },
                    colors = colors, modifier = Modifier.clickable { onPick(l) },
                )
            }
            if (onPacks != null) item {
                ListItem(
                    headlineContent = { Text("下载更多语言", color = MaterialTheme.colorScheme.primary) },
                    leadingContent = { Icon(Icons.Outlined.Download, null, tint = MaterialTheme.colorScheme.primary) },
                    colors = colors, modifier = Modifier.clickable(onClick = onPacks),
                )
            }
        }
    }
}

@Composable
fun SharedFileDialog(onDismiss: () -> Unit, onStart: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("转写分享的文件") },
        text = { Column { Text("选择文件里说的语言："); LanguageChip(onPacks = null) } },
        confirmButton = { TextButton(onStart) { Text("开始转写") } },
        dismissButton = { TextButton(onDismiss) { Text("取消") } },
    )
}

fun copyText(ctx: Context, text: String) {
    ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("转写", text))
}
