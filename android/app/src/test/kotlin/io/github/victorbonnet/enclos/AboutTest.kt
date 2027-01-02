package io.github.victorbonnet.enclos

import org.junit.Assert.assertEquals
import org.junit.Test

class AboutTest {
    @Test fun a_build_names_its_commit_or_says_it_is_local() {
        assertEquals("commit 0123456789ab", builtFrom("0123456789abcdef0123456789abcdef01234567"))
        assertEquals("local build", builtFrom(""))
    }
}
