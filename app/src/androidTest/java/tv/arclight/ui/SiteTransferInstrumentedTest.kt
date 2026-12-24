package tv.arclight.ui

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.view.KeyEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import tv.arclight.ArcLightApp
import tv.arclight.MainActivity
import tv.arclight.Page
import tv.arclight.Theater
import tv.arclight.data.*

@RunWith(AndroidJUnit4::class)
class SiteTransferInstrumentedTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as ArcLightApp
    private val resolver = app.contentResolver
    private val sample = Settings(SiteParser.preview("""
        {"sites":[{"type":1,"key":"one","name":"样片甲","api":"https://first.invalid/api?q=a%2Bb","header":{"X-Demo":"one"}},
        {"type":1,"key":"two","name":"样片乙","api":"https://second.invalid/api","enabled":false}]}
    """.trimIndent()).sites, allowHttp = true)

    private fun read(uri: Uri) = SiteParser.preview(checkNotNull(resolver.openInputStream(uri)).use { it.readBounded() })

    @Test fun sharesUseIndependentReadOnlyGrantsAndRoundTripThroughTheFileReader() {
        val send = SiteFile(sample).share(app)
        val first = checkNotNull(send.incomingSiteFile())
        val other = sample.copy(sites = sample.sites.drop(1))
        val second = checkNotNull(SiteFile(other).share(app).incomingSiteFile())
        try {
            assertEquals(Intent.ACTION_SEND, send.action)
            assertEquals(SITE_MIME, send.type)
            assertEquals(first, send.clipData?.getItemAt(0)?.uri)
            assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION, send.flags)
            assertNotEquals(first, second)
            assertEquals(sample.sites, read(first).sites)
            assertEquals(other.sites, read(second).sites)
            assertNull(Intent(Intent.ACTION_VIEW, Uri.parse("file:///tmp/staged.json")).incomingSiteFile())
            assertNull(Intent(Intent.ACTION_VIEW, Uri.parse("https://site.invalid/a.json")).incomingSiteFile())
            if (Build.VERSION.SDK_INT >= 29) {
                val saved = SiteFile(sample).saveInDownloads(resolver)
                try { assertEquals(sample.sites, read(saved).sites) }
                finally { resolver.delete(saved, null, null) }
            }
        } finally {
            resolver.delete(first, null, null)
            resolver.delete(second, null, null)
        }
    }

    private fun await(label: String, condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 8000
        while (!condition()) {
            check(SystemClock.elapsedRealtime() < deadline) { "Missing: $label" }
            SystemClock.sleep(70)
        }
    }

    private fun control(label: String): AccessibilityNodeInfo? {
        fun find(node: AccessibilityNodeInfo, parent: AccessibilityNodeInfo? = null): AccessibilityNodeInfo? {
            val button = if (node.isClickable) node else parent
            if (node.contentDescription?.toString() == label || node.text?.toString() == label) return button ?: node
            for (i in 0 until node.childCount) node.getChild(i)?.let { find(it, button) }?.let { return it }
            return null
        }
        return instrumentation.uiAutomation.activeRoot()?.let { find(it) }
    }
    private fun click(label: String) = await(label) {
        control(label)?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
    }

    @Test fun openingOrReceivingAFileRequiresConfirmationAndClearingCanBeCancelled() = runBlocking<Unit> {
        val store = app.sources
        val initial = store.state.filterNotNull().first()
        assumeTrue(initial.sites.isEmpty() && !initial.canUndo)
        val send = SiteFile(sample).share(app).setPackage(app.packageName)
        val uri = checkNotNull(send.incomingSiteFile())
        val view = Intent(Intent.ACTION_VIEW).setDataAndType(uri, SITE_MIME).setPackage(app.packageName)
        try {
            for (intent in listOf(view, send)) {
                assertNotNull(intent.resolveActivity(app.packageManager))
                ActivityScenario.launch<MainActivity>(intent).use { scenario ->
                    lateinit var vm: Theater
                    scenario.onActivity { vm = ViewModelProvider(it)[Theater::class.java] }
                    await("preview") { vm.preview?.sites == sample.sites && control("确认导入（2）") != null }
                    assertEquals(Page.SITES, vm.page)
                    assertEquals(initial, vm.settings)
                    if (intent === view) {
                        click("取消")
                        await("no changes after cancel") { vm.preview == null }
                        assertEquals(initial, vm.settings)
                        assertNull(control("导出片源"))
                    } else {
                        click("确认导入（2）")
                        await("imported") { vm.settings.sites == sample.sites && control("导出片源") != null }
                        assertFalse(vm.settings.allowHttp)
                        assertNull(control("撤销导入"))
                        click("导出片源")
                        await("share") { control("分享文件") != null }
                        assertEquals(1, vm.siteExport?.disabled)
                        instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
                        await("close export") { vm.siteExport == null }
                        click("清除片源")
                        await("confirm clear") { control("清除片源？") != null }
                        click("取消")
                        await("keep sources") { control("导出片源") != null }
                        assertEquals(sample.sites, vm.settings.sites)
                        if (!initial.allowHttp) {
                            click("清除片源")
                            await("clear confirmation") { control("清除片源？") != null }
                            click("清除片源")
                            await("cleared including backup") { vm.settings == initial && control("导出片源") == null }
                        }
                    }
                }
            }
        } finally {
            resolver.delete(uri, null, null)
            if (store.state.value?.canUndo == true) store.undo()
            withTimeout(5000) { store.state.first { it == initial } }
        }
    }
}
