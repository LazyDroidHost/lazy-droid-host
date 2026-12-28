package io.github.lazydroidhost.app.deploy

import kotlinx.serialization.Serializable

/** A GitHub repository. */
@Serializable
data class Repo(val owner: String, val name: String) {
    override fun toString() = "$owner/$name"

    companion object {
        private val OWNER = Regex("[A-Za-z0-9][A-Za-z0-9-]{0,38}")
        private val NAME = Regex("[A-Za-z0-9._-]{1,100}")
        private val PREFIX = Regex("^(https?://)?(www\\.)?github\\.com/|^git@github\\.com:", RegexOption.IGNORE_CASE)

        /** Reads "owner/repo", or any address of the repository on github.com. Null if it's neither. */
        fun parse(text: String): Repo? {
            val typed = text.trim()
            val path = typed.replace(PREFIX, "")
            val parts = path.substringBefore('?').substringBefore('#').trim('/').split('/')
            // An address may go deeper, such as to the releases page. A bare name may not.
            if (parts.size < 2 || (parts.size > 2 && path == typed)) return null
            val name = parts[1].removeSuffix(".git")
            return Repo(parts[0], name).takeIf { OWNER.matches(it.owner) && NAME.matches(name) && name.any { c -> c != '.' } }
        }
    }
}
