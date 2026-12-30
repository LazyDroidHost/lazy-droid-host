package io.github.lazydroidhost.app.git

/** A git server, and maybe a repository on it, in the ways that people copy it from there. */
data class GitAddress(val scheme: String?, val user: String?, val host: String, val port: Int, val path: String) {
    companion object {
        private val URL = Regex("(?:(https?|ssh)://)?(?:([^@/:\\s]+)(?::[^@/\\s]*)?@)?([A-Za-z0-9.-]+)(?::(\\d{1,5}))?(?:/([^?#\\s]*))?(?:[?#].*)?", RegexOption.IGNORE_CASE)
        /** What `git clone` takes for SSH: git@example.com:me/blog.git. */
        private val SCP = Regex("(?:([^@/:\\s]+)@)?([A-Za-z0-9.-]+):([^\\s]*[^\\s\\d][^\\s]*)")

        /**
         * Reads "git.example.com", "https://git.example.com:3000/me/blog.git", "git@git.example.com:me/blog.git" and the like. A password
         * in it is left out. Null if it's nothing of that kind.
         */
        fun parse(text: String): GitAddress? {
            val typed = text.trim()
            if ("://" !in typed) SCP.matchEntire(typed)?.let { found ->
                val (user, host, path) = found.destructured
                if (isHost(host) && !path.first().isDigit()) return GitAddress("ssh", user.ifEmpty { null }, host.lowercase(), 0, clean(path))
            }
            val (scheme, user, host, port, path) = URL.matchEntire(typed)?.destructured ?: return null
            if (!isHost(host) || port.isNotEmpty() && port.toInt() !in 1..65535) return null
            return GitAddress(
                scheme.lowercase().ifEmpty { if (user.isNotEmpty()) "ssh" else null }, user.ifEmpty { null }, host.lowercase(), port.ifEmpty { "0" }.toInt(), clean(path),
            )
        }

        private fun clean(path: String) = path.trim('/').removeSuffix(".git")

        /** With a dot in it, or else it could be the owner in "owner/repo". A home network also has bare names, but not many. */
        fun isHost(text: String) = Regex("[A-Za-z0-9]([A-Za-z0-9-]*[A-Za-z0-9])?(\\.[A-Za-z0-9]([A-Za-z0-9-]*[A-Za-z0-9])?)+").matches(text) && text.length <= 253
    }
}
