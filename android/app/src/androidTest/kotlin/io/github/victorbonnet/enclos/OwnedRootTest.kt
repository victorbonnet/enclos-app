package io.github.victorbonnet.enclos

import android.content.Context
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.util.Random
import java.util.UUID

/**
 * [OwnedRoot] and [IsolatedData]'s folder: a test fixture removes only a
 * folder it made itself, and never one it found there.
 *
 * Everything here happens in one scratch folder the test makes per case, with
 * a random name, in the app's cache folder (by raw path; never made if
 * missing), and removes afterwards: the folders "found there", the sentinels,
 * the links and the folders made all live inside it. No app data, store,
 * model or Activity is involved.
 */
@RunWith(AndroidJUnit4::class)
class OwnedRootTest {
    private val target: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var scratch: OwnedRoot

    @Before
    fun makeScratch() {
        val cache = File(target.dataDir, "cache")
        assertTrue("SETUP: the app's cache folder ${cache.path} is missing; this test makes none", cache.isDirectory)
        scratch = OwnedRoot(File(cache, "owned-root-test-${UUID.randomUUID()}"))
        assertTrue("SETUP: ${scratch.path} is there already", scratch.acquire())
    }

    @After
    fun releaseScratch() {
        if (!::scratch.isInitialized) return
        scratch.release()
        assertFalse("the scratch folder ${scratch.path} is still there", Files.exists(scratch.path.toPath(), LinkOption.NOFOLLOW_LINKS))
    }

    private fun inScratch(name: String) = File(scratch.path, name)

    private fun nonce() = UUID.randomUUID().toString().take(8)

    /** Writes [file] with bytes of a fixed [seed], and returns them. */
    private fun sentinel(file: File, seed: Long): ByteArray =
        ByteArray(4096).also { Random(seed).nextBytes(it) }.also(file::writeBytes)

    /** Everything at and under [dir], links never followed: each entry's kind, a link's target, a file's SHA-256. */
    private fun snapshot(dir: File): Map<String, String> {
        val start = dir.toPath()
        val paths = Files.walk(start).use { it.iterator().asSequence().toList() }
        return paths.associate { path ->
            val kind = when {
                Files.isSymbolicLink(path) -> "link -> ${Files.readSymbolicLink(path)}"
                Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS) -> "folder"
                else -> "file ${AppStores.digest(Files.readAllBytes(path))}"
            }
            start.relativize(path).toString() to kind
        }
    }

    private fun present(file: File) = Files.exists(file.toPath(), LinkOption.NOFOLLOW_LINKS)

    /**
     * The working-count fixture's own teardown of the folder,
     * [IsolatedData.giveBackRoot], the call `Owned.release` makes, run with a
     * step that, like the fixture's, records a failure instead of throwing:
     * the steps it ran, their failures, and its notes.
     */
    private class FixtureTeardown(data: IsolatedData) {
        val steps = mutableListOf<String>()
        val failures = mutableListOf<Throwable>()
        val notes = mutableListOf<String>()

        init {
            data.giveBackRoot({ label, action ->
                steps += label
                runCatching(action).onFailure { failures += it }
            }) { notes += it }
        }
    }

    // ---- found there: refused, kept

    @Test
    fun a_folder_found_there_is_refused_and_kept_byte_for_byte() {
        val path = inScratch("root").apply { assertTrue(mkdir()) }
        val bytes = sentinel(File(path, "sentinel.bin"), 1)
        assertTrue(File(path, "inner").mkdir())
        val innerBytes = sentinel(File(path, "inner/kept.bin"), 2)
        val before = snapshot(scratch.path)

        val root = OwnedRoot(path)
        assertFalse("a folder found there was acquired", root.acquire())
        assertFalse(root.owned)
        assertFalse(root.made)
        root.release()
        root.release()

        assertEquals(before, snapshot(scratch.path))
        assertArrayEquals(bytes, File(path, "sentinel.bin").readBytes())
        assertArrayEquals(innerBytes, File(path, "inner/kept.bin").readBytes())
    }

    @Test
    fun a_file_or_link_found_there_is_refused_and_kept() {
        val file = inScratch("file-root")
        val fileBytes = sentinel(file, 3)
        val pointed = inScratch("pointed").apply { assertTrue(mkdir()) }
        val pointedBytes = sentinel(File(pointed, "sentinel.bin"), 4)
        val link = inScratch("link-root")
        Os.symlink(pointed.path, link.path)
        val dangling = inScratch("dangling-root")
        Os.symlink(inScratch("absent").path, dangling.path)
        val before = snapshot(scratch.path)

        listOf(file, link, dangling).forEach { path ->
            val root = OwnedRoot(path)
            assertFalse("$path was acquired", root.acquire())
            assertFalse(root.owned)
            root.release()
        }

        assertEquals(before, snapshot(scratch.path))
        assertArrayEquals(fileBytes, file.readBytes())
        assertArrayEquals(pointedBytes, File(pointed, "sentinel.bin").readBytes())
        assertFalse("a dangling link's target was made", present(inScratch("absent")))
    }

    @Test
    fun the_isolated_data_refuses_a_root_found_there_and_keeps_it() {
        val data = IsolatedData(target, nonce(), scratch.path)
        assertTrue(data.root.mkdir())
        val bytes = sentinel(File(data.root, "sentinel.bin"), 5)
        val before = snapshot(scratch.path)

        val refused = assertThrows(AssertionError::class.java) { data.makeRoot() }
        assertTrue("not a refusal: ${refused.message}", refused.message.orEmpty().startsWith("REFUSED"))
        assertFalse(data.ownsRoot)
        assertFalse(data.madeRoot)
        // No storage in a folder the run found there: nothing is made in it.
        assertThrows(UnsupportedOperationException::class.java) { data.dataDir }
        assertThrows(UnsupportedOperationException::class.java) { data.cacheDir }
        assertThrows(UnsupportedOperationException::class.java) { data.filesDir }
        assertThrows(UnsupportedOperationException::class.java) { data.getDatabasePath(IsolatedData.STORE_DATABASE) }
        data.releaseRoot()
        data.releaseRoot()
        // The fixture's own teardown (Owned.release's call): no step, nothing removed, a note only.
        val teardown = FixtureTeardown(data)
        assertEquals("the fixture's teardown ran a step on a folder found there", emptyList<String>(), teardown.steps)
        assertEquals(emptyList<Throwable>(), teardown.failures)
        assertEquals(1, teardown.notes.size)
        assertTrue(teardown.notes.single(), teardown.notes.single().contains("not made by this run, left untouched"))

        assertEquals(before, snapshot(scratch.path))
        assertArrayEquals(bytes, File(data.root, "sentinel.bin").readBytes())
    }

    // ---- made by the run: removed, links not followed

    @Test
    fun an_owned_root_is_removed_without_following_its_links() {
        val outside = inScratch("outside").apply { assertTrue(mkdir()) }
        val outsideBytes = sentinel(File(outside, "sentinel.bin"), 6)
        val outsideFile = inScratch("outside.bin")
        val outsideFileBytes = sentinel(outsideFile, 7)
        val root = OwnedRoot(inScratch("root"))
        assertTrue(root.acquire())
        assertTrue(root.owned)
        assertTrue(root.made)
        assertTrue(File(root.path, "a/b/c").mkdirs())
        sentinel(File(root.path, "a/b/c/deep.bin"), 8)
        sentinel(File(root.path, "top.bin"), 9)
        Os.symlink(outside.path, File(root.path, "a/to-outside-folder").path)
        Os.symlink(outsideFile.path, File(root.path, "to-outside-file").path)
        val outsideBefore = snapshot(outside)

        root.release()

        assertFalse("${root.path} is still there", present(root.path))
        assertFalse(root.owned)
        assertTrue(root.made)
        assertEquals(outsideBefore, snapshot(outside))
        assertArrayEquals(outsideBytes, File(outside, "sentinel.bin").readBytes())
        assertArrayEquals(outsideFileBytes, outsideFile.readBytes())
    }

    @Test
    fun the_isolated_data_removes_the_root_it_made_with_its_database() {
        val besideBytes = sentinel(inScratch("beside.bin"), 10)
        val data = IsolatedData(target, nonce(), scratch.path)
        data.makeRoot()
        assertTrue(data.ownsRoot)
        sentinel(File(data.cacheDir, "cached.bin"), 11)
        sentinel(File(data.filesDir, "file.bin"), 12)
        val db = data.openOrCreateDatabase(IsolatedData.STORE_DATABASE, Context.MODE_PRIVATE, null)
        try {
            db.execSQL("CREATE TABLE t (x INTEGER)")
            db.execSQL("INSERT INTO t VALUES (1)")
        } finally {
            db.close()
        }
        assertTrue(data.expectedDatabase.isFile)

        data.releaseRoot()

        assertFalse("${data.root} is still there", present(data.root))
        assertTrue(data.databaseFiles(data.expectedDatabase).none { present(it) })
        assertFalse(data.ownsRoot)
        assertTrue(data.madeRoot)
        // A late storage call does not make the folder again.
        assertThrows(UnsupportedOperationException::class.java) { data.cacheDir }
        assertFalse(present(data.root))
        assertArrayEquals(besideBytes, inScratch("beside.bin").readBytes())
    }

    // ---- partial acquisition and failures

    @Test
    fun a_failure_while_acquiring_removes_only_the_empty_folder_just_made() {
        val besideBytes = sentinel(inScratch("beside.bin"), 13)
        val path = inScratch("root")
        val root = OwnedRoot(path) { throw IOException("simulated failure reading the folder just made") }

        val thrown = assertThrows(IOException::class.java) { root.acquire() }

        assertEquals("simulated failure reading the folder just made", thrown.message)
        assertFalse("the folder just made is still there", present(path))
        assertFalse(root.owned)
        assertFalse(root.made)
        root.release()
        assertFalse(present(path))
        assertArrayEquals(besideBytes, inScratch("beside.bin").readBytes())
    }

    @Test
    fun a_run_that_fails_after_making_its_root_still_gives_it_back() {
        val data = IsolatedData(target, nonce(), scratch.path)
        val failure = runCatching {
            data.makeRoot()
            sentinel(File(data.filesDir, "partial.bin"), 14)
            data.getDatabasePath(IsolatedData.STORE_DATABASE)
            throw IllegalStateException("simulated failure partway through setup")
        }.exceptionOrNull()
        // The fixture's own teardown (Owned.release's call), whatever failed before.
        val teardown = FixtureTeardown(data)

        assertEquals("simulated failure partway through setup", failure?.message)
        assertEquals(1, teardown.steps.size)
        assertEquals(emptyList<Throwable>(), teardown.failures)
        assertEquals(emptyList<String>(), teardown.notes)
        assertFalse("${data.root} is still there", present(data.root))
        assertFalse(data.ownsRoot)
        // Given back once: the teardown again only notes it.
        val again = FixtureTeardown(data)
        assertEquals(emptyList<String>(), again.steps)
        assertTrue(again.notes.single(), again.notes.single().contains("already given back"))
    }

    @Test
    fun a_failed_lookup_keeps_the_root_held_and_a_retry_removes_it() {
        val path = inScratch("root")
        var lookupFails = false
        val root = OwnedRoot(path) {
            if (lookupFails) throw ErrnoException("lstat", OsConstants.EIO)
            OwnedRoot.identityOf(it)
        }
        assertTrue(root.acquire())
        val bytes = sentinel(File(path, "inside.bin"), 20)

        lookupFails = true
        val thrown = assertThrows(IllegalStateException::class.java) { root.release() }

        assertEquals(OsConstants.EIO, (thrown.cause as ErrnoException).errno)
        assertTrue("the record was dropped on a failed lookup", root.owned)
        assertTrue(path.isDirectory)
        assertArrayEquals(bytes, File(path, "inside.bin").readBytes())

        lookupFails = false
        root.release()

        assertFalse("${root.path} is still there after the retry", present(path))
        assertFalse(root.owned)
        assertTrue(root.made)
    }

    @Test
    fun a_root_gone_from_its_path_is_given_up_and_nothing_else_is_touched() {
        val path = inScratch("root")
        val root = OwnedRoot(path)
        assertTrue(root.acquire())
        val moved = inScratch("moved")
        assertTrue(path.renameTo(moved))
        val bytes = sentinel(File(moved, "sentinel.bin"), 21)
        val before = snapshot(scratch.path)

        // Nothing at the path (lstat: ENOENT): the record is dropped, the folder moved away is not followed.
        root.release()

        assertFalse(root.owned)
        assertFalse(present(path))
        assertEquals(before, snapshot(scratch.path))
        assertArrayEquals(bytes, File(moved, "sentinel.bin").readBytes())
    }

    @Test
    fun a_root_replaced_by_another_folder_is_not_removed() {
        val path = inScratch("root")
        val root = OwnedRoot(path)
        assertTrue(root.acquire())
        // Moved away (its inode stays in use, so the new folder cannot reuse it), another folder put in its place.
        assertTrue(path.renameTo(inScratch("moved")))
        assertTrue(path.mkdir())
        val bytes = sentinel(File(path, "sentinel.bin"), 15)
        val before = snapshot(scratch.path)

        assertThrows(IllegalStateException::class.java) { root.release() }

        assertTrue("the record was dropped on a refused release", root.owned)
        assertEquals(before, snapshot(scratch.path))
        assertArrayEquals(bytes, File(path, "sentinel.bin").readBytes())
    }

    @Test
    fun a_root_replaced_by_a_link_is_not_followed_or_removed() {
        val path = inScratch("root")
        val root = OwnedRoot(path)
        assertTrue(root.acquire())
        val pointed = inScratch("pointed").apply { assertTrue(mkdir()) }
        val bytes = sentinel(File(pointed, "sentinel.bin"), 16)
        assertTrue(path.renameTo(inScratch("moved")))
        Os.symlink(pointed.path, path.path)
        val before = snapshot(scratch.path)

        assertThrows(IllegalStateException::class.java) { root.release() }

        assertEquals(before, snapshot(scratch.path))
        assertArrayEquals(bytes, File(pointed, "sentinel.bin").readBytes())
    }

    @Test
    fun holds_path_only_while_the_path_names_the_folder_made() {
        val path = inScratch("root")
        val root = OwnedRoot(path)
        assertFalse("held before acquiring", root.holdsPath())
        assertTrue(root.acquire())
        assertTrue(root.holdsPath())
        val pointed = inScratch("pointed").apply { assertTrue(mkdir()) }
        val moved = inScratch("moved")
        try {
            assertTrue(path.renameTo(moved))
            assertFalse("held with nothing at the path", root.holdsPath())
            Os.symlink(pointed.path, path.path)
            assertFalse("held through a link to a folder", root.holdsPath())
            Files.delete(path.toPath())
            assertTrue(path.mkdir())
            assertFalse("held with another folder at the path", root.holdsPath())
            assertTrue(path.delete())
        } finally {
            if (Files.isSymbolicLink(path.toPath())) Files.delete(path.toPath())
            if (present(moved) && !present(path)) assertTrue(moved.renameTo(path))
        }
        assertTrue("not held once moved back", root.holdsPath())
        root.release()
        assertFalse("held after release", root.holdsPath())
    }

    @Test
    fun the_isolated_data_refuses_storage_once_its_root_is_moved_or_replaced_by_a_link() {
        val data = IsolatedData(target, nonce(), scratch.path)
        data.makeRoot()
        // Held and intact: storage is given, under the root.
        assertEquals(File(data.root, "cache"), data.cacheDir)
        val pointed = inScratch("pointed").apply { assertTrue(mkdir()) }
        val bytes = sentinel(File(pointed, "sentinel.bin"), 19)
        val moved = inScratch("moved")
        try {
            // Moved aside: nothing at the root's path.
            assertTrue(data.root.renameTo(moved))
            assertGettersRefused(data)
            assertFalse("a getter made the root again", present(data.root))

            // A link to an outside folder put in its place.
            Os.symlink(pointed.path, data.root.path)
            val before = snapshot(scratch.path)
            val pointedBefore = snapshot(pointed)
            assertGettersRefused(data)
            assertTrue("the record was dropped", data.ownsRoot)
            assertEquals(before, snapshot(scratch.path))
            assertEquals(pointedBefore, snapshot(pointed))
            assertArrayEquals(bytes, File(pointed, "sentinel.bin").readBytes())
        } finally {
            // Only this test's paths: the link (as a link), then the moved folder back, then released.
            if (Files.isSymbolicLink(data.root.toPath())) Files.delete(data.root.toPath())
            if (present(moved) && !present(data.root)) assertTrue(moved.renameTo(data.root))
        }
        data.releaseRoot()
        assertFalse("${data.root} is still there", present(data.root))
        assertArrayEquals(bytes, File(pointed, "sentinel.bin").readBytes())
    }

    private fun assertGettersRefused(data: IsolatedData) {
        assertThrows(UnsupportedOperationException::class.java) { data.dataDir }
        assertThrows(UnsupportedOperationException::class.java) { data.cacheDir }
        assertThrows(UnsupportedOperationException::class.java) { data.filesDir }
        assertThrows(UnsupportedOperationException::class.java) { data.getDatabasePath(IsolatedData.STORE_DATABASE) }
    }

    // ---- retry and idempotence

    @Test
    fun a_release_that_fails_partway_can_be_retried_and_releasing_again_does_nothing() {
        val path = inScratch("root")
        val root = OwnedRoot(path)
        assertTrue(root.acquire())
        val locked = File(path, "locked").apply { assertTrue(mkdir()) }
        sentinel(File(locked, "inside.bin"), 17)
        Os.chmod(locked.path, "500".toInt(8))
        try {
            assumeFalse("SETUP: folder permissions are not enforced for this process", locked.canWrite())
            assertThrows(IOException::class.java) { root.release() }
            assertTrue("the record was dropped on a failed release", root.owned)
            assertTrue(path.isDirectory)
        } finally {
            Os.chmod(locked.path, "700".toInt(8))
        }

        root.release()
        assertFalse("${root.path} is still there after the retry", present(path))
        assertFalse(root.owned)

        // Releasing again does nothing, even with a folder not this run's at the same path.
        root.release()
        assertTrue(path.mkdir())
        val bytes = sentinel(File(path, "sentinel.bin"), 18)
        root.release()
        assertArrayEquals(bytes, File(path, "sentinel.bin").readBytes())
    }
}
