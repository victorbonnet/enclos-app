---
status: proposed
---

# Downloads are written through MediaStore, never overwriting

## Context

Agents send files such as build APKs that a person wants in the phone's shared Downloads folder so the system installer or a file manager can open them. The app's `minSdk` is 28 (Android 9), while `MediaStore.Downloads` was added in API 29 (Android 10). Writing to Downloads on API 28 would require `WRITE_EXTERNAL_STORAGE`, a broad runtime permission for one OS version.

## Decision

Every Download action in the app goes through one write path (`Downloads.kt`) backed by `MediaStore.Downloads` on API 29 and later, with no storage permission in the manifest. On API 28, Download is not offered (absent, not disabled); Share and Open stay unchanged. Each write inserts a row with `IS_PENDING = 1`, streams the cached bytes unchanged, and clears `IS_PENDING = 0` only on completion; any failure or cancellation before the file is published deletes the pending row. If the final publish returns false, the app checks the row's state: a row reported published is reported Saved; a still-pending row is removed and reported as a failure; and a gone or unanswerable row is left alone (deleting it could remove a file that was in fact published) and reported Unconfirmed, even if a same-name file is visible. If the final publish instead ends with an exception or cancellation, a row reported published is Saved and a still-pending row is removed, while a gone or unanswerable row with no visible same-name file is left alone as Unconfirmed. If a same-name file is visible, a narrow residual remains: the app can still report Saved although that file may be unrelated (reproduced only in a synthetic fake-store interleaving, with no device observation, and tracked in [#134](https://github.com/victorbonnet/enclos-app/issues/134)). The file is written under the sanitised ASCII cache name (`Attachments.fileName`), never overwriting an existing file in Downloads (taking the first free `name (n).ext` when the name is already taken). A page's Download asks first, in the HTML artefact reader and on the page's file card, with the same warning Share shows, because the saved page may run the scripts it holds in whatever app opens it later.

## Reason

A single `MediaStore.Downloads` write path avoids requesting broad external-storage permissions, keeps partial or failed writes hidden until complete, prevents clobbering existing files in Downloads, and reuses the existing ASCII name sanitiser so filenames never contain path separators or bidirectional overrides.

## Lifetime

A saved file belongs to the phone's Downloads, not to the app. Delete, Forget this host, Forget a removed agent and Clear cache delete only what the app kept, so a saved file stays, readable by other apps with access to Downloads, until the person deletes it. The app never deletes or replaces a file it handed on; saving the same attachment again writes a numbered second copy.

## Known limits

- The 80-character cap applies to the sanitised name. A clash suffix (`name (12).ext`) is added after it, so a saved name can be a few characters past that cap, still far below the platform's 255-byte limit and with the extension in view.
- Names are compared case-sensitively against this app's own rows. A case-only clash (`Report.pdf` vs `report.pdf`), or a file another app owns, relies on MediaStore and the filesystem's own handling; the API 37 probe saw the platform number the file rather than overwrite it.
- `DownloadStore.exists` is called only with a name produced by `Downloads.savedName` or `Downloads.freeName`; it does not re-sanitise its argument.
- `saveToDownloads(store, ...)` copies whatever `File` the caller passes. Every current call site passes the cached file of the attachment from `FileState.Ready`; the function does not enforce that itself.
