package io.github.victorbonnet.enclos

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/** Export verified bytes through a new Downloads entry owned by this app. */
@RequiresApi(Build.VERSION_CODES.Q)
internal suspend fun saveArtefactToDownloads(context: Context, source: File, mime: String): String? =
    withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, source.name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: throw IOException("Downloads could not be opened.")
        var published = false
        try {
            val output = resolver.openOutputStream(uri)
                ?: throw IOException("The download could not be opened for writing.")
            output.use { target ->
                source.inputStream().use { input -> input.copyTo(target) }
            }
            ensureActive()
            values.clear()
            values.put(MediaStore.MediaColumns.IS_PENDING, 0)
            if (resolver.update(uri, values, null, null) != 1) {
                throw IOException("The download could not be published.")
            }
            published = true
            // The provider can pick a collision-free name at publication.
            val nameColumn = MediaStore.MediaColumns.DISPLAY_NAME
            runCatching {
                resolver.query(uri, arrayOf(nameColumn), null, null, null)?.use {
                    if (it.moveToFirst()) it.getString(0) else null
                }
            }.getOrNull()
        } finally {
            if (!published) resolver.delete(uri, null, null)
        }
    }

internal fun savedToDownloads(name: String?) =
    if (name == null) "File saved to Downloads." else "Saved $name to Downloads."
