package io.github.victorbonnet.enclos

/** What Settings says a build was made from: [commit] ([BuildConfig.COMMIT]), shortened, or that no commit is known. */
internal fun builtFrom(commit: String): String = if (commit.isEmpty()) "local build" else "commit ${commit.take(12)}"
