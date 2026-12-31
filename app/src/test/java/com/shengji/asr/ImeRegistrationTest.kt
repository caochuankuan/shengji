package com.shengji.asr

import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.view.inputmethod.InputMethodInfo
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The system only lists an IME that it can parse from the manifest. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ImeRegistrationTest {
    @Test fun systemCanLoadTheKeyboard() {
        val app: App = ApplicationProvider.getApplicationContext()
        val si = app.packageManager.getPackageInfo(app.packageName, PackageManager.GET_SERVICES or PackageManager.GET_META_DATA)
            .services!!.single { it.name == "com.shengji.asr.ime.VoiceImeService" }
        assertEquals(android.Manifest.permission.BIND_INPUT_METHOD, si.permission)
        assertTrue(si.exported)
        // InputMethodManagerService queries this exact action. The longer
        // android.view.inputmethod.InputMethod name is a different intent, so the
        // keyboard never appears in 输入法管理.
        val listed = app.packageManager.queryIntentServices(
            android.content.Intent("android.view.InputMethod"),
            PackageManager.GET_META_DATA,
        )
        assertTrue(
            "系统按 android.view.InputMethod 查找输入法，当前结果: ${listed.map { it.serviceInfo.name }}",
            listed.any { it.serviceInfo.name == "com.shengji.asr.ime.VoiceImeService" },
        )
        assertNotNull("缺少 android.view.im", si.metaData?.getInt("android.view.im")?.takeIf { it != 0 })
        val ri = android.content.pm.ResolveInfo().apply { serviceInfo = si }
        val info = InputMethodInfo(app, ri)
        assertEquals("声记语音输入", info.loadLabel(app.packageManager).toString())
        assertTrue(info.subtypeCount > 0)
        assertTrue((0 until info.subtypeCount).any { !info.getSubtypeAt(it).isAuxiliary })
        val modes = (0 until info.subtypeCount).map { info.getSubtypeAt(it).mode }.toSet()
        assertTrue("系统键盘列表需要 keyboard 类型，实际是 $modes", "keyboard" in modes)
        // The service class itself must start.
        Robolectric.buildService(com.shengji.asr.ime.VoiceImeService::class.java).create().get().onCreateInputView()
    }
}
