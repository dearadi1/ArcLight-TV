package tv.arclight.ui

import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import tv.arclight.ArcLightApp
import tv.arclight.MainActivity
import tv.arclight.Theater
import tv.arclight.canAccessLocalNetwork

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 37)
class LocalNetworkInstrumentedTest {
    @Test fun onlyLocalAddressesPromptForAccessDuringImport() {
        val local = listOf("192.168.1.2", "10.0.0.2", "172.16.0.1", "169.254.1.2", "fd00::2", "fe80::2", "nas.local.")
        val other = listOf("127.0.0.1", "::1", "localhost", "example.org", "192.168.1.2.example.org", "2001:db8::1")
        for (host in local) assertTrue(host, isLocalNetworkHost(host))
        for (host in other) assertFalse(host, isLocalNetworkHost(host))
    }

    @Test fun previouslyEnabledRemoteCannotIssueACodeWithoutPermission() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as ArcLightApp
        assumeTrue(app.online && !app.canAccessLocalNetwork())
        ActivityScenario.launch(MainActivity::class.java).use { activity ->
            activity.onActivity {
                val hub = ViewModelProvider(it)[Theater::class.java].remote
                // 模拟旧版已开启的设置，避免修改设备授权或写入用户偏好。
                hub.configure(true)
                hub.open()
                assertTrue(hub.error.contains("局域网访问权限"))
                assertTrue(hub.address.isEmpty() && hub.ticket.isEmpty())
            }
        }
    }
}
