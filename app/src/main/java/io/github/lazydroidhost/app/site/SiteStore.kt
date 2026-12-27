package io.github.lazydroidhost.app.site

import java.io.File

/**
 * Where a site's versions are kept: `sites/<id>/<version>/`, with the name of the live one in
 * `sites/<id>/current`. Until a version is live, the welcome page is served.
 */
class SiteStore(filesDir: File, siteId: String = "main") {
    private val home = File(filesDir, "sites/$siteId")
    private val pointer = File(home, "current")
    val welcome = File(filesDir, "welcome")

    /** The live version's name, or null if there is none or its folder is gone. */
    fun currentVersion(): String? =
        runCatching { pointer.readText().trim() }.getOrNull()
            ?.takeIf { VERSION_NAME.matches(it) && File(home, it).resolve("index.html").isFile }

    fun currentRoot(): File = currentVersion()?.let { File(home, it) } ?: welcome

    companion object {
        /** Starts with a letter or digit, so it can't be "..", a hidden folder or a path. */
        private val VERSION_NAME = Regex("[A-Za-z0-9][A-Za-z0-9._+-]*")
    }
}
