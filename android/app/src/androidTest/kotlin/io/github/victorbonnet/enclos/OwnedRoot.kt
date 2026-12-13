package io.github.victorbonnet.enclos

import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import java.io.File
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes

/**
 * A folder a test run makes for itself: the only folder its teardown removes.
 *
 * [acquire] makes [path] with a single `mkdir`, which succeeds only when
 * nothing is there: a folder, file or link found at [path] is refused, never
 * owned and never touched, and the parent is never made. The folder made is
 * recorded by its device and inode, read without following links.
 *
 * [release] removes the folder only while this run holds it and [path] is
 * still that same folder (not a link, not another folder put in its place);
 * otherwise it removes nothing and fails. Inside it, a link is removed as a
 * link: what it points at is kept. A release that fails partway keeps the
 * record, so a later release can finish; one that succeeds drops it, so
 * releasing again does nothing, even when something new is at [path]. Only a
 * lookup that finds nothing at [path] (`ENOENT`) counts as already gone and
 * drops the record; a lookup that fails otherwise keeps it, and fails.
 */
internal class OwnedRoot(
    val path: File,
    private val identify: (File) -> Identity = { identityOf(it) },
) {
    data class Identity(val device: Long, val inode: Long)

    @Volatile private var held: Identity? = null

    /** This run holds the folder: made by it, not yet released. */
    val owned: Boolean get() = held != null

    /** This run made the folder at some point (held now, or released since). */
    @Volatile var made: Boolean = false
        private set

    /**
     * Makes [path], true when this call made it. False, with nothing owned
     * and nothing changed, when anything was there already. If recording the
     * folder just made fails, that folder (empty: nothing was given it) is
     * removed, never recursively, and the failure thrown.
     */
    @Synchronized
    fun acquire(): Boolean {
        check(held == null && !made) { "$path: acquired once already by this run" }
        if (!path.mkdir()) return false
        held = try {
            identify(path)
        } catch (t: Throwable) {
            if (!path.delete()) t.addSuppressed(IOException("$path, made by this run a moment ago, not removed"))
            throw t
        }
        made = true
        return true
    }

    /**
     * This run holds the folder and [path] names it now: the same device and
     * inode as recorded, read without following a link. False when nothing is
     * held, or [path] is missing, a link (even to a folder), a file or another
     * folder. A check, not a lock: what is at [path] can still change after it.
     */
    fun holdsPath(): Boolean {
        val identity = held ?: return false
        val now = try {
            identify(path)
        } catch (e: Exception) {
            return false
        }
        return now == identity
    }

    /**
     * Removes the folder this run made, as described on [OwnedRoot]; nothing
     * when it holds none. [path] is looked up with [identify] (`lstat` by
     * default): only `ENOENT` means it is gone, and drops the record; any
     * other failure to read its status keeps the record and fails, so a later
     * release can retry.
     */
    @Synchronized
    fun release() {
        val identity = held ?: return
        val now = try {
            identify(path)
        } catch (e: ErrnoException) {
            if (e.errno == OsConstants.ENOENT) {
                held = null
                return
            }
            throw IllegalStateException("$path: its status could not be read (errno ${e.errno}): kept, still held for a retry", e)
        } catch (t: Throwable) {
            throw IllegalStateException("$path is no longer the folder this run made, or its status could not be read: kept, still held", t)
        }
        check(now == identity) { "$path is another folder than the one this run made: kept" }
        removeTree(path.toPath())
        held = null
    }

    companion object {
        /** The folder at [file]'s device and inode, read without following a link; a link or a file is refused. */
        fun identityOf(file: File): Identity {
            val stat = Os.lstat(file.path)
            check(OsConstants.S_ISDIR(stat.st_mode)) { "$file is not a folder (a link or a file)" }
            return Identity(stat.st_dev, stat.st_ino)
        }

        /** Deletes [root] and what it holds, bottom up; links are deleted as links, never followed. */
        private fun removeTree(root: Path) {
            Files.walkFileTree(root, object : SimpleFileVisitor<Path>() {
                override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                    Files.delete(file)
                    return FileVisitResult.CONTINUE
                }

                override fun postVisitDirectory(dir: Path, exc: IOException?): FileVisitResult {
                    if (exc != null) throw exc
                    Files.delete(dir)
                    return FileVisitResult.CONTINUE
                }
            })
        }
    }
}
