package com.archie.unzip

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** 產生畫面預覽圖（app/build/shots），交付前用來檢查對齊。 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w384dp-h800dp-xxhdpi", application = android.app.Application::class)
class ScreenshotTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private fun shot(name: String, content: @Composable () -> Unit) {
        rule.setContent { AppTheme { content() } }
        rule.waitForIdle()
        val root = rule.activity.window.decorView
        val bmp = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bmp))
        val dir = File("build/shots").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private val now = System.currentTimeMillis()
    private val files = listOf(
        ArcFile("/a", "照片備份.zip", "下載", 125_000_000, now),
        ArcFile("/b", "歌曲合輯 2026 年最新.rar", "LINE", 48_000_000, now - 86400_000),
        ArcFile("/c", "文件.7z", "下載", 3_100_000, now - 3 * 86400_000),
        ArcFile("/d", "桂林旅遊行程表與住宿資料（最終版）.zip", "文件", 820_000, now - 9 * 86400_000),
    )
    private val entries = listOf(
        Entry(0, "海邊.jpg", false, 4_200_000, false),
        Entry(1, "全家福.jpg", false, 5_100_000, false),
        Entry(2, "影片/", true, 0, false),
        Entry(3, "影片/漓江遊船.mp4", false, 98_000_000, false),
        Entry(4, "說明.txt", false, 1200, false),
    )
    private val tree = Tree(entries)
    private val open = OpenUi(
        name = "照片備份.zip", phase = Phase.BROWSE, tree = tree, selected = setOf(0, 1),
        dest = "下載/解壓縮/照片備份", isZip = true, charset = "自動：UTF-8",
    )

    @Test fun home() = shot("1_home") { App(UiState(version = "0.1", files = files), Actions()) }
    @Test fun noPermission() = shot("2_permission") { App(UiState(version = "0.1", hasPermission = false), Actions()) }
    @Test fun browse() = shot("3_browse") { App(UiState(open = open), Actions()) }
    @Test fun password() = shot("4_password") { App(UiState(open = open.copy(phase = Phase.PASSWORD, pwError = true)), Actions()) }
    @Test fun working() = shot("5_working") {
        App(UiState(open = open.copy(phase = Phase.WORKING, progName = "漓江遊船.mp4", progDone = 56_000_000, progTotal = 107_300_000)), Actions())
    }
    @Test fun done() = shot("6_done") { App(UiState(open = open.copy(phase = Phase.DONE, doneCount = 4)), Actions()) }
    @Test fun error() = shot("7_error") {
        App(UiState(open = open.copy(phase = Phase.ERROR, error = "這個壓縮檔打不開，\n可能已損壞或沒有下載完整。")), Actions())
    }
}
