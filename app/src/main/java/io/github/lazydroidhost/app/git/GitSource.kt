package io.github.lazydroidhost.app.git

import io.github.lazydroidhost.app.deploy.Fetched
import io.github.lazydroidhost.app.deploy.NotNowException
import io.github.lazydroidhost.app.deploy.RefusedException
import io.github.lazydroidhost.app.deploy.ReleaseSource
import io.github.lazydroidhost.app.deploy.Repo
import io.github.lazydroidhost.app.deploy.SiteAsset
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/** Takes the newest commit of a branch for a release. Its tag is the start of the commit's number, which never means anything else. */
internal class GitSource(private val program: GitProgram, private val server: (String) -> GitServer?, private val secret: (String) -> String?) : ReleaseSource {

    override fun latestTag(repo: Repo): String = ask(repo, "look").commit.take(TAG_LENGTH)

    override fun siteAsset(repo: Repo, tag: String, work: File): SiteAsset {
        val folder = File(work, "git")
        val zip = File(work, "branch.zip")
        folder.deleteRecursively()
        if (!folder.mkdirs()) throw IOException("can't write to the app's storage")
        val answer = try {
            ask(repo, "fetch", folder.path, zip.path)
        } finally {
            folder.deleteRecursively()
        }
        // Somebody was faster. The next check sees that one.
        if (!answer.commit.startsWith(tag)) throw NotNowException("The branch ${repo.git!!.branch} just changed. Check again.")
        if (zip.length() > MAX_ZIP) throw RefusedException("The files of the branch are larger than ${MAX_ZIP / 1_000_000} MB.")
        return SiteAsset(sha256(zip), zip.length(), answer.name, Fetched(zip, answer.version.ifEmpty { null }, answer.signature.ifEmpty { null }))
    }

    // Everything has come with the branch.
    override fun signature(repo: Repo, tag: String): String? = null
    override fun download(repo: Repo, tag: String, name: String, target: File, onProgress: (Long, Long?) -> Unit) = throw IOException("a branch has no files to download")

    private fun ask(repo: Repo, what: String, work: String = "", target: String = ""): GitAnswer {
        val place = repo.git!!
        val from = server(place.server)?.takeIf { it.host == place.host }
            ?: throw NotNowException("The login for ${place.host} isn't on this phone anymore. Enter the repository again under Settings.")
        val secret = if (from.login == GitLogin.NONE) "" else secret(from.id)
            ?: throw NotNowException("The git server \"${from.name}\" needs its login again: on the phone, under Settings.")
        val answer = program.run(from.order(what, secret, repo.path, place.branch, work, target))
        val problem = answer.problem(from) ?: return answer
        if (answer.error == "content") throw RefusedException(answer.detail)
        throw NotNowException(
            when (answer.error) {
                "no-repository" -> "${from.name} has no repository ${repo.path}, or this login isn't allowed to read it."
                "no-branch" -> "${repo.path} has no branch \"${place.branch}\" yet. It has to contain the finished files."
                "login" -> "$problem Look under Settings > Git servers, on the phone."
                else -> problem
            },
        )
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private companion object {
        const val TAG_LENGTH = 10
        const val MAX_ZIP = 500_000_000L
    }
}

internal fun GitServer.order(what: String, secret: String, path: String = "", branch: String = "", work: String = "", target: String = "") = GitOrder(
    what, scheme, host, port, path, branch, user,
    password = if (login == GitLogin.PASSWORD) secret else "", key = if (login == GitLogin.SSH_KEY) secret else "",
    fingerprint = fingerprint.orEmpty(), work = work, target = target,
)

/** What went wrong, for everybody. Null if nothing did. */
internal fun GitAnswer.problem(server: GitServer): String? = when (error) {
    null -> null
    "unknown-server" -> "Nobody has checked yet if this is the right server. Tap Test for \"${server.name}\" under Settings > Git servers, on the phone."
    "changed-server" -> "${server.host} isn't the server from before, or it has a new ${if (server.scheme == "ssh") "key" else "certificate"}. " +
        "Ask who runs it. Then tap Test for \"${server.name}\" under Settings > Git servers, on the phone."
    "login" -> if (server.login == GitLogin.SSH_KEY) "${server.host} doesn't know the SSH key of this phone." else if (server.login == GitLogin.NONE) "${server.host} wants a login." else "${server.host} doesn't accept this user name and password."
    "unreachable" -> if (detail == "no-address") "Can't find ${server.host}. Is this phone online?" else "Can't reach ${server.host}. Is it on, and is this phone online?"
    "key" -> when (detail) {
        "passphrase" -> "This key has a passphrase. Enter it too."
        "wrong-passphrase" -> "The passphrase doesn't fit the key."
        else -> "This isn't a private SSH key."
    }
    else -> "Something went wrong with ${server.host}: $detail"
}
