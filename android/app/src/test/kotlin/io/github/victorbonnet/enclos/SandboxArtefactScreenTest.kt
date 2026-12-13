package io.github.victorbonnet.enclos

import android.os.Looper
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.io.File
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.atomic.AtomicReference
import io.github.victorbonnet.enclos.ui.LocalDownloadsOffered

@RunWith(RobolectricTestRunner::class)
class SandboxArtefactScreenTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val cache = TemporaryFolder()
    private val key = SandboxArtefactScope("mac", "lab")

    @Test fun olderHostShowsNoSectionAndSendsNothing() {
        compose.setContent {
            val scope = rememberCoroutineScope()
            val client = androidx.compose.runtime.remember {
                SandboxArtefacts(scope, { true }, { _, _ -> error("Unexpected request") }, { File(".") }).apply {
                    authenticated("mac", "person", emptySet())
                    listed("mac", setOf("lab"))
                }
            }
            SandboxArtefactSummary(client, key) {}
        }
        compose.onNodeWithText("Artefacts").assertDoesNotExist()
    }

    @Test fun loadingAndOfflineListingSendMetadataOnly() {
        val connected = mutableStateOf(true)
        val requests = mutableListOf<JSONObject>()
        lateinit var client: SandboxArtefacts
        compose.setContent {
            val scope = rememberCoroutineScope()
            client = androidx.compose.runtime.remember {
                SandboxArtefacts(scope, { connected.value }, { _, request -> requests.add(request) }, { File(".") }).apply {
                    authenticated("mac", "person", setOf("artefacts"))
                    listed("mac", setOf("lab"))
                }
            }
            SandboxArtefactScreen(client, key) {}
        }
        compose.onNodeWithText("Asking the host for this sandbox’s artefacts…").assertExists()
        compose.runOnIdle {
            val list = requests.single()
            assertEquals("artefacts", list.getString("type"))
            assertEquals("lab", list.getString("sandbox"))
            val answer = JSONObject("""{"type":"artefacts.list","sandbox":"lab","count":1,"files":[{"id":"ABCDEFGHIJKLMNOPQRST_1","name":"Newest.txt","mime":"text/plain","size":3,"arrived":2}]}""")
                .put("of", list.getString("id"))
            assertFalse(client.receive("other", answer))
            client.receive("mac", answer)
        }
        compose.onNodeWithText("Newest.txt").assertExists()
        compose.runOnIdle {
            connected.value = false
            client.ended("mac")
        }
        compose.onNodeWithText("Not connected to mac.", substring = true).assertExists()
        compose.onNodeWithText("Newest.txt").assertExists()
        compose.onNodeWithText("Refresh").assertIsNotEnabled()
        compose.runOnIdle { assertEquals(1, requests.size) }
    }

    @Test fun explicitFetchSafelyStagesDotLikeNamesWithoutOverwriting() {
        val results = AtomicReference<Result<Pair<File, File>>?>()
        val id = "ABCDEFGHIJKLMNOPQRST_1"
        val types = mutableListOf<String>()
        val stopped = mutableStateOf(false)
        val hash = Base64.getUrlEncoder().withoutPadding().encodeToString(
            MessageDigest.getInstance("SHA-256").digest("abc".toByteArray()),
        )
        compose.setContent {
            val scope = rememberCoroutineScope()
            LaunchedEffect(Unit) {
                lateinit var client: SandboxArtefacts
                client = SandboxArtefacts(scope, { true }, { host, request ->
                    val type = request.getString("type")
                    types += type
                    val response = if (type == "artefacts") {
                        JSONObject("""{"type":"artefacts.list","sandbox":"lab","count":1,"files":[{"id":"$id","name":" ..","mime":"text/plain","size":3,"arrived":2}]}""")
                    } else {
                        assertEquals("lab", request.getString("sandbox"))
                        assertEquals(id, request.getString("artefact"))
                        if (stopped.value) client.ended(host)
                        JSONObject("""{"type":"artefact.data","artefact":"$id","offset":0,"size":3,"sha256":"$hash","data":"YWJj"}""")
                    }
                    client.receive(host, response.put("of", request.getString("id")))
                    true
                }, { cache.root })
                client.authenticated("mac", "person", setOf("artefacts"))
                client.listed("mac", setOf("lab"))
                results.set(runCatching {
                    val entry = checkNotNull(client.resolve(key, " .."))
                    assertEquals(listOf("artefacts"), types)
                    val first = client.fetch(key, entry) {}
                    val second = client.fetch(key, entry) {}
                    stopped.value = true
                    assertTrueTransferStopped { client.fetch(key, entry) {} }
                    first to second
                })
            }
        }
        compose.waitUntil(timeoutMillis = 10_000) {
            shadowOf(Looper.getMainLooper()).idle()
            results.get() != null
        }
        val (first, second) = checkNotNull(results.get()).getOrThrow()
        assertEquals("abc", first.readText())
        assertEquals("abc", second.readText())
        assertNotEquals(first, second)
        assertEquals(setOf(first.parentFile, second.parentFile), artefactCache(cache.root, "mac").listFiles()?.toSet())
    }

    private suspend fun assertTrueTransferStopped(fetch: suspend () -> File) {
        val failure = runCatching { fetch() }.exceptionOrNull()
        check(failure is java.io.IOException) { "Expected a stopped transfer, got $failure" }
    }

    /** A listed sandbox with one published [name], its Download drawn only when [offered]. */
    private fun listedRow(name: String, mime: String, offered: Boolean) {
        val requests = mutableListOf<JSONObject>()
        lateinit var client: SandboxArtefacts
        compose.setContent {
            val scope = rememberCoroutineScope()
            client = androidx.compose.runtime.remember {
                SandboxArtefacts(scope, { true }, { _, request -> requests.add(request) }, { cache.root }).apply {
                    authenticated("mac", "person", setOf("artefacts"))
                    listed("mac", setOf("lab"))
                }
            }
            CompositionLocalProvider(LocalDownloadsOffered provides offered) {
                SandboxArtefactScreen(client, key) {}
            }
        }
        compose.runOnIdle {
            val answer = JSONObject("""{"type":"artefacts.list","sandbox":"lab","count":1,"files":[{"id":"ABCDEFGHIJKLMNOPQRST_1","name":"$name","mime":"$mime","size":3,"arrived":2}]}""")
                .put("of", requests.single().getString("id"))
            client.receive("mac", answer)
        }
        compose.onNodeWithText(name).assertExists()
    }

    @Test fun aRowOffersTheSharedDownloadWhereDownloadIsOffered() {
        listedRow("build.apk", "application/vnd.android.package-archive", offered = true)
        compose.onNodeWithText("Download").assertExists()
        compose.onNodeWithContentDescription("Download build.apk").assertExists()
    }

    // Android 9 (API 28): no Download and no permission to ask; the row still opens the file.
    @Test fun aRowDrawsNoDownloadWhereDownloadIsNotOffered() {
        listedRow("build.apk", "application/vnd.android.package-archive", offered = false)
        compose.onNodeWithText("Download").assertDoesNotExist()
        compose.onNodeWithText("build.apk").assertHasClickAction()
    }

    @Test fun aPageRowAsksBeforeSavingThePageFile() {
        listedRow("report.html", "text/html", offered = true)
        compose.onNodeWithText("Download").performClick()
        compose.onNodeWithText("Save the page's file?").assertExists()
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithText("Save the page's file?").assertDoesNotExist()
    }

    private fun publishedViewer(attachment: Attachment, offered: Boolean) {
        val file = cache.newFile(attachment.name).apply { writeText("abc") }
        compose.setContent {
            CompositionLocalProvider(LocalDownloadsOffered provides offered) {
                PublishedArtefactViewer(attachment, file) {}
            }
        }
        compose.onNodeWithText("Share").assertExists()
    }

    @Test fun aPublishedDocumentHasTheSharedDownload() {
        publishedViewer(Attachment("ABCDEFGHIJKLMNOPQRST_2", "application/octet-stream", "bundle", 3), offered = true)
        compose.onNodeWithText("Download").assertExists()
    }

    @Test fun aPublishedDocumentHasNoDownloadWhereNotOffered() {
        publishedViewer(Attachment("ABCDEFGHIJKLMNOPQRST_2", "application/octet-stream", "bundle", 3), offered = false)
        compose.onNodeWithText("Download").assertDoesNotExist()
    }

    @Test fun aPublishedPageHasTheSharedDownload() {
        publishedViewer(Attachment("ABCDEFGHIJKLMNOPQRST_3", "text/html", "page.html", 3), offered = true)
        compose.onNodeWithText("Download").assertExists()
    }

    @Test fun aPublishedPageHasNoDownloadWhereNotOffered() {
        publishedViewer(Attachment("ABCDEFGHIJKLMNOPQRST_3", "text/html", "page.html", 3), offered = false)
        compose.onNodeWithText("Download").assertDoesNotExist()
    }
}
