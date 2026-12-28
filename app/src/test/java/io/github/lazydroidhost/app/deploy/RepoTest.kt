package io.github.lazydroidhost.app.deploy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RepoTest {
    @Test fun `reads names and addresses`() {
        val repo = Repo("LazyDroidHost", "demo-static-generic")
        listOf(
            "LazyDroidHost/demo-static-generic", " LazyDroidHost/demo-static-generic/ ",
            "https://github.com/LazyDroidHost/demo-static-generic", "github.com/LazyDroidHost/demo-static-generic",
            "https://github.com/LazyDroidHost/demo-static-generic.git", "git@github.com:LazyDroidHost/demo-static-generic.git",
            "https://www.github.com/LazyDroidHost/demo-static-generic/releases/tag/v0.1.0?x=1#y",
        ).forEach { assertEquals(it, repo, Repo.parse(it)) }
    }

    @Test fun `refuses everything else`() {
        listOf(
            "", "owner", "owner/", "/repo", "a/b/c", "https://gitlab.com/a/b", "gitlab.com/a/b", "owner/..", "owner/.",
            "../repo", "ow ner/repo", "owner/re po", "owner/repo%2f..", "-owner/repo",
        ).forEach { assertNull(it, Repo.parse(it)) }
    }
}
