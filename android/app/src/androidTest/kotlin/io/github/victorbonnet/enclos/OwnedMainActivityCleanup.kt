package io.github.victorbonnet.enclos

import android.app.Activity
import android.app.Instrumentation
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.CreationExtras
import androidx.test.runner.lifecycle.ActivityLifecycleCallback
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import java.io.File
import java.util.Collections
import java.util.IdentityHashMap
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.TimeUnit

/**
 * Establishes ownership of a single [MainActivity] launched by an instrumented test and releases
 * its [AppModel] cleanly:
 * - refuses capture or launch if any live [MainActivity] already exists;
 * - records the test-owned instance, task ID, and [ViewModelStore] when created with this helper's
 *   launch token, and limits teardown to that instance and its verified recreations;
 * - never finishes or clears a preexisting or reused `singleTask` [MainActivity];
 * - waits for destroy and [AppModel.onCleared], drains `disk`, `work`, and `saving`, closes
 *   [Store], and deletes `conversations.db` **only** when the database was absent before launch
 *   and teardown completed cleanly.
 */
internal class OwnedMainActivityCleanup private constructor(
    private val instrumentation: Instrumentation,
    private val context: Context,
    private val dbAbsentBefore: Boolean,
) {
    private val launchToken = UUID.randomUUID().toString()
    private val ownedActivities: MutableSet<MainActivity> = Collections.newSetFromMap(IdentityHashMap())
    private var ownedTaskId: Int? = null
    private var ownedViewModelStore: ViewModelStore? = null
    private var launching = false
    private var callbackRegistered = false
    private var released = false
    private var trackedModel: AppModel? = null
    private var store: Store? = null
    private var cleared: CountDownLatch? = null

    private val lifecycleCallback = ActivityLifecycleCallback { activity, stage ->
        if (activity !is MainActivity || stage != Stage.CREATED) return@ActivityLifecycleCallback
        if (launching && ownedActivities.isEmpty() && activity.intent?.getStringExtra(EXTRA_OWNED_LAUNCH_TOKEN) == launchToken) {
            claimOwnedOnMain(activity)
        } else if (isVerifiedRecreationOnMain(activity)) {
            ownedActivities.add(activity)
            observeOwnedOnMain(activity)
        }
    }

    init {
        onMain {
            ActivityLifecycleMonitorRegistry.getInstance().addLifecycleCallback(lifecycleCallback)
            callbackRegistered = true
        }
    }

    /** Returns an [Intent] tagged with this helper's unique ownership token. */
    fun launchIntent(
        base: Intent = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
    ): Intent = Intent(base).putExtra(EXTRA_OWNED_LAUNCH_TOKEN, launchToken)

    /**
     * Launches a fresh [MainActivity] owned by this helper. Refuses if a preexisting live
     * [MainActivity] is already present or if `singleTask` launch returns a reused instance.
     */
    fun launch(
        intent: Intent = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
    ): MainActivity {
        onMain {
            check(!released) { "OwnedMainActivityCleanup has already been released" }
            check(ownedActivities.isEmpty()) { "OwnedMainActivityCleanup already owns a MainActivity" }
            val preexisting = liveMainActivitiesOnMain()
            check(preexisting.isEmpty()) {
                "Refusing to launch MainActivity: preexisting live MainActivity already present (${preexisting.map(::describe)})"
            }
            launching = true
        }
        val launched = try {
            instrumentation.startActivitySync(launchIntent(intent)) as MainActivity
        } finally {
            onMain { launching = false }
        }
        track(launched)
        return launched
    }

    /**
     * Verifies that [activity] is owned by this helper (created by [launch] or a verified
     * recreation of it) and captures its [AppModel], [Store], and clear latch. Refuses unowned
     * or reused `singleTask` instances without claiming them.
     */
    fun track(activity: MainActivity) {
        onMain {
            val isOwned = ownedActivities.contains(activity) || isVerifiedRecreationOnMain(activity)
            check(isOwned) {
                "Refusing to track unowned or reused MainActivity: ${describe(activity)}"
            }
            ownedActivities.add(activity)
            observeOwnedOnMain(activity)
        }
    }

    /**
     * Finishes only this helper's owned [MainActivity] and its verified recreations, drains its
     * [AppModel] executors, closes its [Store], and removes `conversations.db` if and only if it
     * did not exist when [captureBeforeLaunch] ran.
     *
     * If no activity was ever owned (e.g. launch failed before creation or returned a reused
     * `singleTask` instance), this method unregisters its callback and returns without touching
     * any activity, model, or database.
     */
    fun finishAndRelease(activity: MainActivity? = null, model: AppModel? = null) {
        try {
            val hasOwned = onMain {
                if (released) return@onMain false
                if (ownedActivities.isEmpty()) return@onMain false
                if (activity != null && (ownedActivities.contains(activity) || isVerifiedRecreationOnMain(activity))) {
                    ownedActivities.add(activity)
                    observeOwnedOnMain(activity)
                }
                if (trackedModel == null && model != null && ownedActivities.any { existingModelOnMain(it) === model }) {
                    adoptModelOnMain(model)
                }
                true
            }
            if (!hasOwned) return

            val deadline = SystemClock.uptimeMillis() + 20_000
            while (true) {
                val liveOwned = onMain {
                    val live = liveOwnedMainActivitiesOnMain()
                    live.forEach(::observeOwnedOnMain)
                    live.filterNot(Activity::isFinishing).forEach(Activity::finish)
                    live
                }
                if (liveOwned.isEmpty()) break
                if (SystemClock.uptimeMillis() >= deadline) {
                    throw IllegalStateException("Owned MainActivity was not destroyed within 20 s: ${liveOwned.map(::describe)}")
                }
                SystemClock.sleep(50)
            }

            val snapshot = onMain { Triple(trackedModel, store, cleared) }
            val ownedModel = snapshot.first
            val ownedStore = snapshot.second
            val ownedCleared = snapshot.third

            ownedCleared?.let { latch ->
                if (!latch.await(20, TimeUnit.SECONDS)) {
                    throw IllegalStateException("AppModel was not cleared within 20 s")
                }
            }
            if (ownedModel != null) {
                waitUntil("AppModel push-token listener was not cleared within 20 s") {
                    onMain { PushTokens.changed == null }
                }
            }
            instrumentation.waitForIdleSync()

            ownedModel?.let { m ->
                listOf("disk", "work", "saving").forEach { name ->
                    val executor = field(m, name) as ExecutorService
                    check(executor.awaitTermination(10, TimeUnit.SECONDS)) {
                        "AppModel.$name executor was still running after onCleared"
                    }
                }
            }
            ownedStore?.close()

            if (dbAbsentBefore) {
                val files = databaseFiles(context)
                if (files.any(File::exists)) {
                    val answered = context.deleteDatabase(DATABASE_NAME)
                    val remaining = files.filter(File::exists)
                    check(remaining.isEmpty()) {
                        "Database $DATABASE_NAME was not deleted (deleteDatabase=$answered): ${remaining.map(File::getName)}"
                    }
                }
            }
            instrumentation.waitForIdleSync()
            onMain { released = true }
        } finally {
            unregisterCallback()
        }
    }

    private fun unregisterCallback() {
        onMain {
            if (callbackRegistered) {
                ActivityLifecycleMonitorRegistry.getInstance().removeLifecycleCallback(lifecycleCallback)
                callbackRegistered = false
            }
        }
    }

    private fun claimOwnedOnMain(activity: MainActivity) {
        ownedActivities.add(activity)
        if (ownedTaskId == null) {
            ownedTaskId = activity.taskId
            ownedViewModelStore = activity.viewModelStore
        }
        observeOwnedOnMain(activity)
    }

    private fun isVerifiedRecreationOnMain(candidate: MainActivity): Boolean {
        val taskId = ownedTaskId ?: return false
        val vmStore = ownedViewModelStore ?: return false
        if (taskId == -1 || candidate.taskId != taskId) return false
        return candidate.viewModelStore === vmStore
    }

    private fun observeOwnedOnMain(candidate: MainActivity) {
        if (trackedModel != null) return
        val existing = existingModelOnMain(candidate) ?: return
        adoptModelOnMain(existing)
    }

    private fun adoptModelOnMain(model: AppModel) {
        trackedModel = model
        store = storeOf(model)
        val latch = CountDownLatch(1)
        model.addCloseable(AutoCloseable { latch.countDown() })
        cleared = latch
    }

    private fun liveOwnedMainActivitiesOnMain(): List<MainActivity> {
        val monitor = ActivityLifecycleMonitorRegistry.getInstance()
        val liveMonitored = Stage.values()
            .filter { it != Stage.DESTROYED }
            .flatMap { monitor.getActivitiesInStage(it) }
            .filterIsInstance<MainActivity>()
        liveMonitored.forEach { candidate ->
            if (!ownedActivities.contains(candidate) && isVerifiedRecreationOnMain(candidate)) {
                ownedActivities.add(candidate)
            }
        }
        val result = ArrayList<MainActivity>()
        liveMonitored.filterTo(result) { ownedActivities.contains(it) }
        ownedActivities.forEach { owned ->
            if (!owned.isDestroyed && result.none { it === owned }) {
                result.add(owned)
            }
        }
        return result
    }

    private class NoModel : RuntimeException()

    private fun existingModelOnMain(activity: MainActivity): AppModel? = try {
        val refuse = object : ViewModelProvider.Factory {
            override fun <T : ViewModel> create(modelClass: Class<T>, extras: CreationExtras): T = throw NoModel()
        }
        ViewModelProvider(activity.viewModelStore, refuse, activity.defaultViewModelCreationExtras)[AppModel::class.java]
    } catch (_: NoModel) {
        null
    }

    private fun storeOf(model: AppModel): Store {
        val field = AppModel::class.java.getDeclaredField("store")
        check(field.type == Store::class.java) { "AppModel.store is ${field.type.name}, not Store" }
        field.isAccessible = true
        return checkNotNull(field.get(model) as? Store) { "AppModel.store was null" }
    }

    private fun field(model: AppModel, name: String): Any =
        AppModel::class.java.getDeclaredField(name).apply { isAccessible = true }.get(model)!!

    private fun <T> onMain(block: () -> T): T = runOnMain(instrumentation, block)

    private fun waitUntil(why: String, deadlineMs: Long = 20_000, condition: () -> Boolean) {
        val end = SystemClock.uptimeMillis() + deadlineMs
        while (SystemClock.uptimeMillis() < end) {
            if (condition()) return
            SystemClock.sleep(50)
        }
        throw IllegalStateException(why)
    }

    companion object {
        const val DATABASE_NAME = "conversations.db"
        private const val EXTRA_OWNED_LAUNCH_TOKEN = "io.github.victorbonnet.enclos.test.OWNED_LAUNCH_TOKEN"

        /**
         * Lists `conversations.db` and its SQLite side files without opening SQLite or creating
         * the `databases` directory.
         */
        fun databaseFiles(context: Context): List<File> {
            val folder = File(context.applicationInfo.dataDir, "databases")
            return listOf("", "-journal", "-wal", "-shm", "-wipecheck").map { File(folder, DATABASE_NAME + it) }
        }

        /** Returns true if any non-destroyed [MainActivity] is currently tracked by instrumentation. */
        fun hasLiveMainActivity(instrumentation: Instrumentation): Boolean =
            runOnMain(instrumentation) { liveMainActivitiesOnMain().isNotEmpty() }

        /**
         * Refuses if any live [MainActivity] already exists, then records whether
         * `conversations.db` was absent before the test launches [MainActivity].
         */
        fun captureBeforeLaunch(instrumentation: Instrumentation): OwnedMainActivityCleanup {
            val preexisting = runOnMain(instrumentation) { liveMainActivitiesOnMain().map(::describe) }
            check(preexisting.isEmpty()) {
                "Refusing to capture MainActivity ownership: preexisting live MainActivity already present ($preexisting)"
            }
            val context = instrumentation.targetContext
            return OwnedMainActivityCleanup(
                instrumentation = instrumentation,
                context = context,
                dbAbsentBefore = databaseFiles(context).none(File::exists),
            )
        }

        private fun liveMainActivitiesOnMain(): List<MainActivity> {
            val monitor = ActivityLifecycleMonitorRegistry.getInstance()
            return Stage.values()
                .filter { it != Stage.DESTROYED }
                .flatMap { monitor.getActivitiesInStage(it) }
                .filterIsInstance<MainActivity>()
        }

        private fun describe(activity: MainActivity): String =
            "MainActivity@${Integer.toHexString(System.identityHashCode(activity))}(task=${activity.taskId}, finishing=${activity.isFinishing}, destroyed=${activity.isDestroyed})"

        private fun <T> runOnMain(instrumentation: Instrumentation, block: () -> T): T {
            var result: Result<T>? = null
            instrumentation.runOnMainSync { result = runCatching(block) }
            return result!!.getOrThrow()
        }
    }
}
