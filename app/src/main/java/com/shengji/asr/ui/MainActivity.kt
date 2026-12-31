package com.shengji.asr.ui

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ListAlt
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Widgets
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.content.IntentCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.shengji.asr.app
import com.shengji.asr.service.CaptionService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Actions the screens ask the activity to perform. */
interface Host {
    fun record()
    fun pickFile()
    fun startCaptions(device: Boolean)
    fun stopCaptions()
    fun requestMic()
    fun importModel()
    fun openSettings(intent: Intent)
}

class MainActivity : ComponentActivity(), Host {
    private var afterMic: (() -> Unit)? = null
    private var afterOverlay: (() -> Unit)? = null
    private var shared by mutableStateOf<Uri?>(null)
    private var resumeTick by mutableIntStateOf(0)

    private val micPermission = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        val next = afterMic
        afterMic = null
        if (hasMic()) next?.invoke()
        else {
            toast("需要麦克风权限才能录音")
            if (!shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO))
                openSettings(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        }
    }
    private val filePicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val ok = runCatching { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }.isSuccess
            app.work.startFile(uri, persist = ok)
        }
    }
    private val modelPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) lifecycleScope.launch {
            toast("正在导入语言包…")
            val msg = withContext(Dispatchers.IO) {
                runCatching {
                    app.models.import(uri) { f -> app.engineThread.submit<List<String>> { app.engine.languagesOf(f) }.get() }
                }.fold({ "已导入：${it.title}" }, { "导入失败：这不是可用的 TinyASR 语言包" })
            }
            toast(msg)
        }
    }
    private val overlayPermission = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        val next = afterOverlay
        afterOverlay = null
        if (Settings.canDrawOverlays(this)) next?.invoke() else toast("需要允许显示在其他应用上层")
    }
    private val projection = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        if (r.resultCode == RESULT_OK && r.data != null) CaptionService.start(this, r.resultCode, r.data)
        else toast("已取消")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) handle(intent)
        app.warmUp()
        setContent { ShengJiTheme { Root() } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    override fun onResume() {
        super.onResume()
        resumeTick++
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) resumeTick++
    }

    private fun handle(intent: Intent?) {
        when (intent?.action) {
            Intent.ACTION_SEND -> IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)?.let {
                if (app.work.state.value.busy) toast("请先结束当前的转写任务") else shared = it
            }
            ACTION_MIC_PERMISSION -> withMic { toast("已获得麦克风权限，可以返回继续输入") }
        }
    }

    private fun hasMic() = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun withMic(next: () -> Unit) {
        if (hasMic()) { next(); return }
        afterMic = next
        val perms = mutableListOf(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= 33) perms += Manifest.permission.POST_NOTIFICATIONS
        micPermission.launch(perms.toTypedArray())
    }

    override fun requestMic() = withMic { resumeTick++ }
    override fun record() = withMic { app.work.startRecording() }
    override fun pickFile() = filePicker.launch(arrayOf("audio/*", "video/*", "application/ogg"))
    override fun importModel() = modelPicker.launch(arrayOf("*/*"))

    override fun startCaptions(device: Boolean) = withMic {
        val go = {
            if (device) {
                val mpm = getSystemService(MediaProjectionManager::class.java)
                val i = if (Build.VERSION.SDK_INT >= 34) mpm.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
                else mpm.createScreenCaptureIntent()
                projection.launch(i)
            } else CaptionService.start(this)
        }
        if (Settings.canDrawOverlays(this)) go() else {
            afterOverlay = go
            toast("请允许声记显示在其他应用上层")
            try {
                overlayPermission.launch(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            } catch (e: ActivityNotFoundException) { toast("请在系统设置中开启悬浮窗权限") }
        }
    }

    override fun stopCaptions() = CaptionService.stop(this)

    override fun openSettings(intent: Intent) {
        try { startActivity(intent) } catch (e: Exception) { toast("无法打开系统设置") }
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    @Composable
    private fun Root() {
        var tab by rememberSaveable { mutableIntStateOf(0) }
        var openId by rememberSaveable { mutableStateOf<String?>(null) }
        var showPacks by rememberSaveable { mutableStateOf(false) }
        val work by app.work.state.collectAsStateWithLifecycle()
        val snack = remember { SnackbarHostState() }
        var pending by remember { mutableStateOf<String?>(null) }

        LaunchedEffect(work.doneId, work.message, work.error) {
            work.doneId?.let { openId = it; showPacks = false }
            (work.error ?: work.message)?.let { pending = it }
            if (work.doneId != null || work.message != null || work.error != null) app.work.consume()
        }
        LaunchedEffect(pending) { pending?.let { snack.showSnackbar(it); pending = null } }

        val id = openId
        when {
            showPacks -> {
                BackHandler { showPacks = false }
                PacksScreen(onBack = { showPacks = false }, onImport = ::importModel)
            }
            id != null -> {
                BackHandler { openId = null }
                DetailScreen(id, snack, onBack = { openId = null }, onRetranscribe = { uri, lang ->
                    if (app.work.state.value.busy) toast("请先结束当前的转写任务")
                    else { app.work.startFile(uri, lang, persist = uri.scheme == "content"); openId = null; tab = 0 }
                })
            }
            else -> {
                BackHandler(tab != 0) { tab = 0 }
                Scaffold(
                    snackbarHost = { SnackbarHost(snack) },
                    bottomBar = {
                        NavigationBar {
                            listOf(
                                "转写" to Icons.Outlined.Mic,
                                "记录" to Icons.AutoMirrored.Outlined.ListAlt,
                                "工具" to Icons.Outlined.Widgets,
                                "设置" to Icons.Outlined.Settings,
                            ).forEachIndexed { i, (label, icon) ->
                                NavigationBarItem(selected = tab == i, onClick = { tab = i }, icon = { Icon(icon, null) }, label = { Text(label) })
                            }
                        }
                    },
                ) { pad ->
                    Box(Modifier.fillMaxSize().padding(pad)) {
                        when (tab) {
                            0 -> HomeScreen(this@MainActivity, work, onPacks = { showPacks = true }, onOpen = { openId = it })
                            1 -> RecordsScreen(onOpen = { openId = it })
                            2 -> ToolsScreen(this@MainActivity, resumeTick, onPacks = { showPacks = true })
                            else -> SettingsScreen(onPacks = { showPacks = true })
                        }
                    }
                }
            }
        }

        shared?.let { uri ->
            SharedFileDialog(onDismiss = { shared = null }, onStart = {
                shared = null; openId = null; showPacks = false; tab = 0
                app.work.startFile(uri)
            })
        }
    }

    companion object {
        const val ACTION_MIC_PERMISSION = "com.shengji.asr.MIC_PERMISSION"
    }
}
