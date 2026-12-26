package io.github.victorbonnet.enclos

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Changes to the paired hosts from several threads, each with a [Hosts] of its own, on Robolectric's preferences. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class HostsLockTest {
    @Test fun changes_made_at_once_from_several_threads_are_all_kept() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        Hosts(context).add(fixtureHost("gone"))
        val threads = 4
        val pool = Executors.newFixedThreadPool(threads)
        try {
            val start = CountDownLatch(1)
            val done = (0 until threads).map { t ->
                pool.submit(Callable {
                    val hosts = Hosts(context)
                    start.await()
                    repeat(25) { hosts.add(fixtureHost("h-$t-$it")) }
                    hosts.remove("gone")
                })
            }
            start.countDown()
            done.forEach { it.get(30, TimeUnit.SECONDS) }
        } finally {
            pool.shutdownNow()
        }
        val expected = (0 until threads).flatMap { t -> (0 until 25).map { "h-$t-$it" } }.toSet()
        assertEquals(expected, Hosts(context).all().map { it.name }.toSet())
    }
}
