package io.github.lazydroidhost.app.git

import io.github.lazydroidhost.app.HostSettings
import io.github.lazydroidhost.app.tls.Certificates
import java.io.IOException
import java.util.UUID

/** A key for SSH. [public] is what the git server gets to know. */
class GitKey(val private: String, val public: String)

/** What a test of a git server has found out. */
sealed interface GitCheck {
    /** It answers, it's the right one, and with SSH, it also knows our key. */
    data object Good : GitCheck
    /** Somebody has to compare this first. With [changed], it was another one before. */
    data class Compare(val fingerprint: String, val changed: Boolean) : GitCheck
    /** It's there, but doesn't know our key yet. */
    data class UnknownKey(val problem: String) : GitCheck
    data class Failed(val problem: String) : GitCheck
}

/** The git servers in the settings, with their logins. Everything here blocks, some of it until a server has answered. */
class GitServers internal constructor(
    private val change: ((HostSettings) -> HostSettings) -> Unit,
    private val secrets: GitSecrets,
    private val program: GitProgram,
    /** Says on the git server where a key is from. */
    private val phone: String,
) {
    /** The IDs of those whose password or key is on this phone. */
    val known get() = secrets.known

    fun newKey(): GitKey = key(GitOrder("key", comment = phone))

    /** Takes a key that somebody has already. Throws [IllegalArgumentException] if it can't be used. */
    fun readKey(text: String, passphrase: String): GitKey = key(GitOrder("import", key = text, passphrase = passphrase, comment = phone))

    private fun key(order: GitOrder): GitKey {
        val answer = program.run(order)
        answer.problem(GitServer("", "", "ssh", ""))?.let { throw IllegalArgumentException(it) }
        return GitKey(answer.private, answer.public)
    }

    /** Asks [server], which may not be saved yet, with its [secret]. */
    fun check(server: GitServer, secret: String): GitCheck {
        val answer = try {
            program.run(server.order("check", secret))
        } catch (e: IOException) {
            return GitCheck.Failed("Couldn't ask ${server.host}: ${e.message}")
        }
        val problem = answer.problem(server) ?: return GitCheck.Good
        return when (answer.error) {
            "unknown-server", "changed-server" -> GitCheck.Compare(answer.fingerprint, changed = answer.error == "changed-server")
            "login" -> GitCheck.UnknownKey(problem)
            else -> GitCheck.Failed(problem)
        }
    }

    /** The same for one that is saved. */
    fun check(server: GitServer): GitCheck =
        if (server.login != GitLogin.NONE && secrets[server.id] == null) GitCheck.Failed("Its login isn't on this phone. Enter it again.") else check(server, secrets[server.id].orEmpty())

    /** Keeps a new one, and returns its ID. Fails if Android can't encrypt. */
    fun add(server: GitServer, secret: String): String {
        val id = UUID.randomUUID().toString().take(8)
        // First the secret, so nobody finds the server without it.
        secrets.save(id, secret.ifEmpty { null })
        change { all -> all.copy(gitServers = all.gitServers + server.copy(id = id, name = Certificates.freeName(server.name, all.gitServers.map { it.name }))) }
        return id
    }

    /** Puts another login in the place of the one before, for everything that uses it. The host and the name stay. */
    fun replace(server: GitServer, secret: String) {
        secrets.save(server.id, secret.ifEmpty { null })
        edit(server.id) { server.copy(name = it.name, host = it.host) }
    }

    /** After the user has compared the [fingerprint]. */
    fun trust(id: String, fingerprint: String) = edit(id) { it.copy(fingerprint = fingerprint) }

    fun rename(id: String, name: String) = change { all ->
        val free = Certificates.freeName(name, all.gitServers.filter { it.id != id }.map { it.name })
        all.copy(gitServers = all.gitServers.map { if (it.id == id) it.copy(name = free) else it })
    }

    fun remove(id: String) {
        change { all -> all.copy(gitServers = all.gitServers.filter { it.id != id }) }
        secrets.save(id, null)
    }

    private fun edit(id: String, with: (GitServer) -> GitServer) = change { all -> all.copy(gitServers = all.gitServers.map { if (it.id == id) with(it) else it }) }
}
