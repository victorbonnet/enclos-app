package io.github.victorbonnet.enclos

import android.app.Application
import android.webkit.WebSettings
import android.webkit.WebView
import androidx.test.core.app.ApplicationProvider
import io.github.victorbonnet.enclos.ui.restrict
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The settings asked of a page's WebView, turned the other way first. What a real WebView does with them is not shown here. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class ArtefactSettingsTest {
    @Suppress("DEPRECATION")
    @Test fun a_page_is_refused_scripts_storage_windows_files_and_the_network() {
        val settings = WebView(ApplicationProvider.getApplicationContext<Application>()).settings
        settings.javaScriptEnabled = true
        settings.javaScriptCanOpenWindowsAutomatically = true
        settings.setSupportMultipleWindows(true)
        settings.domStorageEnabled = true
        settings.databaseEnabled = true
        settings.allowFileAccess = true
        settings.allowContentAccess = true
        settings.allowFileAccessFromFileURLs = true
        settings.allowUniversalAccessFromFileURLs = true
        settings.mediaPlaybackRequiresUserGesture = false
        settings.blockNetworkLoads = false
        restrict(settings)
        assertFalse(settings.javaScriptEnabled)
        assertFalse(settings.javaScriptCanOpenWindowsAutomatically)
        assertFalse(settings.supportMultipleWindows())
        assertFalse(settings.domStorageEnabled)
        assertFalse(settings.databaseEnabled)
        assertFalse(settings.allowFileAccess)
        assertFalse(settings.allowContentAccess)
        assertFalse(settings.allowFileAccessFromFileURLs)
        assertFalse(settings.allowUniversalAccessFromFileURLs)
        assertTrue(settings.mediaPlaybackRequiresUserGesture)
        assertTrue(settings.blockNetworkLoads)
        assertEquals(WebSettings.MIXED_CONTENT_NEVER_ALLOW, settings.mixedContentMode)
    }
}
