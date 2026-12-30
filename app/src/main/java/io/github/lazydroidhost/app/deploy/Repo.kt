package io.github.lazydroidhost.app.deploy

import kotlinx.serialization.Serializable

/**
 * A repository. On GitHub, its files come from releases. With [git], they come from a branch, and [owner] can have several parts, as
 * the groups on GitLab do, or none.
 */
@Serializable
data class Repo(val owner: String, val name: String, val git: GitPlace? = null) {
    /** How its own server calls it. */
    val path get() = if (owner.isEmpty()) name else "$owner/$name"

    /** Tells it apart from all others. The branch isn't in it: a web app keeps its data when it comes from another one. */
    override fun toString() = if (git == null) path else "${git.host}/$path"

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
            return Repo(parts[0], name).takeIf { OWNER.matches(it.owner) && isName(name) }
        }

        /** Reads the path of a repository on a git server. Null if it can't be one. */
        fun parse(path: String, git: GitPlace): Repo? {
            val parts = path.trim().trim('/').removeSuffix(".git").split('/')
            // It becomes the name of a folder.
            if (path.length > 150 || !parts.all(::isName) || !GitPlace.isBranch(git.branch)) return null
            return Repo(parts.dropLast(1).joinToString("/"), parts.last(), git)
        }

        private fun isName(text: String) = NAME.matches(text) && text.any { it != '.' }
    }
}

/** Where to find a repository that isn't on GitHub, or not public. */
@Serializable
data class GitPlace(
    /** The ID of its server in the settings, which knows the login. */
    val server: String,
    val host: String,
    /** The one with the finished files. */
    val branch: String = BRANCH,
) {
    companion object {
        /** What the guide calls it, so most people never have to type it. */
        const val BRANCH = "ldh"

        /** Git has more rules. What breaks those is just not found. */
        fun isBranch(text: String) = Regex("[A-Za-z0-9_][A-Za-z0-9._/+#@-]{0,99}").matches(text) && ".." !in text
    }
}
