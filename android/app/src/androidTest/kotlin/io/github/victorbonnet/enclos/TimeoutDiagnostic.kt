package io.github.victorbonnet.enclos

import android.os.Handler
import android.os.Looper
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * #152: what a fixture's timeout says, test code only. The timeout stays the
 * failure: its diagnostic is appended to its message, and a diagnostic that
 * fails is named there and carried in it, never thrown in its place
 * ([fail]). The fixture's own state (its bridges, read from the test's
 * thread) is snapshotted first, then the app's state is read on the main
 * looper, waited for [MAIN_READ_MILLIS] at most ([readOnMain]): a stalled
 * main looper leaves the fixture's snapshot intact and says so. Every list
 * and text is bounded, and every cut says what it left out ([Bounded]).
 * Synthetic names only: no key, no secret.
 */
internal object TimeoutDiagnostic {
    /** How long a diagnostic waits for the main looper, at most. */
    const val MAIN_READ_MILLIS = 2_000L

    /** The whole diagnostic's length, at most, before its truncation mark. */
    const val MAX_CHARS = 4_000

    /** The outcome of one bounded read on the main looper. */
    sealed interface MainRead<out T> {
        data class Read<T>(val value: T) : MainRead<T>
        data class Failed(val error: Throwable) : MainRead<Nothing>
        /** The main looper did not run the read within [millis]; [started] when it began it, still under way. */
        data class NoAnswer(val millis: Long, val started: Boolean) : MainRead<Nothing>
        /** The main looper would not take the read: it is quitting. */
        data object Refused : MainRead<Nothing>
        /** The waiting thread was interrupted; its interrupt is kept. */
        data object Interrupted : MainRead<Nothing>
    }

    /**
     * Runs [read] on the main looper and waits [millis] for it, never longer.
     * Unanswered, a read still queued is removed and never runs; one already
     * started finishes on the main thread, its result dropped. From the main
     * thread itself it runs in place.
     */
    fun <T> readOnMain(millis: Long = MAIN_READ_MILLIS, read: () -> T): MainRead<T> {
        val main = Looper.getMainLooper()
        if (Looper.myLooper() == main) return runCatching(read).fold({ MainRead.Read(it) }, { MainRead.Failed(it) })
        val done = CountDownLatch(1)
        val started = AtomicBoolean(false)
        val result = AtomicReference<MainRead<T>>()
        val task = Runnable {
            started.set(true)
            result.set(runCatching(read).fold({ MainRead.Read(it) }, { MainRead.Failed(it) }))
            done.countDown()
        }
        val handler = Handler(main)
        if (!handler.post(task)) return MainRead.Refused
        val answered = try {
            done.await(millis, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            handler.removeCallbacks(task)
            Thread.currentThread().interrupt()
            return MainRead.Interrupted
        }
        if (answered) return result.get()
        handler.removeCallbacks(task)
        return MainRead.NoAnswer(millis, started.get())
    }

    /** [read]'s outcome as a diagnostic's text, bounded. */
    fun <T> describe(read: MainRead<T>, render: (T) -> String = { it.toString() }): String = when (read) {
        is MainRead.Read -> Bounded.text(render(read.value), 600)
        is MainRead.Failed -> "not read: ${Bounded.text(read.error.toString(), 200)}"
        is MainRead.NoAnswer ->
            "not read: the main looper did not answer within ${read.millis} ms" + if (read.started) " (the read started and is still under way)" else " (the read never started)"
        MainRead.Refused -> "not read: the main looper refused the read (quitting)"
        MainRead.Interrupted -> "not read: interrupted while waiting for the main looper"
    }

    /**
     * The diagnostic of a timeout: each of [fixture]'s snapshots taken first,
     * in order, on the calling thread (one that fails is named, the others
     * still taken); only then [app], read on the main looper within
     * [mainMillis]. [onStep] sees each step's label as it starts (the order
     * a test checks). Bounded to [MAX_CHARS], the cut marked.
     */
    fun describe(
        fixture: List<Pair<String, () -> String>>,
        app: () -> String,
        mainMillis: Long = MAIN_READ_MILLIS,
        onStep: (String) -> Unit = {},
    ): String {
        val snapshots = fixture.map { (label, snapshot) ->
            onStep(label)
            val taken = runCatching(snapshot).getOrElse { "snapshot failed: ${Bounded.text(it.toString(), 200)}" }
            "$label: $taken"
        }
        onStep("app")
        val read = describe(readOnMain(mainMillis, app))
        return Bounded.text((snapshots + "app (main looper, at most $mainMillis ms): $read").joinToString("; "), MAX_CHARS)
    }

    /**
     * Throws the timeout: an [AssertionError] saying [head], then what
     * [diagnose] returned. A diagnostic that fails is named in the message
     * and carried in the timeout (suppressed), never thrown in its place.
     */
    fun fail(head: String, diagnose: () -> String): Nothing {
        var failed: Throwable? = null
        val detail = try {
            diagnose()
        } catch (t: Throwable) {
            if (t is InterruptedException) Thread.currentThread().interrupt()
            failed = t
            "diagnostic not taken: ${Bounded.text(t.toString(), 200)}"
        }
        val timeout = AssertionError("$head; $detail")
        failed?.let(timeout::addSuppressed)
        throw timeout
    }
}

/** Bounded text for diagnostics: every cut says that it is one, and how much it left out. */
internal object Bounded {
    /** [s] at most [max] characters, then a mark naming how many were cut. */
    fun text(s: String, max: Int): String = if (s.length <= max) s else s.take(max) + "…[truncated ${s.length - max} chars]"

    /** The first [limit] of [items], rendered; the rest counted, marked truncated. */
    fun <T> first(items: List<T>, limit: Int, render: (T) -> String = { it.toString() }): String {
        val shown = items.take(limit).joinToString(prefix = "[", postfix = "]", transform = render)
        return if (items.size > limit) "$shown (+${items.size - limit} more, truncated)" else shown
    }

    /** The last [limit] of [items], rendered; the earlier ones counted, marked truncated. */
    fun <T> last(items: List<T>, limit: Int, render: (T) -> String = { it.toString() }): String {
        val shown = items.takeLast(limit).joinToString(prefix = "[", postfix = "]", transform = render)
        return if (items.size > limit) "(${items.size - limit} earlier, truncated) $shown" else shown
    }
}
