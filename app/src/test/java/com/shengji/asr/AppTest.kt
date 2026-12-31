package com.shengji.asr

import android.Manifest
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.TextView
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.shengji.asr.audio.AudioSource
import com.shengji.asr.core.*
import com.shengji.asr.data.Record
import com.shengji.asr.data.RecordMeta
import com.shengji.asr.data.Records
import com.shengji.asr.data.Source
import com.shengji.asr.ime.VoiceImeService
import com.shengji.asr.service.CaptionService
import com.shengji.asr.ui.MainActivity
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowSettings
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w400dp-h860dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AppTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val app: App get() = ApplicationProvider.getApplicationContext()
    private val audio = File(System.getProperty("shengji.audio").orEmpty(), "zh.wav")
    private val shots = System.getenv("SHENGJI_SHOTS")?.let { File(it).apply { mkdirs() } }

    private fun requireEngine() = assumeTrue(File("../native/build/host/libshengji.so").exists() && audio.exists())

    private fun sample(): FloatArray {
        val b = audio.readBytes()
        val bb = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
        var i = 12
        while (String(b, i, 4) != "data") i += 8 + bb.getInt(i + 4)
        return FloatArray(bb.getInt(i + 4) / 2) { bb.getShort(i + 8 + it * 2) / 32768f }
    }

    private fun fakeMic(x: FloatArray, delayMs: Long = 5) = {
        object : AudioSource {
            var pos = 0
            override fun read(): FloatArray {
                Thread.sleep(delayMs)
                val c = FloatArray(1600)
                if (pos < x.size) System.arraycopy(x, pos, c, 0, minOf(1600, x.size - pos))
                pos += 1600
                return c
            }
            override fun close() {}
        }
    }

    private fun waitFor(what: String, ms: Long = 60000, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (!cond()) {
            if (System.currentTimeMillis() > end) fail("timeout: $what; state=${app.work.state.value}")
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(30)
        }
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun shot(v: View, name: String) {
        val dir = shots ?: return
        val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        v.draw(Canvas(bmp))
        File(dir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun shot(s: ActivityScenario<MainActivity>, name: String) {
        rule.waitForIdle()
        s.onActivity { shot(it.window.decorView, name) }
    }

    private fun words(text: String) = Subtitles.retime(text, 0f, text.length * 0.2f, true)

    @Test fun storageAndDictation() {
        val dir = kotlin.io.path.createTempDirectory().toFile()
        val r = Records(dir)
        val w = words("你好世界。")
        r.save(Record(RecordMeta("a", "标题", 1L, Source.FILE, "zh-Hans", 2f, "", "content://x"), w))
        val again = Records(dir)
        assertEquals("你好世界。", again.list.value.single().preview)
        assertEquals(w, again.get("a")!!.words)
        again.delete("a")
        assertTrue(again.list.value.isEmpty())

        val log = ArrayList<String>()
        val sink = object : TextSink {
            override fun compose(text: String) { log += "~$text" }
            override fun commit(text: String) { log += "+$text" }
        }
        val a = Word("Hello", 0f, 1f); val b = Word("world.", 1f, 2f)
        val d = Dictation(sink, false, 'x')
        d.apply(listOf(AsrEvent.Partial(emptyList(), listOf(a))))
        d.apply(listOf(AsrEvent.Commit(listOf(a)), AsrEvent.Partial(emptyList(), listOf(b))))
        d.apply(listOf(AsrEvent.Commit(listOf(b))))
        d.finish()
        assertEquals(listOf("~ Hello", "+ Hello", "~ world.", "+ world."), log)

        log.clear()
        val held = Dictation(sink, true, null)
        held.apply(listOf(AsrEvent.Commit(listOf(a))))
        held.apply(listOf(AsrEvent.Replace(listOf(b))))
        held.finish()
        assertEquals(listOf("~Hello", "~world.", "+world."), log)
    }

    @Test fun browseScreens() {
        app.records.save(Record(RecordMeta("r1", "周会纪要", System.currentTimeMillis(), Source.FILE, "zh-Hans", 12f, ""),
            words("今天我们讨论新版本的发布计划。设计稿已经确认，开发预计下周三完成。") + Word("\n\n", 7f, 7f, true) + Subtitles.retime("测试同学请提前准备好用例。", 8f, 11f, true)))
        ActivityScenario.launch(MainActivity::class.java).use { s ->
            rule.onNodeWithText("最近记录").assertIsDisplayed()
            shot(s, "home")
            rule.onNodeWithText("简体中文").performClick()
            rule.onNodeWithText("繁体中文").performClick()
            assertEquals("zh-Hant", app.settings.value.lang)

            rule.onNodeWithText("记录").performClick()
            rule.onNodeWithText("搜索标题或内容").performTextInput("用例")
            rule.waitUntil(5000) { rule.onAllNodesWithText("周会纪要").fetchSemanticsNodes().isNotEmpty() }
            shot(s, "records")
            rule.onNodeWithText("周会纪要").performClick()
            rule.waitUntil(5000) { rule.onAllNodesWithText("测试同学请提前准备好用例。").fetchSemanticsNodes().isNotEmpty() }
            shot(s, "detail")
            rule.onNodeWithContentDescription("导出").performClick()
            rule.waitUntil(5000) { rule.onAllNodesWithText("-->", substring = true).fetchSemanticsNodes().isNotEmpty() }
            rule.onNodeWithText("VTT").performClick()
            rule.waitUntil(5000) { rule.onAllNodesWithText("WEBVTT", substring = true).fetchSemanticsNodes().isNotEmpty() }
            rule.onNodeWithText("复制").performClick()
            rule.onNodeWithContentDescription("返回").performClick()

            rule.onNodeWithText("工具").performClick()
            rule.onNodeWithText("悬浮实时字幕").assertIsDisplayed()
            shot(s, "tools")
            rule.onNodeWithText("设置").performClick()
            shot(s, "settings")
            rule.onNodeWithText("省电模式").performClick()
            assertTrue(app.settings.value.lowCpu)
            rule.onNodeWithText("语言包").performClick()
            rule.onNodeWithText("搜索语言").performTextInput("粤")
            rule.onNodeWithContentDescription("下载粤语").assertIsDisplayed()
            rule.onNode(hasSetTextAction()).performTextClearance()
            shot(s, "packs")
        }
    }

    @Test fun recordFlow() {
        requireEngine()
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        app.micFactory = fakeMic(sample(), 20)
        ActivityScenario.launch(MainActivity::class.java).use { s ->
            shot(s, "empty")
            rule.onNodeWithContentDescription("开始录音").performClick()
            waitFor("live text") { app.work.state.value.committed.contains("材料") }
            shot(s, "recording")
            rule.onNodeWithContentDescription("暂停录音").performClick()
            rule.onNodeWithText("已暂停").assertIsDisplayed()
            rule.onNodeWithContentDescription("继续录音").performClick()
            rule.onNodeWithContentDescription("结束录音").performClick()
            waitFor("saved") { app.records.list.value.isNotEmpty() }
            val meta = app.records.list.value.single()
            assertTrue(meta.preview.contains("天气"))
            assertTrue(app.records.audioFile(meta.id).length() > 100000)
            rule.waitUntil(10000) { rule.onAllNodesWithContentDescription("导出").fetchSemanticsNodes().isNotEmpty() }
        }
    }

    private fun find(v: View, pred: (View) -> Boolean): View? {
        if (pred(v)) return v
        if (v is ViewGroup) for (i in 0 until v.childCount) find(v.getChildAt(i), pred)?.let { return it }
        return null
    }

    @Test fun imeDictates() {
        requireEngine()
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        app.micFactory = fakeMic(sample(), 10)
        val svc = Robolectric.buildService(VoiceImeService::class.java).create().get()
        val edit = EditText(app)
        val info = EditorInfo()
        val ic = edit.onCreateInputConnection(info)
        org.robolectric.util.ReflectionHelpers.setField(android.inputmethodservice.InputMethodService::class.java, svc, "mStartedInputConnection", ic)
        org.robolectric.util.ReflectionHelpers.setField(android.inputmethodservice.InputMethodService::class.java, svc, "mInputStarted", true)
        org.robolectric.util.ReflectionHelpers.setField(android.inputmethodservice.InputMethodService::class.java, svc, "mInputEditorInfo", info)
        val view = svc.onCreateInputView()
        svc.onStartInputView(info, false)
        waitFor("ime text") { edit.text.contains("材料") }
        view.measure(View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        view.layout(0, 0, view.measuredWidth, view.measuredHeight)
        shot(view, "ime")
        waitFor("ime auto stop") { find(view) { it is TextView && it.text.contains("继续说话") } != null }
        assertTrue(edit.text.toString(), edit.text.startsWith("今天天气很好"))
        find(view) { it is TextView && it.text == "？" }!!.performClick()
        assertTrue(edit.text.endsWith("？"))
        svc.onFinishInputView(true)
    }

    @Test fun captions() {
        requireEngine()
        ShadowSettings.setCanDrawOverlays(true)
        app.micFactory = fakeMic(sample(), 10)
        val c = Robolectric.buildService(CaptionService::class.java, Intent(app, CaptionService::class.java)).create().startCommand(0, 1)
        assertTrue(app.work.captionActive.value)
        val overlay = org.robolectric.util.ReflectionHelpers.getField<com.shengji.asr.service.CaptionOverlay>(c.get(), "overlay")
        val tv = find(overlay.view) { it is TextView } as TextView
        waitFor("caption") { tv.text.contains("材料") }
        overlay.view.measure(View.MeasureSpec.makeMeasureSpec(752, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        overlay.view.layout(0, 0, 752, overlay.view.measuredHeight)
        shot(overlay.view, "caption")
        find(overlay.view) { it.contentDescription == "关闭字幕" }!!.performClick()
        waitFor("caption saved") { !app.work.captionActive.value }
        assertEquals(Source.CAPTION, app.records.list.value.single().source)
    }
}
