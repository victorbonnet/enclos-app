package io.github.victorbonnet.enclos

import android.app.Application
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.util.Base64
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class HeldTaskAttachmentCleanupTest {
    private lateinit var model: AppModel
    private lateinit var app: Application

    @Before fun start() {
        app = ApplicationProvider.getApplicationContext()
        File(app.cacheDir, "attachments").deleteRecursively()
        model = fixtureModel()
        model.decodeAttachmentBytes = { Base64.getDecoder().decode(it) }
    }

    @After fun end() {
        model.endFixture()
        File(app.cacheDir, "attachments").deleteRecursively()
    }

    private fun openHost(host: String): FakeBridge {
        model.paired.add(fixtureHost(host))
        lateinit var socket: FakeBridge
        model.connect(fixtureHost(host)) { socket = FakeBridge(it) }
        deliver(socket, "authenticated", "person" to "fixture-person", "capabilities" to JSONArray(listOf(HELD_TASK_ANSWER, HELD_TASK_ATTACHMENTS)))
        return socket
    }

    private fun deliverAttachmentData(bridge: FakeBridge, attachment: Attachment, text: String) {
        val bytes = text.toByteArray()
        deliver(
            bridge,
            "attachment.data",
            "attachment" to attachment.id,
            "offset" to 0L,
            "size" to bytes.size.toLong(),
            "data" to Base64.getEncoder().encodeToString(bytes),
        )
    }

    private fun deliver(bridge: FakeBridge, type: String, vararg fields: Pair<String, Any?>) {
        assertNull(bridge.connection.receivePlain(message(type, *fields).toString()))
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun heldCard(host: String, conversation: String, task: String, attachment: Attachment): HeldTask =
        HeldTask(
            host = host,
            agent = "lab/main",
            conversation = conversation,
            task = task,
            title = "Review report",
            reason = "Waiting for approval",
            since = 1_763_000_000,
            resume = "",
            stateWire = "held",
            revision = 2,
            ask = HeldTaskAsk(
                decision = "Ship the build?",
                blocked = "Needs sign-off.",
                choices = listOf("Ship", "Hold"),
                recommended = 0,
                attachments = listOf(attachment),
            ),
        )

    private fun cacheFolder(host: String, id: String): File =
        File(File(File(app.cacheDir, "attachments"), Attachments.hostFolder(host)), id)

    private fun seedCachedFile(host: String, attachment: Attachment, content: String = "fixture-bytes"): File {
        val folder = cacheFolder(host, attachment.id)
        assertTrue(folder.mkdirs() || folder.isDirectory)
        val file = File(folder, Attachments.fileName(attachment.name))
        file.writeText(content)
        return file
    }

    private fun drain() {
        model.field<ExecutorService>("saving").submit {}.get(5, TimeUnit.SECONDS)
        shadowOf(Looper.getMainLooper()).idle()
        model.field<ExecutorService>("disk").submit {}.get(5, TimeUnit.SECONDS)
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun fetchReady(host: String, attachment: Attachment, expectedFile: File) {
        model.fetch(host, attachment)
        drain()
        assertEquals(FileState.Ready(expectedFile), model.files[AttachmentKey(host, attachment.id)])
    }

    private fun deliverMessageWithAttachment(bridge: FakeBridge, conversation: String, seq: Long, attachment: Attachment) {
        deliver(
            bridge,
            "conversation",
            "conversation" to conversation,
            "agent" to "lab/main",
            "home" to conversation.startsWith("home."),
        )
        deliver(
            bridge,
            "message",
            "seq" to seq,
            "conversation" to conversation,
            "agent" to "lab/main",
            "from" to "agent",
            "kind" to "reply",
            "text" to "Attached file",
            "time" to 1_763_000_100,
            "attachments" to JSONArray().put(
                JSONObject()
                    .put("id", attachment.id)
                    .put("mime", attachment.mime)
                    .put("name", attachment.name)
                    .put("size", attachment.size),
            ),
        )
    }

    @Test fun conversation_deletion_removes_held_card_and_deletes_held_and_message_attachments() {
        val bridge = openHost("mac")
        val targetHeldAtt = Attachment("held-delete-1", "text/plain", "brief.txt", 13)
        val targetMsgAtt = Attachment("msg-delete-1", "text/plain", "notes.txt", 13)
        val otherHeldAtt = Attachment("held-keep-1", "text/plain", "keep.txt", 13)

        val targetCard = heldCard("mac", "home.lab.main", "t_del", targetHeldAtt)
        val otherCard = heldCard("mac", "home.lab.other", "t_keep", otherHeldAtt)

        deliverMessageWithAttachment(bridge, "home.lab.main", 1, targetMsgAtt)
        deliver(bridge, "held_task", "held_task" to targetCard.json())
        deliver(bridge, "conversation", "conversation" to "home.lab.other", "agent" to "lab/other", "home" to true)
        deliver(bridge, "held_task", "held_task" to otherCard.json())
        drain()

        val targetHeldFile = seedCachedFile("mac", targetHeldAtt)
        val targetMsgFile = seedCachedFile("mac", targetMsgAtt)
        val otherHeldFile = seedCachedFile("mac", otherHeldAtt)

        fetchReady("mac", targetHeldAtt, targetHeldFile)
        fetchReady("mac", targetMsgAtt, targetMsgFile)
        fetchReady("mac", otherHeldAtt, otherHeldFile)

        assertEquals(targetCard, model.heldTasks.cards[targetCard.key])
        assertEquals(otherCard, model.heldTasks.cards[otherCard.key])
        assertEquals(listOf(targetMsgAtt), model.lines["home.lab.main"]?.single()?.attachments)

        deliver(bridge, "conversation.deleted", "conversation" to "home.lab.main")
        drain()

        assertNull("deleted conversation's held card is removed", model.heldTasks.cards[targetCard.key])
        assertNull("deleted conversation's messages are removed", model.lines["home.lab.main"])
        assertEquals("other conversation's held card remains", otherCard, model.heldTasks.cards[otherCard.key])

        assertNull("held attachment state is cleared", model.files[AttachmentKey("mac", targetHeldAtt.id)])
        assertNull("message attachment state is cleared", model.files[AttachmentKey("mac", targetMsgAtt.id)])
        assertFalse("held attachment cache dir is deleted", cacheFolder("mac", targetHeldAtt.id).exists())
        assertFalse("message attachment cache dir is deleted", cacheFolder("mac", targetMsgAtt.id).exists())

        assertEquals("other conversation's held attachment stays Ready", FileState.Ready(otherHeldFile), model.files[AttachmentKey("mac", otherHeldAtt.id)])
        assertTrue("other conversation's cache file stays", otherHeldFile.isFile)

        // Retired IDs must not recreate state or cache dirs on a subsequent fetch.
        model.fetch("mac", targetHeldAtt)
        model.fetch("mac", targetMsgAtt)
        drain()
        assertNull(model.files[AttachmentKey("mac", targetHeldAtt.id)])
        assertNull(model.files[AttachmentKey("mac", targetMsgAtt.id)])
        assertFalse(cacheFolder("mac", targetHeldAtt.id).exists())
        assertFalse(cacheFolder("mac", targetMsgAtt.id).exists())
    }

    @Test fun forgetting_host_removes_held_cards_and_deletes_held_and_message_attachments() {
        val mac = openHost("mac")
        val pi = openHost("pi")

        val macHeldAtt = Attachment("held-forget-1", "text/plain", "plan.txt", 13)
        val macMsgAtt = Attachment("msg-forget-1", "text/plain", "log.txt", 13)
        val piHeldAtt = Attachment("held-pi-keep", "text/plain", "pi.txt", 13)

        val macCard = heldCard("mac", "home.lab.main", "t_mac", macHeldAtt)
        val piCard = heldCard("pi", "home.lab.main", "t_pi", piHeldAtt)

        deliverMessageWithAttachment(mac, "home.lab.main", 1, macMsgAtt)
        deliver(mac, "held_task", "held_task" to macCard.json())
        deliver(pi, "conversation", "conversation" to "home.lab.main", "agent" to "lab/main", "home" to true)
        deliver(pi, "held_task", "held_task" to piCard.json())
        drain()

        val macHeldFile = seedCachedFile("mac", macHeldAtt)
        val macMsgFile = seedCachedFile("mac", macMsgAtt)
        val piHeldFile = seedCachedFile("pi", piHeldAtt)

        fetchReady("mac", macHeldAtt, macHeldFile)
        fetchReady("mac", macMsgAtt, macMsgFile)
        fetchReady("pi", piHeldAtt, piHeldFile)

        assertTrue(model.forgetHost("mac"))
        drain()

        assertNull("forgotten host's held card is removed", model.heldTasks.cards[macCard.key])
        assertEquals("other host's held card remains", piCard, model.heldTasks.cards[piCard.key])

        assertNull("forgotten host's held attachment state is cleared", model.files[AttachmentKey("mac", macHeldAtt.id)])
        assertNull("forgotten host's message attachment state is cleared", model.files[AttachmentKey("mac", macMsgAtt.id)])
        assertFalse("forgotten host's held attachment cache dir is deleted", cacheFolder("mac", macHeldAtt.id).exists())
        assertFalse("forgotten host's message attachment cache dir is deleted", cacheFolder("mac", macMsgAtt.id).exists())

        assertEquals("other host's held attachment stays Ready", FileState.Ready(piHeldFile), model.files[AttachmentKey("pi", piHeldAtt.id)])
        assertTrue("other host's cache file stays", piHeldFile.isFile)

        // Retired IDs must not recreate state or cache dirs on a subsequent fetch.
        model.fetch("mac", macHeldAtt)
        model.fetch("mac", macMsgAtt)
        drain()
        assertNull(model.files[AttachmentKey("mac", macHeldAtt.id)])
        assertNull(model.files[AttachmentKey("mac", macMsgAtt.id)])
        assertFalse(cacheFolder("mac", macHeldAtt.id).exists())
        assertFalse(cacheFolder("mac", macMsgAtt.id).exists())
    }

    @Test fun queued_fetch_does_not_recreate_held_attachment_after_host_forgotten() {
        val mac = openHost("mac")
        val heldAtt = Attachment("held-race-1", "text/plain", "race.txt", 13)
        val card = heldCard("mac", "home.lab.main", "t_race", heldAtt)

        deliver(mac, "conversation", "conversation" to "home.lab.main", "agent" to "lab/main", "home" to true)
        deliver(mac, "held_task", "held_task" to card.json())
        drain()

        val disk = model.field<ExecutorService>("disk")
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val gate = disk.submit {
            entered.countDown()
            check(release.await(15, TimeUnit.SECONDS)) { "disk gate was not released" }
        }
        try {
            assertTrue("disk executor reached the gate", entered.await(5, TimeUnit.SECONDS))
            // Queue a fetch that will call mkdirs() on disk once released.
            model.fetch("mac", heldAtt)
            // Forget the host before the fetch's disk task finishes.
            assertTrue(model.forgetHost("mac"))
            model.field<ExecutorService>("saving").submit {}.get(5, TimeUnit.SECONDS)
            shadowOf(Looper.getMainLooper()).idle()
        } finally {
            release.countDown()
        }
        gate.get(5, TimeUnit.SECONDS)
        drain()

        assertNull("in-flight fetch must not repopulate files after retire", model.files[AttachmentKey("mac", heldAtt.id)])
        assertFalse("serialized disk deletion removes folder created by queued fetch", cacheFolder("mac", heldAtt.id).exists())
    }

    @Test fun queued_fetch_does_not_recreate_held_attachment_after_conversation_deleted() {
        val mac = openHost("mac")
        val heldAtt = Attachment("held-race-del-1", "text/plain", "race-del.txt", 13)
        val card = heldCard("mac", "home.lab.main", "t_race_del", heldAtt)

        deliver(mac, "conversation", "conversation" to "home.lab.main", "agent" to "lab/main", "home" to true)
        deliver(mac, "held_task", "held_task" to card.json())
        drain()

        val disk = model.field<ExecutorService>("disk")
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val gate = disk.submit {
            entered.countDown()
            check(release.await(15, TimeUnit.SECONDS)) { "disk gate was not released" }
        }
        try {
            assertTrue("disk executor reached the gate", entered.await(5, TimeUnit.SECONDS))
            model.fetch("mac", heldAtt)
            deliver(mac, "conversation.deleted", "conversation" to "home.lab.main")
            model.field<ExecutorService>("saving").submit {}.get(5, TimeUnit.SECONDS)
            shadowOf(Looper.getMainLooper()).idle()
        } finally {
            release.countDown()
        }
        gate.get(5, TimeUnit.SECONDS)
        drain()

        assertNull("deleted conversation's held card is removed", model.heldTasks.cards[card.key])
        assertNull("in-flight fetch must not repopulate files after retire", model.files[AttachmentKey("mac", heldAtt.id)])
        assertFalse("serialized disk deletion removes folder created by queued fetch", cacheFolder("mac", heldAtt.id).exists())
    }

    @Test fun store_attachment_ids_returns_both_message_and_held_task_ids_with_or_without_conversation() {
        val mac = openHost("mac")
        val heldAtt = Attachment("held-store-1", "text/plain", "store-held.txt", 13)
        val msgAtt = Attachment("msg-store-1", "text/plain", "store-msg.txt", 13)
        val card = heldCard("mac", "home.lab.main", "t_store", heldAtt)

        deliverMessageWithAttachment(mac, "home.lab.main", 1, msgAtt)
        deliver(mac, "held_task", "held_task" to card.json())
        drain()

        val store = model.field<Store>("store")
        assertEquals(setOf(msgAtt.id, heldAtt.id), store.attachmentIds("mac", "home.lab.main").toSet())
        assertEquals(setOf(msgAtt.id, heldAtt.id), store.attachmentIds("mac").toSet())
        assertTrue(store.attachmentIds("mac", "home.lab.other").isEmpty())
    }

    private fun addSyntheticFolderPeer() {
        // The pinned PairLink parser accepts 1–63 ASCII letters, digits, '-' or '_'.
        // "lab_mac" is valid, but "lab:mac" is invalid. Insert the latter directly
        // to exercise a shared cache folder that these names cannot reach by pairing.
        val peer = "lab:mac"
        assertEquals(Attachments.hostFolder("lab_mac"), Attachments.hostFolder(peer))
        model.paired.add(fixtureHost(peer))
    }

    @Test fun pairing_again_clears_the_previous_pairings_attachment_folder() {
        assertPairingAgainClearsOldAttachments()
    }

    @Test fun pairing_again_clears_only_its_attachment_ids_in_a_synthetic_shared_folder() {
        addSyntheticFolderPeer()
        val peerAttachment = Attachment("peer-cache", "text/plain", "peer.txt", 10)
        val peerFile = seedCachedFile("lab:mac", peerAttachment, "peer-bytes")

        assertPairingAgainClearsOldAttachments()

        assertEquals("peer-bytes", peerFile.readText())
    }

    private fun assertPairingAgainClearsOldAttachments() {
        val host = "lab_mac"
        val bridge = openHost(host)
        val held = Attachment("held-old-pairing", "text/plain", "plan.txt", 13)
        val persisted = Attachment("stored-old-pairing", "text/plain", "report.txt", 13)
        val card = heldCard(host, "home.lab.main", "t_pair_again", held)
        deliverMessageWithAttachment(bridge, card.conversation, 1, persisted)
        deliver(bridge, "held_task", "held_task" to card.json())
        drain()

        val store = model.field<Store>("store")
        assertEquals(setOf(held.id, persisted.id), store.attachmentIds(host).toSet())
        model.lines.remove(card.conversation)
        val heldFile = seedCachedFile(host, held)
        seedCachedFile(host, persisted)
        fetchReady(host, held, heldFile)

        val old = model.paired.single { it.name == host }
        val replacement = old.copy(deviceId = "new-device")
        model.pairedWith(replacement, old) { FakeBridge(it) }
        drain()

        assertEquals("new-device", model.paired.single { it.name == host }.deviceId)
        assertNull(model.heldTasks.cards[card.key])
        assertNull(model.files[AttachmentKey(host, held.id)])
        assertFalse(cacheFolder(host, held.id).exists())
        assertFalse(cacheFolder(host, persisted.id).exists())
        assertTrue(store.attachmentIds(host).isEmpty())
    }

    @Test fun forgetting_and_repairing_same_host_allows_fetching_previously_known_attachment_id() {
        val firstBridge = openHost("mac")
        val heldAtt = Attachment("held-repair-1", "text/plain", "plan.txt", 13)
        val msgAtt = Attachment("msg-repair-1", "text/plain", "log.txt", 13)
        val card = heldCard("mac", "home.lab.main", "t_repair", heldAtt)

        deliverMessageWithAttachment(firstBridge, "home.lab.main", 1, msgAtt)
        deliver(firstBridge, "held_task", "held_task" to card.json())
        drain()

        val oldHeldFile = seedCachedFile("mac", heldAtt, "old-held-data")
        val oldMsgFile = seedCachedFile("mac", msgAtt, "old-msg-bytes")
        fetchReady("mac", heldAtt, oldHeldFile)
        fetchReady("mac", msgAtt, oldMsgFile)

        assertTrue(model.forgetHost("mac"))
        drain()
        assertNull(model.files[AttachmentKey("mac", heldAtt.id)])
        assertNull(model.files[AttachmentKey("mac", msgAtt.id)])
        assertFalse(cacheFolder("mac", heldAtt.id).exists())
        assertFalse(cacheFolder("mac", msgAtt.id).exists())

        // Re-pair/reconnect the same host name in the same AppModel process.
        val repairedBridge = openHost("mac")
        deliverMessageWithAttachment(repairedBridge, "home.lab.main", 1, msgAtt)
        deliver(repairedBridge, "held_task", "held_task" to card.json())
        drain()

        model.fetchHeldAttachment(card, heldAtt, replaceCached = false)
        model.fetch("mac", msgAtt)
        drain()

        val askedIds = repairedBridge.ofType("attachment.get").map { it.getString("attachment") }.toSet()
        assertEquals("re-paired host requests previously known attachment IDs", setOf(heldAtt.id, msgAtt.id), askedIds)

        deliverAttachmentData(repairedBridge, heldAtt, "new-held-data")
        deliverAttachmentData(repairedBridge, msgAtt, "new-msg-bytes")
        drain()

        val expectedHeld = File(cacheFolder("mac", heldAtt.id), Attachments.fileName(heldAtt.name))
        val expectedMsg = File(cacheFolder("mac", msgAtt.id), Attachments.fileName(msgAtt.name))
        assertEquals(FileState.Ready(expectedHeld), model.files[AttachmentKey("mac", heldAtt.id)])
        assertEquals(FileState.Ready(expectedMsg), model.files[AttachmentKey("mac", msgAtt.id)])
        assertEquals("new-held-data", expectedHeld.readText())
        assertEquals("new-msg-bytes", expectedMsg.readText())
    }

    @Test fun stale_old_pairing_queued_write_does_not_overwrite_repaired_host_fetch() {
        val oldBridge = openHost("mac")
        val heldAtt = Attachment("held-stale-write-1", "text/plain", "brief.txt", 13)
        val card = heldCard("mac", "home.lab.main", "t_stale_write", heldAtt)

        deliver(oldBridge, "conversation", "conversation" to "home.lab.main", "agent" to "lab/main", "home" to true)
        deliver(oldBridge, "held_task", "held_task" to card.json())
        drain()

        model.fetch("mac", heldAtt)
        drain()
        assertTrue("old pairing requested attachment", oldBridge.ofType("attachment.get").any { it.getString("attachment") == heldAtt.id })

        val disk = model.field<ExecutorService>("disk")
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val gate = disk.submit {
            entered.countDown()
            check(release.await(15, TimeUnit.SECONDS)) { "disk gate was not released" }
        }
        val repairedBridge: FakeBridge
        try {
            assertTrue("disk executor reached the gate", entered.await(5, TimeUnit.SECONDS))
            // Queue a disk write from the old pairing while disk is blocked.
            deliverAttachmentData(oldBridge, heldAtt, "old-secret-00")

            // Forget and re-pair the same host before the old pairing's disk write runs.
            assertTrue(model.forgetHost("mac"))
            repairedBridge = openHost("mac")
            deliver(repairedBridge, "conversation", "conversation" to "home.lab.main", "agent" to "lab/main", "home" to true)
            deliver(repairedBridge, "held_task", "held_task" to card.json())
            model.flushSaving()
            model.fetchHeldAttachment(card, heldAtt, replaceCached = false)
        } finally {
            release.countDown()
        }
        gate.get(5, TimeUnit.SECONDS)
        drain()

        assertTrue(
            "re-paired host requested attachment instead of adopting old pairing's queued write",
            repairedBridge.ofType("attachment.get").any { it.getString("attachment") == heldAtt.id },
        )
        assertTrue(
            "stale old write must not mark new pairing Ready",
            model.files[AttachmentKey("mac", heldAtt.id)] is FileState.Loading,
        )

        deliverAttachmentData(repairedBridge, heldAtt, "new-paired-ok")
        drain()

        val expectedFile = File(cacheFolder("mac", heldAtt.id), Attachments.fileName(heldAtt.name))
        assertEquals(FileState.Ready(expectedFile), model.files[AttachmentKey("mac", heldAtt.id)])
        assertEquals("new-paired-ok", expectedFile.readText())
    }

    @Test fun stale_old_pairing_ui_callback_does_not_repopulate_files_after_repair() {
        val oldBridge = openHost("mac")
        val heldAtt = Attachment("held-stale-ui-1", "text/plain", "ui.txt", 13)
        val card = heldCard("mac", "home.lab.main", "t_stale_ui", heldAtt)

        deliver(oldBridge, "conversation", "conversation" to "home.lab.main", "agent" to "lab/main", "home" to true)
        deliver(oldBridge, "held_task", "held_task" to card.json())
        drain()

        model.fetch("mac", heldAtt)
        drain()
        assertTrue(oldBridge.ofType("attachment.get").any { it.getString("attachment") == heldAtt.id })

        // Deliver old pairing's data and let disk finish and post its ui{} callback, without idling main Looper yet.
        deliverAttachmentData(oldBridge, heldAtt, "old-secret-00")
        model.field<ExecutorService>("disk").submit {}.get(5, TimeUnit.SECONDS)

        // Forget and immediately re-pair; openHost idles main Looper so the stale ui{} callback executes.
        assertTrue(model.forgetHost("mac"))
        openHost("mac")
        drain()

        assertNull("stale ui callback from old pairing must not repopulate files after re-pair", model.files[AttachmentKey("mac", heldAtt.id)])
        assertFalse("forgotten host's old cache dir is removed", cacheFolder("mac", heldAtt.id).exists())
    }

    @Test fun unshared_forget_deletes_on_disk_before_reconnect_fetch_while_saving_is_blocked() {
        assertFetchedFileSurvivesDelayedForget("mac", sharedFolder = false)
    }

    @Test fun shared_folder_persisted_id_cleanup_skips_a_newer_host_generation() {
        addSyntheticFolderPeer()
        assertFetchedFileSurvivesDelayedForget("lab_mac", sharedFolder = true)
    }

    private fun assertFetchedFileSurvivesDelayedForget(host: String, sharedFolder: Boolean) {
        val oldBridge = openHost(host)
        val msgAtt = Attachment("msg-late-saving-1", "text/plain", "report.txt", 13)
        deliverMessageWithAttachment(oldBridge, "home.lab.main", 1, msgAtt)
        drain()

        // In the shared-folder case this ID can only be found by the delayed SQLite query.
        assertEquals(listOf(msgAtt.id), model.field<Store>("store").attachmentIds(host))
        model.lines.remove("home.lab.main")

        val expectedFile = if (sharedFolder) {
            File(cacheFolder(host, msgAtt.id), Attachments.fileName(msgAtt.name))
        } else {
            seedCachedFile(host, msgAtt, "old-msg-bytes")
        }

        val saving = model.field<ExecutorService>("saving")
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val gate = saving.submit {
            entered.countDown()
            check(release.await(15, TimeUnit.SECONDS)) { "saving gate was not released" }
        }
        try {
            assertTrue("saving executor reached the gate", entered.await(5, TimeUnit.SECONDS))
            assertTrue(model.forgetHost(host))

            // The unshared folder is deleted on disk even while saving is blocked.
            if (!sharedFolder) {
                // Drain the already queued deletion before reconnecting.
                model.field<ExecutorService>("disk").submit {}.get(5, TimeUnit.SECONDS)
                assertFalse(expectedFile.exists())
            }

            // Reconnect as a new pairing and write bytes before saving can look up the old ID.
            val repairedBridge = openHost(host)
            deliverMessageWithAttachment(repairedBridge, "home.lab.main", 1, msgAtt)
            model.fetch(host, msgAtt)
            model.field<ExecutorService>("disk").submit {}.get(5, TimeUnit.SECONDS)
            shadowOf(Looper.getMainLooper()).idle()

            deliverAttachmentData(repairedBridge, msgAtt, "new-paired-ok")
            model.field<ExecutorService>("disk").submit {}.get(5, TimeUnit.SECONDS)
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(FileState.Ready(expectedFile), model.files[AttachmentKey(host, msgAtt.id)])
            assertEquals("new-paired-ok", expectedFile.readText())
        } finally {
            release.countDown()
        }
        gate.get(5, TimeUnit.SECONDS)
        drain()

        assertEquals("re-paired host's file state must survive old forgetHost saving cleanup", FileState.Ready(expectedFile), model.files[AttachmentKey(host, msgAtt.id)])
        assertTrue("re-paired host's cached file must not be deleted by old forgetHost cleanup", expectedFile.isFile)
        assertEquals("new-paired-ok", expectedFile.readText())
    }

    @Test fun repair_fetches_new_bytes_when_persisted_only_old_cache_cleanup_is_delayed_by_saving() {
        val oldBridge = openHost("mac")
        val msgAtt = Attachment("msg-persisted-cache-1", "text/plain", "report.txt", 13)
        val heldAtt = Attachment("held-persisted-cache-1", "text/plain", "plan.txt", 13)
        val card = heldCard("mac", "home.lab.main", "t_persisted_cache", heldAtt)

        deliverMessageWithAttachment(oldBridge, "home.lab.main", 1, msgAtt)
        deliver(oldBridge, "held_task", "held_task" to card.json())
        drain()

        // Seed old pairing's cached files on disk and evict in-memory message/card state so
        // forgetHost cannot find them in memory and relies on persisted/disk cleanup.
        seedCachedFile("mac", msgAtt, "old-msg-bytes")
        seedCachedFile("mac", heldAtt, "old-held-data")
        model.lines.remove("home.lab.main")
        model.heldTasks.cards.remove(card.key)

        val saving = model.field<ExecutorService>("saving")
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val gate = saving.submit {
            entered.countDown()
            check(release.await(15, TimeUnit.SECONDS)) { "saving gate was not released" }
        }
        val expectedMsg = File(cacheFolder("mac", msgAtt.id), Attachments.fileName(msgAtt.name))
        val expectedHeld = File(cacheFolder("mac", heldAtt.id), Attachments.fileName(heldAtt.name))
        lateinit var repairedBridge: FakeBridge
        try {
            assertTrue("saving executor reached the gate", entered.await(5, TimeUnit.SECONDS))
            assertTrue(model.forgetHost("mac"))

            // Re-pair and request the same IDs/names before saving's delayed cleanup runs.
            repairedBridge = openHost("mac")
            deliverMessageWithAttachment(repairedBridge, "home.lab.main", 1, msgAtt)
            deliver(repairedBridge, "held_task", "held_task" to card.json())
            model.fetch("mac", msgAtt)
            model.fetchHeldAttachment(card, heldAtt, replaceCached = false)
            model.field<ExecutorService>("disk").submit {}.get(5, TimeUnit.SECONDS)
            shadowOf(Looper.getMainLooper()).idle()

            assertEquals(
                "re-paired host must send attachment.get for message while held card waits on saving",
                setOf(msgAtt.id),
                repairedBridge.ofType("attachment.get").map { it.getString("attachment") }.toSet(),
            )
            assertTrue("message attachment must be Loading, not old cache Ready", model.files[AttachmentKey("mac", msgAtt.id)] is FileState.Loading)

            deliverAttachmentData(repairedBridge, msgAtt, "new-msg-bytes")
            model.field<ExecutorService>("disk").submit {}.get(5, TimeUnit.SECONDS)
            shadowOf(Looper.getMainLooper()).idle()

            assertEquals(FileState.Ready(expectedMsg), model.files[AttachmentKey("mac", msgAtt.id)])
            assertEquals("new-msg-bytes", expectedMsg.readText())
        } finally {
            release.countDown()
        }
        gate.get(5, TimeUnit.SECONDS)
        drain()

        // Once saving's cleanup and the repaired card's durable fence commit, the held attachment fetches fresh bytes.
        assertEquals(card, model.heldTasks.cards[card.key])
        model.fetchHeldAttachment(card, heldAtt, replaceCached = false)
        drain()

        assertTrue(
            "re-paired host must send attachment.get for held attachment instead of reusing old cached file",
            repairedBridge.ofType("attachment.get").any { it.getString("attachment") == heldAtt.id },
        )
        assertTrue("held attachment must be Loading, not old cache Ready", model.files[AttachmentKey("mac", heldAtt.id)] is FileState.Loading)

        deliverAttachmentData(repairedBridge, heldAtt, "new-held-data")
        drain()

        assertEquals(FileState.Ready(expectedHeld), model.files[AttachmentKey("mac", heldAtt.id)])
        assertEquals("new-held-data", expectedHeld.readText())

        assertEquals("re-paired message file state survives delayed saving cleanup", FileState.Ready(expectedMsg), model.files[AttachmentKey("mac", msgAtt.id)])
        assertEquals("re-paired held file state survives delayed saving cleanup", FileState.Ready(expectedHeld), model.files[AttachmentKey("mac", heldAtt.id)])
        assertTrue("re-paired message cached file must not be deleted", expectedMsg.isFile)
        assertTrue("re-paired held cached file must not be deleted", expectedHeld.isFile)
        assertEquals("new-msg-bytes", expectedMsg.readText())
        assertEquals("new-held-data", expectedHeld.readText())
    }

    @Test fun conversation_deletion_retirement_survives_normal_reconnect() {
        val bridge = openHost("mac")
        val heldAtt = Attachment("held-del-reconn-1", "text/plain", "gone.txt", 13)
        val card = heldCard("mac", "home.lab.main", "t_del_reconn", heldAtt)

        deliver(bridge, "conversation", "conversation" to "home.lab.main", "agent" to "lab/main", "home" to true)
        deliver(bridge, "held_task", "held_task" to card.json())
        drain()

        val cached = seedCachedFile("mac", heldAtt)
        fetchReady("mac", heldAtt, cached)

        deliver(bridge, "conversation.deleted", "conversation" to "home.lab.main")
        drain()

        // Normal reconnect (same pairing, not forgotten).
        lateinit var reconnected: FakeBridge
        model.connect(fixtureHost("mac")) { reconnected = FakeBridge(it) }
        deliver(reconnected, "authenticated", "person" to "fixture-person", "capabilities" to JSONArray(listOf(HELD_TASK_ANSWER, HELD_TASK_ATTACHMENTS)))

        model.fetch("mac", heldAtt)
        drain()
        assertNull("conversation deletion retirement stays effective after normal reconnect", model.files[AttachmentKey("mac", heldAtt.id)])
        assertFalse(cacheFolder("mac", heldAtt.id).exists())
        assertTrue(reconnected.ofType("attachment.get").isEmpty())
    }
}
