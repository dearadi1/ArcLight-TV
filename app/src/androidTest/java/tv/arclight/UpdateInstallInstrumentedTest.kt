package tv.arclight

import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import tv.arclight.data.Release
import tv.arclight.data.UpdateProblem
import tv.arclight.data.installUpdateIntent
import tv.arclight.data.readUpdateArchive
import tv.arclight.data.verifyUpdate
import tv.arclight.data.verifyUpdateSigners
import java.io.File

@RunWith(AndroidJUnit4::class)
class UpdateInstallInstrumentedTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val directory get() = File(context.filesDir, "updates/ready").apply { mkdirs() }

    @Suppress("DEPRECATION")
    @Test fun signaturesAreCheckedOnBothThePartialAndReadyApk() {
        val manager = context.packageManager
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val installed = manager.getPackageInfo(context.packageName, flags)
        val platform = manager.getPackageInfo("android", flags)
        val partial = File.createTempFile("update-signer-", ".part", context.cacheDir)
        val ready = File(partial.path + ".apk")
        try {
            File(context.applicationInfo.sourceDir).copyTo(partial, overwrite = true)
            installed.verifyUpdateSigners(manager.readUpdateArchive(partial))
            assertTrue(partial.renameTo(ready))
            val candidate = manager.readUpdateArchive(ready)
            installed.verifyUpdateSigners(candidate)
            val mismatch = assertThrows(UpdateProblem::class.java) { platform.verifyUpdateSigners(candidate) }
            assertTrue(mismatch.incompatible)
            assertTrue(mismatch.message.orEmpty().contains("不一致"))
            val missing = assertThrows(UpdateProblem::class.java) { installed.verifyUpdateSigners(PackageInfo()) }
            assertTrue(missing.incompatible)
            assertTrue(missing.message.orEmpty().contains("无法读取"))
        } finally {
            partial.delete()
            ready.delete()
        }
    }

    @Test fun installerGetsReadOnlyContentUriForReadyFilesOnly() {
        val sample = File.createTempFile("update-test-", ".apk", directory)
        try {
            sample.writeText("sample")
            val intent = context.installUpdateIntent(sample)
            assertEquals(Intent.ACTION_VIEW, intent.action)
            assertEquals("application/vnd.android.package-archive", intent.type)
            assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION, intent.flags)
            val uri = requireNotNull(intent.data)
            assertEquals("content", uri.scheme)
            assertEquals("${context.packageName}.updates", uri.authority)
            val content = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
            assertEquals("sample", content)
        } finally {
            sample.delete()
        }
        for (path in listOf("updates/pending.part", "updates/v1.0.0.notes", "incoming.json", "updates/ready/../other.apk")) {
            assertThrows(IllegalArgumentException::class.java) {
                context.installUpdateIntent(File(context.filesDir, path))
            }
        }
    }

    @Test fun packageManagerRejectsTheSameBuildOtherApplicationsAndInvalidData() {
        val current = requireNotNull(Release.installed(BuildConfig.VERSION_NAME))
        val other = File(instrumentation.context.applicationInfo.sourceDir)
        val installed = File(context.applicationInfo.sourceDir)
        assertThrows(UpdateProblem::class.java) { context.verifyUpdate(installed, current) }
        assertThrows(UpdateProblem::class.java) { context.verifyUpdate(other, current) }
        val invalid = File.createTempFile("update-invalid-", ".apk", context.cacheDir)
        try {
            invalid.writeText("invalid")
            val unreadable = assertThrows(UpdateProblem::class.java) { context.verifyUpdate(invalid, current) }
            assertTrue(unreadable.incompatible)
        } finally {
            invalid.delete()
        }
    }
}
