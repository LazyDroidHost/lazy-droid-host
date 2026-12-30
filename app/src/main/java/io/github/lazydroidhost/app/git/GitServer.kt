package io.github.lazydroidhost.app.git

import kotlinx.serialization.Serializable

/** How the phone logs in to a git server. [id] is its name in the API. */
enum class GitLogin(val id: String, val title: String) {
    SSH_KEY("ssh-key", "SSH key"),
    PASSWORD("password", "Password or token"),
    NONE("none", "No login"),
}

/**
 * A git server that websites can come from. Several of them can use the same one, and there can be several for the same [host], with
 * different logins. The password or private key is apart from it, in [GitSecrets], so this can be shown and saved in a backup.
 */
@Serializable
data class GitServer(
    val id: String,
    val name: String,
    /** ssh, https or http. */
    val scheme: String,
    /** Never changes: it's in the name of each repository, and that of a web app's data. */
    val host: String,
    /** 0 is the usual one. */
    val port: Int = 0,
    val user: String = "",
    val login: GitLogin = GitLogin.NONE,
    /** What the git server needs to know, if the login is an SSH key. */
    val publicKey: String? = null,
    /** Of the server's key or certificate, once the user has compared it. Null if everybody trusts that one. */
    val fingerprint: String? = null,
) {
    val address get() = "$scheme://" + (if (scheme == "ssh") "$user@" else "") + host + if (port == 0) "" else ":$port"

    /** Why this can't be one, for example in a backup from who knows where. */
    val isValid get() = GitAddress.isHost(host) && port in 0..65535 && name.isNotBlank() && name.length <= 100 && when (login) {
        GitLogin.SSH_KEY -> scheme == "ssh" && user.isNotEmpty()
        else -> scheme == "https" || scheme == "http"
    }
}
