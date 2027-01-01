package com.looker.droidify.installer.installers.dhizuku

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.looker.droidify.data.model.PackageName
import com.looker.droidify.installer.model.InstallItem
import com.looker.droidify.installer.model.InstallState
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE)
class DhizukuSupportTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun `dhizuku is reported unavailable when not installed`() {
        assertTrue(isDhizukuSupported())
        assertFalse(isDhizukuInstalled(context))
        assertFalse(isDhizukuAvailable(context))
        assertFalse(isDhizukuGranted())
        assertFalse(isDhizukuReady(context))
    }

    @Test
    fun `install fails cleanly when dhizuku is unavailable`() = runTest {
        val installer = DhizukuInstaller(context)
        val item = InstallItem(
            packageName = PackageName("com.example.app"),
            appName = "Example",
            installFileName = "does-not-exist.apk",
        )
        assertEquals(InstallState.Failed, installer.install(item))
    }
}
