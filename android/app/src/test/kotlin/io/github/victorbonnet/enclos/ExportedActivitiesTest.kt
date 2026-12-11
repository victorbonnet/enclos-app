package io.github.victorbonnet.enclos

import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The build's merged manifest, libraries included: the debug build is the
 * one on phones, so what it lets another app start matters.
 */
@RunWith(RobolectricTestRunner::class)
class ExportedActivitiesTest {
    @Test
    fun another_app_can_start_the_main_activity_only() {
        val context = ApplicationProvider.getApplicationContext<android.app.Application>()
        val info = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_ACTIVITIES)
        val exported = info.activities.orEmpty().filter { it.exported }.map { it.name }.toSet()
        // The app lock and the secure window are MainActivity's: an activity
        // a library exports (Compose tooling's PreviewActivity, the test
        // manifest's ComponentActivity) would open outside both.
        assertEquals(setOf(MainActivity::class.java.name), exported)
    }
}
