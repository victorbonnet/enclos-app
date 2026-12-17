package io.github.victorbonnet.enclos

import android.content.ContentValues
import android.content.Context
import android.database.DatabaseUtils
import android.os.SystemClock
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

/**
 * Focused regression tests for [OwnedMainActivityCleanup]:
 * - deletes `conversations.db` created by a test's [MainActivity] / [AppModel] after draining
 *   async writers and closing [Store];
 * - preserves a preexisting `conversations.db` untouched while still finishing the Activity and
 *   clearing [AppModel];
 * - refuses capture/launch when a preexisting live [MainActivity] exists and never tears down an
 *   unowned or reused `singleTask` [MainActivity].
 */
@RunWith(AndroidJUnit4::class)
class OwnedMainActivityCleanupTest {
    private val runner get() = InstrumentationRegistry.getInstrumentation()

    private fun until(why: String, deadlineMs: Long = 10_000, condition: () -> Boolean) {
        val end = SystemClock.uptimeMillis() + deadlineMs
        while (SystemClock.uptimeMillis() < end) {
            if (condition()) return
            SystemClock.sleep(50)
        }
        fail(why)
    }

    private fun requireEmptyTarget(context: Context) {
        check(!PushSetup.configured) { "Use the push-disabled disposable test pair." }
        check(context.getSharedPreferences("hosts", Context.MODE_PRIVATE).getString("hosts", "[]") == "[]") {
            "Use an empty disposable emulator."
        }
        check(!OwnedMainActivityCleanup.hasLiveMainActivity(runner)) {
            "Run on a reset disposable emulator: preexisting live MainActivity present"
        }
        val existing = OwnedMainActivityCleanup.databaseFiles(context).filter(File::exists)
        check(existing.isEmpty()) {
            "Run on a reset disposable emulator: preexisting database files ${existing.map(File::getName)}"
        }
    }

    @Test
    fun removes_database_created_by_launched_main_activity() {
        val context = runner.targetContext
        requireEmptyTarget(context)

        val cleanup = OwnedMainActivityCleanup.captureBeforeLaunch(runner)
        var activity: MainActivity? = null
        var model: AppModel? = null
        var primaryFailure: Throwable? = null
        try {
            activity = cleanup.launch()
            runner.runOnMainSync { model = ViewModelProvider(activity)[AppModel::class.java] }
            until("AppModel did not finish initial load") { model!!.ready }
            assertTrue(
                "MainActivity/AppModel should have created conversations.db",
                OwnedMainActivityCleanup.databaseFiles(context).any(File::exists),
            )
            cleanup.finishAndRelease(activity, model)
            assertTrue("MainActivity should be destroyed", activity.isDestroyed)
            assertNull("AppModel push-token listener should be cleared", PushTokens.changed)
            assertFalse(
                "conversations.db and side files should be removed",
                OwnedMainActivityCleanup.databaseFiles(context).any(File::exists),
            )
        } catch (t: Throwable) {
            primaryFailure = t
            throw t
        } finally {
            val cleanupFailure = runCatching { cleanup.finishAndRelease(activity, model) }.exceptionOrNull()
            if (cleanupFailure != null) {
                if (primaryFailure != null) primaryFailure.addSuppressed(cleanupFailure) else throw cleanupFailure
            }
        }
    }

    @Test
    fun preserves_preexisting_database_while_clearing_activity_and_model() {
        val context = runner.targetContext
        requireEmptyTarget(context)

        val host = "fixture-preexisting"
        val conversationId = "conv-${UUID.randomUUID()}"
        var seedClosed = false
        var verifyStoreOpen = false
        var cleanup: OwnedMainActivityCleanup? = null
        var activity: MainActivity? = null
        var model: AppModel? = null
        var primaryFailure: Throwable? = null
        try {
            val seedStore = Store(context)
            try {
                seedStore.writableDatabase.insertOrThrow("conversations", null, ContentValues().apply {
                    put("host", host)
                    put("id", conversationId)
                    put("agent", "box/agent")
                    put("title", "Keep me")
                })
            } finally {
                seedStore.close()
                seedClosed = true
            }

            cleanup = OwnedMainActivityCleanup.captureBeforeLaunch(runner)
            activity = cleanup.launch()
            runner.runOnMainSync { model = ViewModelProvider(activity)[AppModel::class.java] }
            until("AppModel did not finish initial load") { model!!.ready }
            cleanup.finishAndRelease(activity, model)

            assertTrue("MainActivity should be destroyed", activity.isDestroyed)
            assertNull("AppModel push-token listener should be cleared", PushTokens.changed)
            assertTrue(
                "Preexisting conversations.db must be preserved",
                OwnedMainActivityCleanup.databaseFiles(context).any { it.name == OwnedMainActivityCleanup.DATABASE_NAME && it.exists() },
            )
            verifyStoreOpen = true
            val verifyStore = Store(context)
            try {
                val count = DatabaseUtils.queryNumEntries(
                    verifyStore.readableDatabase,
                    "conversations",
                    "host = ? AND id = ?",
                    arrayOf(host, conversationId),
                )
                assertEquals("Preexisting database row must remain intact", 1L, count)
            } finally {
                verifyStore.close()
                verifyStoreOpen = false
            }
        } catch (t: Throwable) {
            primaryFailure = t
            throw t
        } finally {
            var cleanupFailure: Throwable? = null
            fun runCleanup(action: () -> Unit): Boolean = try {
                action()
                true
            } catch (t: Throwable) {
                if (cleanupFailure == null) cleanupFailure = t else cleanupFailure.addSuppressed(t)
                false
            }

            val teardownQuiescent = if (cleanup != null) {
                runCleanup { cleanup.finishAndRelease(activity, model) }
            } else {
                var live = true
                runCleanup { live = OwnedMainActivityCleanup.hasLiveMainActivity(runner) } && !live
            }

            // Only remove the sentinel database created by this test after requireEmptyTarget
            // verified absence and after model/activity teardown and all writers are quiescent.
            // If teardown or store close failed, preserve the DB rather than unlinking under a
            // possibly live writer.
            if (teardownQuiescent && seedClosed && !verifyStoreOpen) {
                runCleanup {
                    val files = OwnedMainActivityCleanup.databaseFiles(context)
                    if (files.any(File::exists)) {
                        val answered = context.deleteDatabase(OwnedMainActivityCleanup.DATABASE_NAME)
                        val remaining = files.filter(File::exists)
                        check(remaining.isEmpty()) {
                            "Test sentinel database not deleted (deleteDatabase=$answered): ${remaining.map(File::getName)}"
                        }
                    }
                }
            }
            cleanupFailure?.let { failure ->
                if (primaryFailure != null) primaryFailure.addSuppressed(failure) else throw failure
            }
        }
    }

    @Test
    fun refuses_capture_when_preexisting_main_activity_is_live() {
        val context = runner.targetContext
        requireEmptyTarget(context)

        val ownerCleanup = OwnedMainActivityCleanup.captureBeforeLaunch(runner)
        var ownerActivity: MainActivity? = null
        var ownerModel: AppModel? = null
        var primaryFailure: Throwable? = null
        try {
            ownerActivity = ownerCleanup.launch()
            runner.runOnMainSync { ownerModel = ViewModelProvider(ownerActivity)[AppModel::class.java] }
            until("AppModel did not finish initial load") { ownerModel!!.ready }

            val refusal = runCatching { OwnedMainActivityCleanup.captureBeforeLaunch(runner) }.exceptionOrNull()
            assertTrue("Expected captureBeforeLaunch to refuse preexisting live MainActivity", refusal is IllegalStateException)
            assertFalse("Preexisting MainActivity must not be finishing", ownerActivity.isFinishing)
            assertFalse("Preexisting MainActivity must not be destroyed", ownerActivity.isDestroyed)
            assertNotNull("Preexisting AppModel push-token listener must remain active", PushTokens.changed)
            assertTrue(
                "Preexisting database must remain intact",
                OwnedMainActivityCleanup.databaseFiles(context).any(File::exists),
            )
        } catch (t: Throwable) {
            primaryFailure = t
            throw t
        } finally {
            val cleanupFailure = runCatching { ownerCleanup.finishAndRelease(ownerActivity, ownerModel) }.exceptionOrNull()
            if (cleanupFailure != null) {
                if (primaryFailure != null) primaryFailure.addSuppressed(cleanupFailure) else throw cleanupFailure
            }
        }
    }

    @Test
    fun refuses_reused_or_unowned_main_activity_without_teardown() {
        val context = runner.targetContext
        requireEmptyTarget(context)

        val ownerCleanup = OwnedMainActivityCleanup.captureBeforeLaunch(runner)
        val reuseCleanup = OwnedMainActivityCleanup.captureBeforeLaunch(runner)
        val failedLaunchCleanup = OwnedMainActivityCleanup.captureBeforeLaunch(runner)
        var ownerActivity: MainActivity? = null
        var ownerModel: AppModel? = null
        var primaryFailure: Throwable? = null
        try {
            ownerActivity = ownerCleanup.launch()
            runner.runOnMainSync { ownerModel = ViewModelProvider(ownerActivity)[AppModel::class.java] }
            until("AppModel did not finish initial load") { ownerModel!!.ready }

            val launchRefusal = runCatching { reuseCleanup.launch() }.exceptionOrNull()
            assertTrue("Expected launch to refuse when a live MainActivity already exists", launchRefusal is IllegalStateException)

            val trackRefusal = runCatching { reuseCleanup.track(ownerActivity) }.exceptionOrNull()
            assertTrue("Expected track to refuse reused/unowned MainActivity", trackRefusal is IllegalStateException)

            reuseCleanup.finishAndRelease(ownerActivity, ownerModel)
            failedLaunchCleanup.finishAndRelease(null, null)

            assertFalse("Preexisting MainActivity must not be finishing after unowned cleanup", ownerActivity.isFinishing)
            assertFalse("Preexisting MainActivity must not be destroyed after unowned cleanup", ownerActivity.isDestroyed)
            assertNotNull("Preexisting AppModel push-token listener must remain active", PushTokens.changed)
            assertTrue(
                "Preexisting database must remain intact after unowned cleanup",
                OwnedMainActivityCleanup.databaseFiles(context).any(File::exists),
            )
        } catch (t: Throwable) {
            primaryFailure = t
            throw t
        } finally {
            var cleanupFailure: Throwable? = null
            fun runCleanup(action: () -> Unit) {
                try {
                    action()
                } catch (t: Throwable) {
                    if (cleanupFailure == null) cleanupFailure = t else cleanupFailure.addSuppressed(t)
                }
            }
            runCleanup { reuseCleanup.finishAndRelease(null, null) }
            runCleanup { failedLaunchCleanup.finishAndRelease(null, null) }
            runCleanup { ownerCleanup.finishAndRelease(ownerActivity, ownerModel) }
            cleanupFailure?.let { failure ->
                if (primaryFailure != null) primaryFailure.addSuppressed(failure) else throw failure
            }
        }
    }
}
