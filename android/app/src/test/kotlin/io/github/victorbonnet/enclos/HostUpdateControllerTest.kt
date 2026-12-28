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
            val fake = FakeHostUpdateClient(invalid ?: preview) { now }
            fake.response = invalid
            val controller = HostUpdateController(fake, store, { now }, UpdateTrack.Release)
            controller.authenticated(identity, true)
            controller.requestPreview()
            controller.review()
            assertNull(controller.presentation)
            controller.install("op-17")
            assertEquals(listOf("preview"), fake.calls)
            assertNull(store.receipt)
        }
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
            assertNull(receipts.receipt)
            assertEquals(listOf("preview", "confirm op-17"), fake.calls)
            assertEquals(0, fake.admissions)
            if (fake.refuse) {
                fake.refuse = false
                controller.requestPreview()
                assertEquals(listOf("preview", "confirm op-17", "preview"), fake.calls)
                controller.review()
                controller.install("op-18")
                assertEquals(HostUpdateReceipt(identity, "op-18"), receipts.receipt)
                assertEquals(HostUpdateOutcome.Accepted, controller.outcome)
                assertEquals(1, fake.admissions)
                assertEquals(listOf("preview", "confirm op-17", "preview", "confirm op-18"), fake.calls)
            }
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
        assertNull(store.receipt)
        assertEquals(0, fake.admissions)
    }

    @Test fun expiryAfterReservationSettlesOnlyTheProvablyUnsentReceipt() {
        val backing = MemoryUpdateReceipts()
        val expiringStore = object : HostUpdateReceiptStore {
            override val receipt get() = backing.receipt
            override fun reserve(receipt: HostUpdateReceipt): Boolean {
                val reserved = backing.reserve(receipt)
                if (reserved) now = preview.expiresAtElapsedMs
                return reserved
            }
            override fun releaseIfMatching(receipt: HostUpdateReceipt) = backing.releaseIfMatching(receipt)
        }
        val fake = FakeHostUpdateClient(preview) { now }
        val controller = HostUpdateController(fake, expiringStore, { now }, UpdateTrack.Release)
        controller.authenticated(identity, true)
        controller.requestPreview()
        controller.review()
        controller.install("op-17")
        assertNull(backing.receipt)
        assertEquals(0, fake.admissions)
        assertEquals(listOf("preview"), fake.calls)
        now = 100
        controller.requestPreview()
        assertEquals(listOf("preview", "preview"), fake.calls)
    }

    @Test fun releaseRequiresMatchingIdentityAndOperation() {
        assertEquals(true, store.reserve(receipt))
        assertEquals(false, store.releaseIfMatching(receipt.copy(operationId = "op-18")))
        for (other in others) {
            assertEquals(false, store.releaseIfMatching(receipt.copy(identity = other)))
        }
        assertEquals(receipt, store.receipt)
    }

    @Test fun forgedFakePreviewCannotDisplayFactsNotBoundToItsToken() {
        for (altered in listOf(
            preview.copy(affected = "Altered impact"),
            preview.copy(target = preview.target.copy(build = 144)),
        )) {
            client.response = altered
            review()
            assertNull(subject.presentation)
            assertNull(subject.dialog)
            subject.install("op-17")
            assertNoSend()
        }
        assertEquals(listOf("preview", "preview"), client.calls)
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

    private fun confirmWithoutAdmission() {
        client.ambiguousBeforeAdmission = true
        review()
        subject.install("op-17")
        assertEquals(HostUpdateOutcome.Unknown, subject.outcome)
        assertEquals(receipt, store.receipt)
        assertEquals(0, client.admissions)
    }

    @Test fun statusNotStartedAllowsANewExplicitPreview() {
        confirmWithoutAdmission()
        client.unadmittedStatus = HostUpdateOutcome.NotStarted
        subject.authenticated(identity, true)
        assertEquals(HostUpdateOutcome.NotStarted, subject.outcome)
        assertNull(store.receipt)
        assertEquals(listOf("preview", "confirm op-17", "status op-17"), client.calls)
        subject.requestPreview()
        assertEquals(preview.presentation(), subject.presentation)
        assertEquals(listOf("preview", "confirm op-17", "status op-17", "preview"), client.calls)
    }

    @Test fun statusNotStartedCannotReleaseAReplacementReceipt() {
        confirmWithoutAdmission()
        client.unadmittedStatus = HostUpdateOutcome.NotStarted
        val replacement = receipt.copy(operationId = "op-18")
        val replacingClient = object : HostUpdateClient by client {
            override fun status(receipt: HostUpdateReceipt): HostUpdateOutcome {
                val status = client.status(receipt)
                check(store.releaseIfMatching(receipt))
                check(store.reserve(replacement))
                return status
            }
        }
        val restarted = HostUpdateController(replacingClient, store, { now }, UpdateTrack.Release)
        restarted.authenticated(identity, true)
        assertEquals(HostUpdateOutcome.NotStarted, restarted.outcome)
        assertEquals(replacement, store.receipt)
        subject.authenticated(identity, true)
        assertEquals(HostUpdateOutcome.Unknown, subject.outcome)
        assertEquals(replacement, store.receipt)
        assertEquals(listOf("preview", "confirm op-17", "status op-17", "status op-18"), client.calls)
    }

    @Test fun statusUnknownRetainsTheReservationAndBlocksPreview() {
        confirmWithoutAdmission()
        subject.authenticated(identity, true)
        assertEquals(HostUpdateOutcome.Unknown, subject.outcome)
        assertEquals(receipt, store.receipt)
        subject.requestPreview()
        assertEquals(listOf("preview", "confirm op-17", "status op-17"), client.calls)
    }

    @Test fun statusOtherKnownEvidenceKeepsTheReservation() {
        client.dropReply = true
        review()
        subject.install("op-17")
        val expectedCalls = mutableListOf("preview", "confirm op-17")
        for (status in listOf(
            HostUpdateOutcome.Accepted, HostUpdateOutcome.Running,
            HostUpdateOutcome.Updated, HostUpdateOutcome.Restored, HostUpdateOutcome.Interrupted,
        )) {
            client.evidence = status
            subject.authenticated(identity, true)
            assertEquals(status, subject.outcome)
            assertEquals(receipt, store.receipt)
            subject.requestPreview()
            expectedCalls += "status op-17"
            assertEquals(expectedCalls, client.calls)
            assertEquals(1, client.admissions)
        }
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
