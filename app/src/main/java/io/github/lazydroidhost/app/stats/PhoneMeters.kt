package io.github.lazydroidhost.app.stats

import android.app.ActivityManager
import android.app.usage.StorageStatsManager
import android.content.Context
import android.os.Debug
import android.os.Environment
import android.os.Process
import android.os.StatFs
import android.os.SystemClock
import android.system.Os
import android.system.OsConstants
import android.util.Log
import io.github.lazydroidhost.app.site.SiteStore
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** Asks Android, and looks at the cloudflared programs, which Android doesn't count as part of the app. */
class PhoneMeters(
    private val context: Context,
    /** The programs of the web apps. They run in other apps, which have to be asked. */
    private val programs: () -> List<TunnelReading> = { emptyList() },
    /** What the web apps have in their Runners, which Android doesn't count as part of the app either. */
    private val runners: () -> Long = { 0 },
) : Meters {
    override val cores = Runtime.getRuntime().availableProcessors()
    private val program = File(context.applicationInfo.nativeLibraryDir, "libcloudflared.so").path
    private val ticksPerSecond = Os.sysconf(OsConstants._SC_CLK_TCK).coerceAtLeast(1)
    private val pageSize = Os.sysconf(OsConstants._SC_PAGESIZE)

    override fun seconds() = SystemClock.elapsedRealtime() / 1000.0

    override fun read() = Reading(Process.getElapsedCpuTime(), Debug.getPss() * 1024, tunnels() + programs(), disk().takeIf { it > 0 }?.let { it + runners() })

    private fun tunnels(): List<TunnelReading> = File("/proc").list().orEmpty().mapNotNull { name ->
        val pid = name.toIntOrNull()?.takeIf { it != Process.myPid() } ?: return@mapNotNull null
        // Fails for programs of other apps, and for one that has just ended.
        runCatching {
            val dir = File("/proc", name)
            val command = File(dir, "cmdline").readText().split('\u0000')
            if (command.firstOrNull() != program) return@runCatching null
            TunnelReading(pid, portOf(command), cpuTicks(File(dir, "stat").readText()) * 1000 / ticksPerSecond, memory(dir))
        }.getOrNull()
    }

    /** What the program has for itself and its share of what it has together with others. Older phones only know both in full. */
    private fun memory(dir: File): Long = runCatching {
        File(dir, "smaps_rollup").readLines().first { it.startsWith("Pss:") }.filter(Char::isDigit).toLong() * 1024
    }.getOrElse { File(dir, "statm").readText().split(' ')[1].toLong() * pageSize }

    private val versionSizes = ConcurrentHashMap<File, Long>()
    private var total = 0L
    private var totalAt = 0L

    /** The size of each version that is on the phone. Its files never change, so counting them once is enough. */
    fun versions(store: SiteStore): Map<String, Long> = store.versions().associate { version ->
        val folder = File(store.home, version.folder)
        version.folder to versionSizes.getOrPut(folder) { folder.walk().filter { it.isFile }.sumOf { it.length() } }
    }

    /** The app, its websites and everything else it keeps. Android counts this itself. */
    @Synchronized
    fun disk(): Long {
        val now = SystemClock.elapsedRealtime()
        if (total > 0 && now - totalAt < DISK_AGE_MS) return total
        total = runCatching {
            context.getSystemService(StorageStatsManager::class.java)
                .queryStatsForUid(android.os.storage.StorageManager.UUID_DEFAULT, Process.myUid()).run { appBytes + dataBytes }
        }.onFailure { Log.w("PhoneMeters", "Android doesn't say how big the app is", it) }.getOrDefault(0)
        totalAt = now
        return total
    }

    /** Null for a part that isn't measured. */
    fun json(usage: Usage, siteDisk: Map<String, Long>, runnerDisk: Map<String, Long>, withAdmin: Boolean): UsageJson {
        val memory = ActivityManager.MemoryInfo().also { context.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }
        val phone = StatFs(Environment.getDataDirectory().path)
        val disk = disk()
        return UsageJson(
            cpuPercent = usage.cpuPercent,
            memoryBytes = usage.memoryBytes,
            diskBytes = disk + runnerDisk.values.sum(),
            cores = cores,
            phoneMemoryBytes = memory.totalMem,
            phoneFreeMemoryBytes = memory.availMem,
            phoneDiskBytes = phone.totalBytes,
            phoneFreeDiskBytes = phone.availableBytes,
            parts = siteDisk.map { (id, bytes) -> PartJson("site", id, usage.sitesCpu[id], usage.sitesMemory[id], bytes + (runnerDisk[id] ?: 0)) } +
                listOfNotNull(
                    if (usage.domainMemory == null) null else PartJson("domain", cpuPercent = usage.domainCpu, memoryBytes = usage.domainMemory),
                    if (withAdmin) PartJson("admin", cpuPercent = usage.adminCpu) else null,
                    PartJson("shared", null, usage.sharedCpu, usage.sharedMemory, (disk - siteDisk.values.sum()).coerceAtLeast(0)),
                ),
        )
    }

    companion object {
        private const val DISK_AGE_MS = 60_000L

        /** The port of the website that a temporary address leads to. See CloudflaredTunnel. */
        internal fun portOf(command: List<String>): Int? =
            command.getOrNull(command.indexOf("--url").takeIf { it >= 0 }?.plus(1) ?: -1)?.substringAfterLast(':')?.toIntOrNull()

        /** From /proc/<pid>/stat: time in the program and in Android on its behalf. The name before it can have spaces. */
        internal fun cpuTicks(stat: String): Long = stat.substringAfterLast(") ").split(' ').let { it[11].toLong() + it[12].toLong() }
    }
}
