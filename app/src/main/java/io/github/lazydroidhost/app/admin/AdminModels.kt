package io.github.lazydroidhost.app.admin

import io.github.lazydroidhost.app.stats.UsageJson
import kotlinx.serialization.Serializable

// What the API answers. Documented in docs/API.md: programs of other people read this, so fields are only added.

@Serializable
data class StatusJson(
    /** The phone's clock, to tell how old the times below are. All times are in milliseconds since 1970. */
    val time: Long,
    /** Whether the websites are on. While they're asleep, only this API and its page are there. */
    val awake: Boolean,
    val app: AppJson,
    val phone: PhoneJson,
    val connection: ConnectionJson,
    val domain: DomainJson,
    val settings: SettingsJson,
    val sites: List<SiteJson>,
    val problems: List<ProblemJson>,
    /** The apps in which web apps run, as far as they are on the phone. */
    val runners: List<RunnerJson>,
    val runnerUpdates: RunnerUpdatesJson,
    /** For HTTPS on the local network. Only the phone itself can add or change them. */
    val certificates: List<CertificateJson>,
    /** Where websites can come from, next to GitHub's releases. Only the phone itself can add or change them. */
    val gitServers: List<GitServerJson>,
    /** What the app needs right now. Null if the phone doesn't say. */
    val usage: UsageJson?,
)

@Serializable
data class AppJson(val version: String, val update: AppUpdateJson)

@Serializable
data class AppUpdateJson(
    val available: String?,
    /** Whether it can be installed without anybody at the phone. */
    val alone: Boolean,
    /** idle, checking, downloading or installing */
    val activity: String,
    val percent: Int?,
    val problem: String?,
    val checkedAt: Long?,
)

@Serializable
data class PhoneJson(
    val model: String,
    val android: String,
    val batteryPercent: Int?,
    val charging: Boolean?,
    val batteryCelsius: Double?,
    val freeBytes: Long,
)

/** How this request got here, and what it may do. */
@Serializable
data class ConnectionJson(
    /** Through the tunnel, so from anywhere on the internet. */
    val cloudflare: Boolean,
    /** With Cloudflare Access in front, which lets only certain people through. */
    val access: Boolean,
    /** With the read-only key, which can't change anything. */
    val readOnly: Boolean = false,
)

@Serializable
data class DomainJson(
    /** off, connecting, connected or problem */
    val state: String,
    val problem: String?,
    val routes: List<RouteJson>,
)

@Serializable
data class RouteJson(val address: String, val service: String, val site: String?)

@Serializable
data class SettingsJson(
    val startWithPhone: Boolean,
    val appUpdates: String,
    val ownDomain: Boolean,
    val hasTunnelToken: Boolean,
    /** Whether visits and the use of the phone are counted. */
    val statistics: Boolean,
    /** How many days the log of the app goes back. */
    val appLogDays: Int,
    /** The same for the logs of the websites. 0 if there are none. */
    val siteLogDays: Int,
)

@Serializable
data class SiteJson(
    /** Never changes. */
    val id: String,
    /** [displayName], or else the name of the repository. */
    val name: String,
    /** What the user calls it. Null if nobody has given it a name. */
    val displayName: String?,
    /** Its place among all websites, from 1. */
    val position: Int,
    /** "owner/repo" on GitHub, or with the name of its git server in front. */
    val repo: String?,
    /** The ID of its git server. Null if it comes from GitHub's releases. */
    val gitServer: String?,
    /** The branch that it comes from. Null for GitHub's releases. */
    val branch: String?,
    /** The new name of the repository, if somebody has renamed it on GitHub. */
    val movedTo: String?,
    /** The repositories that were here before, in small letters, and whose web apps still have data of their own on the phone. */
    val earlierRepos: List<String>,
    val port: Int,
    /** automatic, ask or off */
    val updates: String,
    val singlePageApp: Boolean,
    val localNetwork: Boolean,
    val temporaryAddress: Boolean,
    /** Whether the local network has to use HTTPS. */
    val https: Boolean,
    /** Null until HTTPS was on for the first time. */
    val httpsPort: Int?,
    /** The ID of the certificate for HTTPS. */
    val certificate: String?,
    /** Whether a web app may come without a signature. */
    val allowUnsigned: Boolean,
    /** The tag of a release that isn't installed because it has no signature. */
    val unsigned: String?,
    /** The tag of the version that visitors see. Null while it's the welcome page. */
    val live: String?,
    /** A newer release that waits for a yes. */
    val available: String?,
    val versions: List<VersionJson>,
    val addresses: List<AddressJson>,
    /** idle, checking, downloading or unpacking */
    val activity: String,
    val percent: Int?,
    val checkedAt: Long?,
    /** What needs a look: the web server, the last check, or the temporary address. */
    val problems: List<String>,
    val last24h: RecentJson,
    /** Of all versions together. */
    val diskBytes: Long,
    /** Null if it's a website without a program. */
    val program: ProgramJson?,
    /** What its web app wants to know from the user. Null if there is nothing. */
    val appSettings: AppSettingsJson?,
)

@Serializable
data class AppSettingsJson(
    /** The tag of the version that asks. */
    val version: String,
    /** Whether that version is on the phone, but only goes live once it knows enough. */
    val waiting: Boolean,
    val settings: List<AppSettingJson>,
)

@Serializable
data class AppSettingJson(
    val name: String,
    val label: String,
    val help: String?,
    /** text, number, switch or choice */
    val type: String,
    val choices: List<String>,
    val required: Boolean,
    val secret: Boolean,
    /** The phone made it up, unless somebody has filled it in. */
    val generated: Boolean,
    val default: String?,
    /** Whether there is a value that isn't the default. */
    val filled: Boolean,
    /** What the program gets. Always null for a secret. */
    val value: String?,
)

/** The program of a web app. */
@Serializable
data class ProgramJson(
    /** off, needs-runner, needs-settings, starting, running or resting. The last one means that it ended, and starts again after a while. */
    val state: String,
    /** The Runner it's in, or the one that somebody has to install on the phone. Null if all of them are taken. */
    val runner: Int?,
    /** The version of [runner]. Null if it isn't on the phone. */
    val runnerVersion: Long?,
    /** Whether [runner] can still be another one. */
    val canChooseRunner: Boolean,
    /** The fingerprint of the key that the version is signed with. Null if it isn't signed. */
    val signer: String?,
    /** Whether this version is new and still has to prove itself. If it fails, the one before it comes back. */
    val trial: Boolean,
)

/** A certificate, without its key. */
@Serializable
data class CertificateJson(
    val id: String,
    val name: String,
    /** self-signed, pem or pkcs12 */
    val kind: String,
    /** The names and addresses it's valid for. One can start with "*.". */
    val names: List<String>,
    val expiresAt: Long?,
    /** SHA-256, to compare with what a browser shows. Null if the phone can't read the certificate anymore. */
    val fingerprint: String?,
    /** The IDs of the websites that use it. */
    val sites: List<String>,
    /** Whether the admin page uses it. */
    val admin: Boolean,
)

/** A git server, without its password or private key. */
@Serializable
data class GitServerJson(
    val id: String,
    val name: String,
    /** Such as "ssh://git@git.example.com:2222". */
    val address: String,
    val host: String,
    /** ssh-key, password or none */
    val login: String,
    /** Of the SSH key. It's not a secret: the git server has to know it. */
    val publicKey: String?,
    /** Whether the password or key is on the phone. After a backup was restored, somebody has to enter it there again. */
    val ready: Boolean,
    /** The IDs of the websites that come from there. */
    val sites: List<String>,
)

/** [sites] are the IDs of the web apps in it. */
@Serializable
data class RunnerJson(val number: Int, val version: Long, val sites: List<String>)

@Serializable
data class RunnerUpdatesJson(
    /** The version that comes with the app. */
    val newest: Long,
    /** The numbers of those that are older. */
    val outdated: List<Int>,
    /** Whether they can be updated without anybody at the phone. */
    val alone: Boolean,
    /** The number of the one that is being updated right now. */
    val updating: Int?,
    /** Why the last install didn't work. */
    val problem: String?,
)

@Serializable
data class RecentJson(val requests: Long, val visitors: Long, val views: Long, val bytes: Long)

/** [warning] isn't among the problems of the website: whoever waits for an install would take it for a failure. */
@Serializable
data class VersionJson(val id: String, val tag: String, val repo: String, val installedAt: Long, val live: Boolean, val bytes: Long?, val warning: String? = null)

/** [kind] is domain, temporary or local. */
@Serializable
data class AddressJson(val kind: String, val url: String)

@Serializable
data class ProblemJson(val source: String, val site: String?, val message: String, val since: Long, val until: Long?)

@Serializable
data class ErrorJson(val error: String)
