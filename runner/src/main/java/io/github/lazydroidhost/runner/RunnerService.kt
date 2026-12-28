package io.github.lazydroidhost.runner

import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.os.Process
import android.system.Os
import android.system.OsConstants
import java.io.File
import java.io.IOException
import java.util.zip.ZipInputStream
import kotlin.concurrent.thread

/**
 * Runs web apps for the main app, which comes in through [IRunner]. A program can do whatever the app that started it can,
 * so it runs in here, where there is nothing worth taking but its own data.
 *
 * It lives as long as the main app holds on to it. When that ends, so do the programs.
 */
class RunnerService : Service() {
    private class Program(val process: java.lang.Process, val file: String)

    private val programs = mutableMapOf<String, Program>()

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onDestroy() {
        // Not on the main thread: a program may take a moment to put its data in order.
        val left = synchronized(programs) { programs.toMap().also { programs.clear() } }
        thread { left.values.map { thread { end(it) } }.forEach { it.join() } }
        super.onDestroy()
    }

    /** The other Runners have the same signature as the main app, so that alone isn't enough. */
    private fun onlyForHost() {
        val names = packageManager.getPackagesForUid(Binder.getCallingUid()).orEmpty()
        val same = packageManager.checkSignatures(BuildConfig.HOST, packageName) == PackageManager.SIGNATURE_MATCH
        if (BuildConfig.HOST !in names || !same) throw SecurityException("Only for ${BuildConfig.HOST}")
    }

    private val binder = object : IRunner.Stub() {
        override fun has(site: String, version: String): Boolean = asked { versionDir(site, version).isDirectory }

        override fun install(site: String, version: String, zip: ParcelFileDescriptor) = asked {
            val target = versionDir(site, version)
            val part = File(target.parentFile, ".part")
            part.deleteRecursively()
            if (!part.mkdirs()) throw IOException("Can't write to the storage of the Runner")
            ParcelFileDescriptor.AutoCloseInputStream(zip).use { unpack(ZipInputStream(it), part) }
            // The one that runs keeps its files open. Android only frees them when it ends.
            target.parentFile!!.listFiles().orEmpty().filter { it != part }.forEach { it.deleteRecursively() }
            if (!part.renameTo(target)) throw IOException("Can't write to the storage of the Runner")
        }

        override fun start(
            site: String, version: String, program: String, data: String, environment: Array<String>, output: ParcelFileDescriptor, ending: IEnding,
        ): Int = asked {
            stopNow(site)
            val dir = versionDir(site, version)
            val file = inside(dir, program)
            val dataDir = inside(dataDir(site), name(data))
            val temp = inside(File(cacheDir, "programs"), name(site))
            temp.deleteRecursively()
            if ((!dataDir.isDirectory && !dataDir.mkdirs()) || !temp.mkdirs()) throw IOException("Can't write to the storage of the Runner")
            val process = ProcessBuilder(command(file)).directory(dataDir).redirectErrorStream(true).apply {
                environment().putAll(environment.toList().chunked(2).associate { (name, value) -> name to value })
                environment().putAll(
                    mapOf("LDH_DATA" to dataDir.path, "LDH_APP" to dir.path, "HOME" to dataDir.path, "TMPDIR" to temp.path),
                )
            }.start()
            process.outputStream.close()
            val running = Program(process, file.path)
            synchronized(programs) { programs[site] = running }
            val copy = thread(name = "output of $site") {
                // Goes on reading if nobody listens: a program with a full pipe would hang.
                ParcelFileDescriptor.AutoCloseOutputStream(output).use { out ->
                    val buffer = ByteArray(8 * 1024)
                    var listening = true
                    runCatching {
                        while (true) {
                            val read = process.inputStream.read(buffer)
                            if (read < 0) break
                            if (listening) listening = runCatching { out.write(buffer, 0, read) }.isSuccess
                        }
                    }
                }
            }
            thread(name = "end of $site") {
                val code = process.waitFor()
                // What it said last is often the reason. But something it has started may still hold on to the pipe.
                copy.join(1_000)
                val byItself = synchronized(programs) { programs.remove(site, running) }
                if (byItself) runCatching { ending.ended(code) }
            }
            pid(running) ?: 0
        }

        override fun stop(site: String) = asked { stopNow(site) }

        override fun remove(site: String) = asked {
            stopNow(site)
            listOf(programDir(site), dataDir(site), inside(File(cacheDir, "programs"), name(site))).forEach { it.deleteRecursively() }
        }

        override fun usage(site: String): LongArray = asked {
            val all = synchronized(programs) { programs[site] }?.let(::family).orEmpty()
            if (all.isEmpty()) longArrayOf() else longArrayOf(all.sumOf { it.cpuMs }, all.sumOf { memory(it.pid) })
        }

        override fun disk(site: String): LongArray = asked { longArrayOf(size(dataDir(site)), size(programDir(site))) }
    }

    /** Android only carries some kinds of exceptions over to the other app. */
    private inline fun <T> asked(work: () -> T): T {
        onlyForHost()
        val identity = Binder.clearCallingIdentity()
        try {
            return work()
        } catch (e: IOException) {
            throw IllegalStateException(e.message ?: e.javaClass.simpleName)
        } finally {
            Binder.restoreCallingIdentity(identity)
        }
    }

    // Files

    private fun programDir(site: String) = inside(File(filesDir, "programs"), name(site))
    private fun versionDir(site: String, version: String) = inside(programDir(site), name(version))
    private fun dataDir(site: String) = inside(File(filesDir, "data"), name(site))

    private fun name(text: String) = text.also { require(NAME.matches(it)) { "Not a name: ${it.take(100)}" } }

    private fun inside(dir: File, path: String): File = File(dir, path).also {
        require(it.canonicalPath.startsWith(dir.canonicalPath + "/")) { "Outside of its folder: ${path.take(100)}" }
    }

    /** The main app has checked the package by the rules. This only makes sure that nothing ends up elsewhere. */
    private fun unpack(zip: ZipInputStream, target: File) {
        while (true) {
            val entry = zip.nextEntry ?: break
            val file = inside(target, entry.name)
            if (entry.isDirectory) {
                file.mkdirs()
                continue
            }
            file.parentFile!!.mkdirs()
            file.outputStream().use { zip.copyTo(it) }
            // Android 9 starts it directly, and it may come with helpers.
            file.setExecutable(true)
        }
    }

    private fun size(dir: File): Long = dir.walk().filter { it.isFile }.sumOf { it.length() }

    // Programs

    /**
     * Since Android 10, an app can't start a file that it has downloaded. But it can start Android's own linker, which starts
     * every program anyway, and tell it which one. Before that, the linker can't be told, and files can be started.
     */
    private fun command(file: File): List<String> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return listOf(file.path)
        val class64 = file.inputStream().use { input -> ByteArray(5).also { input.read(it) } }[4].toInt() == 2
        return listOf(if (class64) "/system/bin/linker64" else "/system/bin/linker", file.path)
    }

    private fun stopNow(site: String) {
        val program = synchronized(programs) { programs.remove(site) } ?: return
        end(program)
    }

    /** First kindly, so it can close its database. */
    private fun end(program: Program) {
        val all = family(program).map { it.pid }
        all.firstOrNull()?.let { Process.sendSignal(it, OsConstants.SIGTERM) } ?: program.process.destroy()
        val patience = System.nanoTime() + PATIENCE_MS * 1_000_000
        while (alive(program) && System.nanoTime() < patience) Thread.sleep(50)
        // Also those that it has started and left behind.
        (all + family(program).map { it.pid }).distinct().filter { File("/proc/$it").exists() && uidOf(it) == Process.myUid() }.forEach(Process::killProcess)
        program.process.waitFor()
    }

    private fun alive(program: Program) = runCatching { program.process.exitValue() }.isFailure

    private class Entry(val pid: Int, val parent: Int, val cpuMs: Long)

    private val ticksPerSecond by lazy { Os.sysconf(OsConstants._SC_CLK_TCK).coerceAtLeast(1) }
    private val pageSize by lazy { Os.sysconf(OsConstants._SC_PAGESIZE) }

    private fun pid(program: Program): Int? = family(program).firstOrNull()?.pid

    /** The program and everything it has started. An app only sees what runs in its own name. */
    private fun family(program: Program): List<Entry> {
        val all = File("/proc").list().orEmpty().mapNotNull { name ->
            val pid = name.toIntOrNull()?.takeIf { it != Process.myPid() } ?: return@mapNotNull null
            runCatching {
                // The name in front of it can have spaces.
                val stat = File("/proc/$pid/stat").readText().substringAfterLast(") ").split(' ')
                Entry(pid, stat[1].toInt(), (stat[11].toLong() + stat[12].toLong()) * 1000 / ticksPerSecond)
            }.getOrNull()
        }
        val first = all.firstOrNull { it.parent == Process.myPid() && program.file in commandOf(it.pid) } ?: return emptyList()
        val found = mutableListOf(first)
        var at = 0
        while (at < found.size) {
            val parent = found[at++].pid
            found += all.filter { it.parent == parent && it !in found }
        }
        return found
    }

    private fun commandOf(pid: Int) = runCatching { File("/proc/$pid/cmdline").readText().split('\u0000') }.getOrDefault(emptyList())
    private fun uidOf(pid: Int) = runCatching { Os.stat("/proc/$pid").st_uid }.getOrDefault(-1)

    private fun memory(pid: Int): Long = runCatching {
        File("/proc/$pid/smaps_rollup").readLines().first { it.startsWith("Pss:") }.filter(Char::isDigit).toLong() * 1024
    }.recoverCatching { File("/proc/$pid/statm").readText().split(' ')[1].toLong() * pageSize }.getOrDefault(0)

    private companion object {
        /** Not "..", nor hidden, nor a path. */
        val NAME = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,200}")
        const val PATIENCE_MS = 10_000L
    }
}
