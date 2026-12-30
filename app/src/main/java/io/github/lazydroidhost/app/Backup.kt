package io.github.lazydroidhost.app

import io.github.lazydroidhost.app.deploy.Repo
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** The file can't be used, for a reason worth showing. */
class BackupException(message: String) : Exception(message)

/**
 * The settings as a file, for another phone or a fresh start. Without the tunnel token: it would be there for
 * anyone to read, and two phones on one tunnel take each other's visitors. Without the certificates, because their
 * keys are secret as well. Without the websites' files too, because they come from GitHub.
 */
object Backup {
    private const val APP = "LazyDroidHost"
    private const val FORMAT = 1
    const val MAX_LENGTH = 1024 * 1024

    /** IDs become names of folders, so a file from who knows where must not choose freely. */
    private val ID = Regex("[a-z0-9]{1,32}")

    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true; encodeDefaults = true; prettyPrint = true }

    @Serializable
    private data class Head(val app: String = "", val format: Int = 0)

    @Serializable
    private data class Content(
        val app: String = APP,
        val format: Int = FORMAT,
        val sites: List<SiteSettings>,
        val ownDomain: Boolean = false,
        val startWithPhone: Boolean = true,
        val appUpdates: UpdateMode = UpdateMode.ASK,
        val statistics: Boolean = true,
        val appLogDays: Int = HostSettings().appLogDays,
        val siteLogDays: Int = HostSettings().siteLogDays,
    )

    fun write(settings: HostSettings): String = json.encodeToString(
        Content(
            sites = settings.sites,
            ownDomain = settings.ownDomain,
            startWithPhone = settings.startWithPhone,
            appUpdates = settings.appUpdates,
            statistics = settings.statistics,
            appLogDays = settings.appLogDays,
            siteLogDays = settings.siteLogDays,
        ),
    )

    fun read(text: String): HostSettings {
        val content = try {
            val head = json.decodeFromString<Head>(text)
            if (head.app != APP) throw BackupException("This isn't a backup of LazyDroidHost.")
            if (head.format > FORMAT) throw BackupException("This backup is from a newer version of the app. Update the app first.")
            json.decodeFromString<Content>(text)
        } catch (_: SerializationException) {
            throw BackupException("This isn't a backup of LazyDroidHost, or it's damaged.")
        }
        val sites = content.sites
        val valid = sites.all { site ->
            ID.matches(site.id) && site.port in HostSettings.PORTS && site.runner in 0..99 &&
                (site.certificate == null || ID.matches(site.certificate)) && (!site.https || site.httpsPort in HostSettings.PORTS) && (site.repo == null || Repo.parse("${site.repo}") == site.repo)
        }
        if (!valid || sites.distinctBy { it.id }.size < sites.size || sites.flatMap { listOfNotNull(it.port, it.httpsPort.takeIf { _ -> it.https }) }.run { distinct().size < size }) {
            throw BackupException("This backup is damaged.")
        }
        return HostSettings(
            sites, content.ownDomain, null, content.startWithPhone, content.appUpdates, content.statistics,
            content.appLogDays.coerceIn(HostSettings.APP_LOG_DAYS), content.siteLogDays.coerceIn(HostSettings.SITE_LOG_DAYS),
        )
    }
}
