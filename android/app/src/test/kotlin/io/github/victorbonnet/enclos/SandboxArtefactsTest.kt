package io.github.victorbonnet.enclos

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.Base64

class SandboxArtefactsTest {
    @Test fun capabilityAndVisibilityAreBothRequired() {
        assertFalse(offersSandboxArtefacts(emptySet(), true))
        assertFalse(offersSandboxArtefacts(setOf("artefacts"), false))
        assertTrue(offersSandboxArtefacts(setOf("artefacts"), true))
    }

    @Test fun listWaitsForAllFramesAndPreservesHostOrder() {
        val list = ArtefactListing("lab")
        list.append(frame("lab", 2, "Newest.txt", "ABCDEFGHIJKLMNOPQRST_1", 2))
        assertFalse(list.complete)
        list.append(frame("lab", 2, "Older.txt", "ABCDEFGHIJKLMNOPQRST-2", 1))
        assertTrue(list.complete)
        assertEquals(listOf("Newest.txt", "Older.txt"), list.files.map { it.name })
    }

    @Test fun invalidFramesAreRejectedWithoutChangingTheListing() {
        val list = ArtefactListing("lab")
        assertThrows(IllegalArgumentException::class.java) {
            list.append(frame("other", 1, "Other.txt", "ABCDEFGHIJKLMNOPQRST_1", 1))
        }
        assertThrows(IllegalArgumentException::class.java) {
            list.append(frame("lab", 1, "../bad.txt", "ABCDEFGHIJKLMNOPQRST_1", 1))
        }
        assertTrue(list.files.isEmpty())
    }

    @Test fun anOlderFirstReplyCannotBecomeAnActionableListing() {
        val list = ArtefactListing("lab")
        list.append(frame("lab", 2, "Older.txt", "ABCDEFGHIJKLMNOPQRST_1", 1))
        assertThrows(IllegalArgumentException::class.java) {
            list.append(frame("lab", 2, "Newer.txt", "ABCDEFGHIJKLMNOPQRST-2", 2))
        }
        assertFalse(list.complete)
    }

    @Test fun replacementAuthenticationInvalidatesPendingListingsAndOldFetchEntries() {
        runBlocking {
            val key = SandboxArtefactScope("mac", "lab")
            val requests = mutableListOf<JSONObject>()
            val client = SandboxArtefacts(this, { true }, { _, request -> requests.add(request) }, { File("unused") })
            fun authenticate() {
                client.authenticated("mac", "person", setOf("artefacts"))
                assertFalse(client.canAsk(key))
                client.listed("mac", setOf("lab"))
            }
            fun reply(request: JSONObject) = frame("lab", 1, "Report.txt", "ABCDEFGHIJKLMNOPQRST_1", 1)
                .put("type", "artefacts.list").put("of", request.getString("id"))

            authenticate()
            val first = async(start = CoroutineStart.UNDISPATCHED) { client.resolve(key, "Report.txt") }
            assertTrue(client.receive("mac", reply(requests.single())))
            assertNotNull(first.await())
            val pending = async(start = CoroutineStart.UNDISPATCHED) {
                runCatching { client.resolve(key, "Report.txt") }.exceptionOrNull()
            }
            authenticate()
            client.receive("mac", reply(requests.last()))
            assertTrue(pending.await() is ArtefactRefused)
            assertTrue(client.state(key).files.isEmpty())
            assertEquals(listOf("artefacts", "artefacts"), requests.map { it.getString("type") })
        }
    }

    @Test fun transferVerifiesWholeSizeOffsetsAndDigest() {
        val output = ByteArrayOutputStream()
        val transfer = ArtefactTransfer("ABCDEFGHIJKLMNOPQRST_1", 3, output)
        val hash = encoded(MessageDigest.getInstance("SHA-256").digest("abc".toByteArray()))
        transfer.append(part(0, "ab", hash))
        assertEquals(2L, transfer.offset)
        assertFalse(transfer.complete)
        assertThrows(IllegalArgumentException::class.java) { transfer.append(part(0, "c", hash)) }
        transfer.append(part(2, "c", hash))
        assertTrue(transfer.complete)
        assertEquals("abc", output.toString("UTF-8"))
    }

    @Test fun wrongDigestNeverCompletesTransfer() {
        val transfer = ArtefactTransfer("ABCDEFGHIJKLMNOPQRST_1", 3, ByteArrayOutputStream())
        assertThrows(IllegalArgumentException::class.java) { transfer.append(part(0, "abc", encoded(ByteArray(32)))) }
        assertFalse(transfer.complete)
    }

    @Test fun transferRejectsOversizedAndEmptyChunksBeforeWriting() {
        val target = ByteArrayOutputStream()
        val transfer = ArtefactTransfer("ABCDEFGHIJKLMNOPQRST_1", 45_001, target)
        val frame = part(0, "", encoded(ByteArray(32))).put("size", 45_001)
        assertThrows(IllegalArgumentException::class.java) { transfer.append(frame) }
        frame.put("data", encoded(ByteArray(45_001)))
        assertThrows(IllegalArgumentException::class.java) { transfer.append(frame) }
        assertEquals(0, target.size())
        assertThrows(IllegalArgumentException::class.java) {
            ArtefactTransfer("ABCDEFGHIJKLMNOPQRST_1", Attachments.MOST_SIZE + 1, target)
        }
    }

    @Test fun linkIsOnlyAnOpaqueCaseSensitiveName() {
        assertEquals("Report v2.html", artefactLinkName("ENCLOS-ARTEFACT:Report v2.html"))
        assertEquals("%72eport.html", artefactLinkName("enclos-artefact:%72eport.html"))
        listOf("https://host/readme.txt", "enclos-artefact:", "enclos-artefact:../a",
            "enclos-artefact://host/a", "enclos-artefact:a\\b", "enclos-artefact:a>b",
            "enclos-artefact:a?b", "enclos-artefact:a#b", "enclos-artefact:a\u202eb")
            .forEach { assertNull(it, artefactLinkName(it)) }
    }

    private fun part(offset: Int, data: String, digest: String) =
        JSONObject("""{"artefact":"ABCDEFGHIJKLMNOPQRST_1","offset":$offset,"size":3,"sha256":"$digest","data":"${encoded(data.toByteArray())}"}""")

    private fun encoded(bytes: ByteArray) = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

    private fun frame(sandbox: String, count: Int, name: String, id: String, arrived: Long) =
        JSONObject("""{"sandbox":"$sandbox","count":$count,"files":[{"id":"$id","name":"$name","mime":"text/plain","size":3,"arrived":$arrived}]}""")
}
