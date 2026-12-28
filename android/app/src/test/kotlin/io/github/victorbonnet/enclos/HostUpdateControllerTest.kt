package io.github.victorbonnet.enclos

import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HostUpdateControllerTest {
    private val identity = HostUpdateIdentity("host", "device", "person")
    private val others = listOf(
        identity.copy(host = "other"), identity.copy(device = "other"), identity.copy(person = "other"),
    )
    private val receipt = HostUpdateReceipt(identity, "op-17")
    private var now = 100L
    private val preview = HostUpdatePreview(
        identity, "token", 200,
        InstalledBuild(UpdateTrack.Release, "1.4.2", 142),
        InstalledBuild(UpdateTrack.Release, "1.4.3", 143),
        generation = 4, hostName = "laptop", hostLine = "laptop · personal host",
        notes = "Maintenance", workflow = "Enclos Release workflow", commit = "7ac41d2",
        verified = true, affected = "Bridge will restart.", affectedNow = "Bridge restarts.", complete = true,
    )
    private val client = FakeHostUpdateClient(preview) { now }
    private val store = MemoryUpdateReceipts()
    private fun controller() = HostUpdateController(client, store, { now }, UpdateTrack.Release)
    private val subject = controller()

    private fun review() {
        subject.authenticated(identity, supported = true)
        subject.requestPreview()
        subject.review()
    }

    private fun assertNoSend() {
        assertNull(store.receipt)
        assertEquals(0, client.admissions)
        assertEquals(emptyList<String>(), client.calls.filterNot { it == "preview" })
    }

    @Test fun selectionAndDismissalOnlyDiscardLocalState() {
        review()
        subject.select(UpdateTrack.Dev)
        assertEquals(UpdateTrack.Dev, subject.selection)
        assertNull(subject.presentation)
        subject.select(UpdateTrack.Release)
        assertNull(subject.dialog)
        subject.install("op-17")
        subject.requestPreview()
        subject.review()
        subject.cancel()
        subject.install("op-17")
        assertNull(subject.presentation)
        assertEquals(listOf("preview", "preview"), client.calls)
        assertNoSend()
    }

    @Test fun canceledSupersededAndPreviousConnectionRepliesAreIgnored() {
        client.defer = true
        review()
        subject.cancel()
        client.replies[0]()
        assertNull(subject.presentation)
        subject.requestPreview()
        subject.requestPreview()
        client.replies[1]()
        assertNull(subject.presentation)
        subject.authenticated(identity, true)
        client.replies[2]()
        assertNull(subject.presentation)
        assertNoSend()
    }

    @Test fun unavailableOrMalformedOffersNeverEnableInstall() {
        subject.requestPreview()
        subject.authenticated(identity, false)
        subject.requestPreview()
        assertEquals(emptyList<String>(), client.calls)
        for (invalid in listOf(
            null, preview.copy(token = ""), preview.copy(token = "é".repeat(129)),
            preview.copy(verified = false), preview.copy(complete = false),
            preview.copy(target = preview.target.copy(track = UpdateTrack.Dev)),
            preview.copy(identity = others.first()), preview.copy(expiresAtElapsedMs = now),
        )) {
            client.response = invalid
            review()
            assertNull(subject.presentation)
            subject.install("op-17")
        }
        assertNoSend()
    }

    @Test fun reviewShowsExactOfferAndOnlyInstallSendsOnceJustBeforeExpiry() {
        subject.authenticated(identity, true)
        subject.requestPreview()
        val expected = HostUpdatePresentation(
            "laptop · personal host", "laptop", UpdateTrack.Release,
            "Release 1.4.2 · build 142", "Release 1.4.3 · build 143", "1.4.3",
            "Maintenance", "Enclos Release workflow", "7ac41d2", "SHA-256 verified",
            "Bridge will restart.", "Bridge restarts.",
        )
        assertEquals(expected, subject.presentation)
        assertNull(subject.dialog)
        subject.install("op-17")
        subject.review()
        assertEquals(expected, subject.dialog)
        assertNoSend()
        now = 199
        subject.install("op-17")
        subject.install("op-17")
        assertEquals(receipt, store.receipt)
        assertEquals(HostUpdateOutcome.Accepted, subject.outcome)
        assertEquals(listOf("preview", "confirm op-17"), client.calls)
        assertEquals(1, client.admissions)
    }

    @Test fun deadlineIsExclusiveEvenWithDialogOpen() {
        review()
        now = 200
        assertNull(subject.dialog)
        subject.install("op-17")
        assertNoSend()
    }

    @Test fun changedPairingOrPersonInvalidatesReview() {
        for (other in others) {
            review()
            subject.authenticated(other, true)
            subject.install("op-17")
            assertNull(subject.dialog)
        }
        assertNoSend()
    }

    @Test fun missingIdOrPersistenceFailurePreventsSend() {
        review()
        subject.install(" ")
        review()
        store.fail = true
        subject.install("op-17")
        assertNoSend()
    }

    @Test fun changedOfferOrExplicitRefusalNeverAdmits() {
        for (changed in listOf(
            preview.copy(target = preview.target.copy(build = 144)),
            preview.copy(generation = 5), preview.copy(affected = "Other impact"), preview,
        )) {
            val fake = FakeHostUpdateClient(preview) { now }
            val receipts = MemoryUpdateReceipts()
            val controller = HostUpdateController(fake, receipts, { now }, UpdateTrack.Release)
            controller.authenticated(identity, true)
            controller.requestPreview()
            controller.review()
            fake.current = changed
            fake.refuse = changed == preview
            controller.install("op-17")
            assertEquals(HostUpdateOutcome.NotStarted, controller.outcome)
            assertEquals(receipt, receipts.receipt)
            assertEquals(listOf("preview", "confirm op-17"), fake.calls)
            assertEquals(0, fake.admissions)
        }
    }

    @Test fun earlierHostDeadlineRefusesWhileLocalPreviewIsLive() {
        val fake = FakeHostUpdateClient(preview) { preview.expiresAtElapsedMs }
        val controller = HostUpdateController(fake, store, { now }, UpdateTrack.Release)
        controller.authenticated(identity, true)
        controller.requestPreview()
        controller.review()
        controller.install("op-17")
        assertEquals(HostUpdateOutcome.NotStarted, controller.outcome)
        assertEquals(listOf("preview", "confirm op-17"), fake.calls)
        assertEquals(receipt, store.receipt)
        assertEquals(0, fake.admissions)
    }

    @Test fun concurrentControllersShareOneReservation() {
        review()
        val second = controller()
        second.authenticated(identity, true)
        second.requestPreview()
        second.review()
        val start = CountDownLatch(1)
        val installs = listOf(subject, second).map { controller ->
            FutureTask {
                start.await()
                controller.install("op-17")
            }.also { Thread(it).start() }
        }
        start.countDown()
        installs.forEach { it.get() }
        assertEquals(listOf("preview", "preview", "confirm op-17"), client.calls)
        assertEquals(receipt, store.receipt)
        assertEquals(1, client.admissions)
    }

    @Test fun duplicateDeliveryReturnsEvidenceAndConflictsCannotAdmit() {
        review()
        subject.install("op-17")
        assertEquals(HostUpdateOutcome.Accepted, client.confirm(receipt, preview.token))
        assertEquals(HostUpdateOutcome.NotStarted, client.confirm(receipt, "different"))
        assertEquals(HostUpdateOutcome.NotStarted, client.confirm(receipt.copy(operationId = "new"), preview.token))
        for (other in others) {
            assertEquals(HostUpdateOutcome.NotStarted, client.confirm(receipt.copy(identity = other), preview.token))
        }
        assertEquals(1, client.admissions)
    }

    @Test fun lostReplySurvivesRestartAndOnlyMatchingAuthenticationQueriesStatus() {
        client.dropReply = true
        review()
        subject.install("op-17")
        assertEquals(HostUpdateOutcome.Unknown, subject.outcome)
        subject.cancel()
        subject.requestPreview()
        val restarted = controller()
        for (other in others) restarted.authenticated(other, true)
        restarted.authenticated(identity, false)
        assertEquals(listOf("preview", "confirm op-17"), client.calls)
        client.evidence = null
        restarted.authenticated(identity, true)
        assertEquals(HostUpdateOutcome.Unknown, restarted.outcome)
        restarted.requestPreview()
        restarted.review()
        restarted.install("op-17")
        client.evidence = HostUpdateOutcome.Updated
        restarted.authenticated(identity, true)
        assertEquals(HostUpdateOutcome.Updated, restarted.outcome)
        assertEquals(listOf("preview", "confirm op-17", "status op-17", "status op-17"), client.calls)
        assertEquals(receipt, store.receipt)
        assertEquals(1, client.admissions)
    }
}
