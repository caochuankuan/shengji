package com.shengji.asr

import android.app.Application
import android.content.ComponentCallbacks2
import android.content.Context
import com.shengji.asr.audio.AudioSource
import com.shengji.asr.audio.RecordSource
import com.shengji.asr.core.Languages
import com.shengji.asr.data.ModelStore
import com.shengji.asr.data.Records
import com.shengji.asr.data.Settings
import com.shengji.asr.engine.Engine
import com.shengji.asr.engine.LangNote
import com.shengji.asr.service.Work
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class App : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    lateinit var settings: Settings
    lateinit var models: ModelStore
    lateinit var records: Records
    lateinit var engine: Engine
    lateinit var work: Work

    /** The one thread every engine call runs on. */
    val engineThread: ExecutorService = Executors.newSingleThreadExecutor { r ->
        Thread(null, r, "asr-engine", 8L shl 20).apply { priority = Thread.MAX_PRIORITY - 1 }
    }

    var micFactory: () -> AudioSource = { RecordSource.mic() }

    override fun onCreate() {
        super.onCreate()
        settings = Settings(this)
        models = ModelStore(this, scope)
        records = Records(File(filesDir, "records"))
        engine = Engine(models.dir, models::prepare)
        work = Work(this)
    }

    fun warmUp() {
        val p = settings.value
        val choice = p.choice(models.installed.value)
        engineThread.execute { runCatching { engine.preload(choice.lang, p.engine()) } }
    }

    @Suppress("DEPRECATION")
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND) engineThread.execute { engine.trim() }
    }
}

val Context.app: App get() = applicationContext as App

fun LangNote.describe(): String = when (this) {
    is LangNote.Detected -> "已识别为${Languages.name(lang)}（${(p * 100).toInt()}%）"
    is LangNote.Missing -> "听起来像${Languages.baseName(lang)}，请先下载对应语言包"
    is LangNote.Unsure -> "未能确定语言，按${Languages.name(lang)}识别"
}
