package io.github.victorbonnet.enclos

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import io.github.victorbonnet.enclos.core.DeviceSession
import io.github.victorbonnet.enclos.core.NoHandle
import okhttp3.Request
import okhttp3.WebSocket
import okio.ByteString
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/** The one made-up host of the usage probe; it is never a paired host. */
internal const val USAGE_PROBE_HOST = "host"

/** How long the local bridge holds an answer by default, so that loading shows first. */
internal const val USAGE_PROBE_ANSWER_MS = 1_500L

/** What the usage probe needs of the process it runs in, read only. A test says its own. */
internal object UsageProbeTarget {
    var pushConfigured: () -> Boolean = { PushSetup.configured }
    var keyAliases: () -> List<String> = {
        java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.aliases().toList()
    }

    /**
     * Why no model may be made here, or null. Its preferences and files are its own
     * ([UsageProbeApp]), but two things are the process's: the push hook, which one live model
     * holds, and the Android Keystore, where a model's start deletes every device key that none
     * of its hosts names: here all of them. A build with push settings registers for push when
     * its process starts, before any Activity, so it is no build to run this in.
     */
    fun refusal(): String? {
        if (pushConfigured()) return "push is configured in this build"
        if (PushTokens.changed != null) return "another AppModel is live in this process"
        val aliases = try {
            keyAliases()
        } catch (_: Exception) {
            return "the device keys could not be read"
        }
        return if (aliases.any { it.startsWith(DEVICE_KEY_PREFIX) }) "a device signing key exists" else null
    }
}

/**
 * The production [AppModel] over nothing of the app's own: its preferences are in memory, its
 * files in a folder of its own, and its one host's connection a [UsageProbeBridge]. The hosts
 * this app paired are not read, and nothing opens a connection. [close] ends all of it.
 *
 * The model's private members are reached by name, so that production code needs no seam.
 */
internal class UsageProbe(base: Application, answerMs: Long) : AutoCloseable {
    val app = UsageProbeApp(base)
    private val models = ViewModelStore()
    val model: AppModel = ViewModelProvider(models, ViewModelProvider.AndroidViewModelFactory(app))[AppModel::class.java]
    val bridge = UsageProbeBridge(answerMs) { report -> receive.invoke(model, host, report) }
    val agent = Agent(USAGE_PROBE_HOST, "lab/worker", "hermes", listOf("tasks"))
    var closed = false
        private set

    private val host = Host(USAGE_PROBE_HOST, PROBE_URL, ByteArray(32), "device", byteArrayOf(), "usage-probe", byteArrayOf())
    private val receive = AppModel::class.java.getDeclaredMethod("received", Host::class.java, JSONObject::class.java)
        .apply { isAccessible = true }

    /** Puts the made-up agent, its running task and its host's connection in the model; once it is [AppModel.ready]. */
    fun seed() {
        model.agents.add(agent)
        model.tasks.load(
            listOf(
                AgentTask(
                    agent.host, "t-usage-probe", "Review the nightly build", agent.name, null, "home",
                    TaskState.Running, System.currentTimeMillis() / 1000 - 12 * 60, null,
                ),
            ),
        )
        member<MutableMap<String, Set<String>>>(model, "hostCapabilities")[agent.host] = setOf("usage", "usage.cost", "usage.series")
        member<MutableMap<String, BridgeConnection>>(model, "connections")[agent.host] = bridge.connection
        model.links[agent.host] = HostLink.Connected("fixture-person")
    }

    /**
     * Ends the model as Android does (its scope, then its own end), and what that leaves: waits
     * for its threads, drops what they posted, closes its database and deletes its files.
     */
    override fun close() {
        if (closed) return
        closed = true
        bridge.release()
        val threads = listOf("saving", "work", "disk").associateWith { member<ExecutorService>(model, it) } +
            ("images" to member<ExecutorService>(model.agentImages, "io"))
        models.clear()
        val running = threads.filterValues { !it.awaitTermination(5, TimeUnit.SECONDS) }.keys
        member<Handler>(model, "main").removeCallbacksAndMessages(null)
        member<Store>(model, "store").close()
        app.folder.deleteRecursively()
        check(running.isEmpty()) { "still running after the model's end: $running" }
    }
}

/**
 * The one host's connection: an open [BridgeConnection] over a socket that is only this object.
 * Every frame the model sends is kept in [frames]; `usage.get` is answered on the main thread
 * after [answerMs], through [answer], and nothing else is accepted.
 */
internal class UsageProbeBridge(private val answerMs: Long, private val answer: (JSONObject) -> Unit) {
    val frames = mutableListOf<JSONObject>()
    var closes = 0
        private set
    private val main = Handler(Looper.getMainLooper())

    val socket: WebSocket = object : WebSocket {
        override fun request() = Request.Builder().url(PROBE_URL).build()
        override fun queueSize() = 0L
        override fun send(text: String) = false
        override fun send(bytes: ByteString): Boolean {
            val frame = JSONObject(bytes.utf8())
            frames += frame
            if (frame.getString("type") != "usage.get") return false
            main.postDelayed({ answer(usageProbeReport(frame)) }, answerMs)
            return true
        }
        override fun close(code: Int, reason: String?): Boolean { closes++; return true }
        override fun cancel() {}
    }

    val connection = BridgeConnection(PROBE_URL, ByteArray(32), { error("no handshake here") }, { error("no handshake here") }, {}, {}, {}).also {
        // In clear: there is no handshake, and no one to read it.
        val session = object : DeviceSession(NoHandle) {
            override fun encrypt(plaintext: ByteArray) = plaintext
        }
        for ((name, value) in listOf("socket" to socket, "session" to session)) {
            BridgeConnection::class.java.getDeclaredField(name).apply { isAccessible = true }.set(it, value)
        }
    }

    fun sent(type: String) = frames.filter { it.getString("type") == type }

    /** Drops the answers still to come. */
    fun release() = main.removeCallbacksAndMessages(null)
}

/**
 * The made-up `usage.report` to [request], answered at [now] (Unix seconds): the host's last day,
 * or one agent's window with a point in each bucket that saw a call. The points are the chart's
 * own buckets, and add up to the total exactly.
 */
internal fun usageProbeReport(request: JSONObject, now: Long = System.currentTimeMillis() / 1000): JSONObject {
    val since = request.getLong("since")
    val report = JSONObject().put("type", "usage.report").put("of", request.getString("id")).put("since", since).put("outside", true)
    val bucket = request.optLong("bucket")
    val window = if (bucket == 0L) UsageWindow.Day else UsageWindow.entries.filter { it.bucket == bucket }
        .minBy { abs(now - since - it.seconds) }
    val days = when (window) { UsageWindow.Day -> 1; UsageWindow.Week -> 5; UsageWindow.Month -> 18 }
    val calls = 26 * days
    // What the first [n] calls used: each part is a difference of two of these, so no rounding is lost.
    fun tokens(n: Int) = 851_900L * days * n / calls
    fun cost(n: Int) = 420_000L * days * n / calls
    fun usd(micros: Long) = JSONObject().put("usd_micros", micros)
    val total = JSONObject().put("calls", calls).put(
        "tokens", JSONObject().put("input", 84_580L * days).put("output", 6_100L * days).put("cache_read", 761_220L * days),
    )
    report.put("agents", JSONArray().put(JSONObject().put("agent", "lab/worker").put("outside", true).put("total", total).put("cost", usd(cost(calls)))))
    if (bucket == 0L) return report

    val starts = usageBars(emptyList(), window, since + window.seconds, request.getLong("offset")).map { it.at }
    val weights = starts.indices.map { WEIGHTS[it % WEIGHTS.size] }
    val points = JSONArray()
    var before = 0
    starts.forEachIndexed { i, at ->
        val upTo = calls * weights.take(i + 1).sum() / weights.sum()
        if (upTo > before) {
            points.put(
                JSONObject().put("at", at).put("calls", upTo - before).put("tokens", tokens(upTo) - tokens(before))
                    .put("cost", usd(cost(upTo) - cost(before))),
            )
        }
        before = upTo
    }
    return report.put("sum", points)
}

private val WEIGHTS = listOf(3, 5, 2, 8, 6, 9, 4)

/** Never resolved: nothing opens the connection, and `.invalid` names no host. */
private const val PROBE_URL = "https://usage-probe.invalid"

@Suppress("UNCHECKED_CAST")
private fun <T> member(of: Any, name: String): T = of.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(of) as T

/**
 * The application the probe's model is given: the system services are [base]'s, but preferences
 * are in memory and files are in [folder], empty at first, so nothing the app kept is read or written.
 */
internal class UsageProbeApp(base: Application) : Application() {
    val folder = File(base.cacheDir, "usage-probe")
    private val preferences = mutableMapOf<String, SharedPreferences>()

    init {
        attachBaseContext(base)
        folder.deleteRecursively()
    }

    private fun sub(name: String) = File(folder, name).apply { mkdirs() }

    override fun getApplicationContext(): Context = this
    @Synchronized override fun getSharedPreferences(name: String, mode: Int) = preferences.getOrPut(name) { MemoryPreferences() }
    @Synchronized override fun deleteSharedPreferences(name: String): Boolean { preferences.remove(name); return true }
    override fun getDataDir() = sub("data")
    override fun getFilesDir() = sub("files")
    override fun getNoBackupFilesDir() = sub("no-backup")
    override fun getCacheDir() = sub("cache")
    override fun getDatabasePath(name: String) = File(sub("databases"), name)
}

/** Preferences that live as long as the object. It tells no listener: the model registers none. */
private class MemoryPreferences : SharedPreferences {
    private val values = mutableMapOf<String, Any>()

    @Synchronized override fun getAll(): MutableMap<String, *> = values.toMutableMap()
    @Synchronized override fun contains(key: String) = key in values
    override fun getString(key: String, defValue: String?) = all[key] as String? ?: defValue
    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(key: String, defValues: MutableSet<String>?) = (all[key] as Set<String>?)?.toMutableSet() ?: defValues
    override fun getInt(key: String, defValue: Int) = all[key] as Int? ?: defValue
    override fun getLong(key: String, defValue: Long) = all[key] as Long? ?: defValue
    override fun getFloat(key: String, defValue: Float) = all[key] as Float? ?: defValue
    override fun getBoolean(key: String, defValue: Boolean) = all[key] as Boolean? ?: defValue
    override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    override fun edit(): SharedPreferences.Editor = Edit()

    private inner class Edit : SharedPreferences.Editor {
        private var clear = false
        private val changes = mutableMapOf<String, Any?>()

        private fun change(key: String, value: Any?) = apply { changes[key] = value }
        override fun putString(key: String, value: String?) = change(key, value)
        override fun putStringSet(key: String, values: MutableSet<String>?) = change(key, values?.toSet())
        override fun putInt(key: String, value: Int) = change(key, value)
        override fun putLong(key: String, value: Long) = change(key, value)
        override fun putFloat(key: String, value: Float) = change(key, value)
        override fun putBoolean(key: String, value: Boolean) = change(key, value)
        override fun remove(key: String) = change(key, null)
        override fun clear() = apply { clear = true }
        override fun apply() { commit() }
        override fun commit(): Boolean = synchronized(this@MemoryPreferences) {
            if (clear) values.clear()
            changes.forEach { (key, value) -> if (value == null) values.remove(key) else values[key] = value }
            true
        }
    }
}
