package com.typhon.peseditor

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The status bar rules, checked on the sources that decide them.
 *
 * There is no device in this environment, so the bar itself cannot be watched. What can be
 * checked is that the app never asks for fullscreen or immersive mode, that the window draws the
 * system bar backgrounds, and that the content view is laid out between the system bars.
 */
class StatusBarTest {

    private fun read(vararg candidates: String): String? =
        candidates.map { File(it) }.firstOrNull { it.isFile }?.readText()

    private fun theme(): String =
        read(
            "src/main/res/values/themes.xml",
            "../app/src/main/res/values/themes.xml",
            "../../app/src/main/res/values/themes.xml"
        ) ?: throw AssertionError("themes.xml was not found from the test working directory")

    private fun activity(): String =
        read(
            "src/main/java/com/typhon/peseditor/MainActivity.kt",
            "../app/src/main/java/com/typhon/peseditor/MainActivity.kt",
            "../../app/src/main/java/com/typhon/peseditor/MainActivity.kt"
        ) ?: throw AssertionError("MainActivity.kt was not found from the test working directory")

    @Test
    fun `the theme does not hide the status bar`() {
        val xml = theme()
        assertFalse("windowFullscreen must not be set", xml.contains("windowFullscreen\"") && !xml.contains("<!--"))
        assertFalse(xml.contains("android:windowFullscreen\">true"))
        assertTrue(xml.contains("android:windowDrawsSystemBarBackgrounds\">true"))
        assertTrue(xml.contains("android:statusBarColor"))
        assertTrue(xml.contains("android:windowLightStatusBar\">false"))
    }

    @Test
    fun `the activity keeps the decor between the system bars`() {
        val code = activity()
        assertTrue(
            "the activity must let the decor view inset the content below the status bar",
            code.contains("WindowCompat.setDecorFitsSystemWindows(window, true)")
        )
        assertFalse(code.contains("systemUiVisibility"))
        assertFalse(code.contains("SYSTEM_UI_FLAG_FULLSCREEN"))
        assertFalse(code.contains("SYSTEM_UI_FLAG_IMMERSIVE"))
        assertFalse(code.contains("WindowInsetsControllerCompat"))
        assertFalse(code.contains("hide(WindowInsetsCompat.Type.systemBars())"))
    }

    @Test
    fun `the status bar has a background that matches the app`() {
        val xml = theme()
        val status = Regex("android:statusBarColor.>#([0-9A-Fa-f]{6})").find(xml)?.groupValues?.get(1)
        assertTrue("statusBarColor must be a colour", status != null && status.length == 6)
        assertTrue(xml.contains("#05070C"))
    }
}
