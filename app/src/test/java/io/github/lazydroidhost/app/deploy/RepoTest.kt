package io.github.lazydroidhost.app.deploy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RepoTest {
    @Test fun `reads names and addresses`() {
        val repo = Repo("LazyDroidHost", "lazy-droid-hosting-demo")
        listOf(
            "LazyDroidHost/lazy-droid-hosting-demo", " LazyDroidHost/lazy-droid-hosting-demo/ ",
            "https://github.com/LazyDroidHost/lazy-droid-hosting-demo", "github.com/LazyDroidHost/lazy-droid-hosting-demo",
            "https://github.com/LazyDroidHost/lazy-droid-hosting-demo.git", "git@github.com:LazyDroidHost/lazy-droid-hosting-demo.git",
            "https://www.github.com/LazyDroidHost/lazy-droid-hosting-demo/releases/tag/v0.1.0?x=1#y",
        ).forEach { assertEquals(it, repo, Repo.parse(it)) }
    }

    @Test fun `refuses everything else`() {
        listOf(
            "", "owner", "owner/", "/repo", "a/b/c", "https://gitlab.com/a/b", "gitlab.com/a/b", "owner/..", "owner/.",
            "../repo", "ow ner/repo", "owner/re po", "owner/repo%2f..", "-owner/repo",
        ).forEach { assertNull(it, Repo.parse(it)) }
    }
}
