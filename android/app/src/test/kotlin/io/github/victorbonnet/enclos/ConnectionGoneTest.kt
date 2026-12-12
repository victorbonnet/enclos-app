package io.github.victorbonnet.enclos

import android.app.Application
import java.io.File
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What lives on a host's connection is reset in one place, on both paths that lose a connection. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class ConnectionGoneTest {
    private val source = File("src/main/kotlin/io/github/victorbonnet/enclos/AppModel.kt").readText()

    private fun body(signature: String): String {
        val start = source.indexOf(signature)
        assertTrue("AppModel has $signature", start >= 0)
        return source.substring(start, source.indexOf("\n    }\n", start))
    }

    @Test fun every_client_with_an_end_is_reset_in_the_one_list() {
        val gone = body("private fun connectionGone(host: String)")
        // `outgoing` is ended by the callers, each with its own words for the person.
        val elsewhere = setOf("outgoing")
        val clients = AppModel::class.java.declaredFields.filter { field ->
            field.type.declaredMethods.any { it.name == "ended" && it.parameterTypes.firstOrNull() == String::class.java }
        }.map { it.name.substringBefore('$') }.filter { it !in elsewhere }
        assertTrue("found the clients: $clients", clients.size >= 15)
        // `provisioningClient` is reset through the model's own one-line `provisioningEnded`.
        assertTrue("private fun provisioningEnded(host: String) = provisioningClient.ended(host)" in source)
        val missing = clients.filter { "$it.ended(host)" !in gone && !(it == "provisioningClient" && "provisioningEnded(host)" in gone) }
        assertTrue("connectionGone leaves these as they were: $missing", missing.isEmpty())
    }

    @Test fun both_paths_run_the_list_and_keep_none_of_their_own() {
        for (signature in listOf("fun connect(host: Host)", "private fun ended(host: Host, why: String)")) {
            val text = body(signature)
            assertTrue("$signature runs connectionGone", "connectionGone(host.name)" in text)
            val own = Regex("""\b(\w+)\.ended\(host\.name""").findAll(text).map { it.groupValues[1] }.filter { it != "outgoing" }.toList()
            assertTrue("$signature resets these on its own: $own", own.isEmpty())
        }
    }

    @Test fun a_download_under_way_fails_and_can_be_asked_again() {
        val model = fixtureModel()
        try {
            val key = AttachmentKey("fixture-host", "file-1")
            val other = AttachmentKey("other-host", "file-2")
            val fetching = model.field<MutableMap<AttachmentKey, Any>>("fetching")
            val asked = model.field<MutableMap<String, AttachmentKey>>("asked")
            val fetch = Class.forName("io.github.victorbonnet.enclos.AppModel\$Fetch").declaredConstructors.single().apply { isAccessible = true }
            val attachment = Attachment("file-1", "text/plain", "a.txt", 10)
            fetching[key] = fetch.newInstance("fixture-host", attachment, 0L)
            fetching[other] = fetch.newInstance("other-host", attachment, 0L)
            asked["request-1"] = key
            model.files[key] = FileState.Loading(0, 10)
            model.files[other] = FileState.Loading(0, 10)
            AppModel::class.java.getDeclaredMethod("connectionGone", String::class.java).apply { isAccessible = true }.invoke(model, "fixture-host")
            assertEquals(FileState.Failed("the connection ended"), model.files[key])
            assertFalse("it can be asked again", key in fetching)
            assertTrue(asked.isEmpty())
            assertEquals("another host's download goes on", FileState.Loading(0, 10), model.files[other])
            assertTrue(other in fetching)
        } finally {
            model.endFixture()
        }
    }
}
