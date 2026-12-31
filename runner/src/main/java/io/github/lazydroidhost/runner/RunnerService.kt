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
import java.nio.file.FileSystemException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.BasicFileAttributes
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.ZipInputStream
import kotlin.concurrent.thread

/**
 * Runs web apps for the main app, which comes in through [IRunner]. A program can do whatever the app that started it can,
 * so it runs in here, where there is nothing worth taking but its own data.
 *
 * It lives as long as the main app holds on to it. When that ends, so do the programs.
 */
class RunnerService : Service() {
    /** The [pid] is from its start, because a program can change its own command line. [active] until it's no longer counted, see [release]. */
    private class Program(val process: java.lang.Process, val file: String, val pid: Int?) {
        val active = AtomicBoolean(true)
    }

    private val programs = mutableMapOf<String, Program>()

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onDestroy() {
        // Not on the main thread: a program may take a moment to put its data in order.
        val left = synchronized(programs) { programs.toMap().also { programs.clear() } }
        thread { left.values.map { thread { endAndRelease(it) } }.forEach { it.join() } }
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
            part.deleteAll()
            if (!part.mkdirs()) throw IOException("Can't write to the storage of the Runner")
            ParcelFileDescriptor.AutoCloseInputStream(zip).use { unpack(ZipInputStream(it), part) }
            // The one that runs keeps its files open. Android only frees them when it ends.
            target.parentFile!!.listFiles().orEmpty().filter { it != part }.forEach { it.deleteAll() }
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
            temp.deleteAll()
            if ((!dataDir.isDirectory && !dataDir.mkdirs()) || !temp.mkdirs()) throw IOException("Can't write to the storage of the Runner")
            val builder = ProcessBuilder(command(file)).directory(dataDir).redirectErrorStream(true).apply {
                environment().putAll(environment.toList().chunked(2).associate { (name, value) -> name to value })
                environment().putAll(
                    mapOf("LDH_DATA" to dataDir.path, "LDH_APP" to dir.path, "HOME" to dataDir.path, "TMPDIR" to temp.path),
                )
            }
            // Counted before it exists: otherwise the end of another web app could take it for a stray.
            synchronized(activeLock) { activeCount++ }
            val running = try {
                val process = builder.start()
                process.outputStream.close()
                Program(process, file.path, pidOf(process, file.path))
            } catch (e: Throwable) {
                countDown()
                throw e
            }
            val process = running.process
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
                if (byItself) {
                    release(running)
                    runCatching { ending.ended(code) }
                }
            }
            running.pid ?: 0
        }

        override fun stop(site: String) = asked { stopNow(site) }

        override fun remove(site: String) = asked {
            stopNow(site)
            listOf(programDir(site), dataDir(site), copiesDir(site), inside(File(cacheDir, "programs"), name(site))).forEach { it.deleteAll() }
        }

        override fun usage(site: String): LongArray = asked {
            val all = synchronized(programs) { programs[site] }?.let(::family).orEmpty()
            if (all.isEmpty()) longArrayOf() else longArrayOf(all.sumOf { it.cpuMs }, all.sumOf { memory(it.pid) })
        }

        override fun disk(site: String): LongArray = asked { longArrayOf(size(dataDir(site)) + size(copiesDir(site)), size(programDir(site))) }

        override fun version(): Int = asked { 2 }

        override fun keep(site: String, data: String, copy: String) = asked {
            stopNow(site)
            val target = inside(copiesDir(site), name(copy))
            if (target.isDirectory) return@asked
            copiesDir(site).deleteAll()
            val source = inside(dataDir(site), name(data))
            val needed = size(source)
            if (filesDir.usableSpace < needed + SPARE_BYTES) throw IOException("There isn't enough space on the phone for a copy of its data (${needed / 1_000_000} MB).")
            // Only a whole copy gets the name.
            val part = inside(copiesDir(site), "part")
            if (!part.mkdirs()) throw IOException("Can't write to the storage of the Runner")
            if (source.isDirectory) copy(source, part)
            if (!part.renameTo(target)) throw IOException("Can't write to the storage of the Runner")
        }

        override fun restore(site: String, data: String, copy: String) = asked {
            stopNow(site)
            putBack(site, data, inside(copiesDir(site), name(copy)))
        }

        override fun forget(site: String) = asked { copiesDir(site).deleteAll() }
    }

    /**
     * Moves a copy to the place of the data. If the phone goes off in between, the copy is either still there, and this is
     * done again, or it's already in its place.
     */
    private fun putBack(site: String, data: String, copy: File) {
        if (!copy.isDirectory) return
        val target = inside(dataDir(site), name(data))
        target.deleteAll()
        target.parentFile!!.mkdirs()
        if (!copy.renameTo(target)) throw IOException("Can't write to the storage of the Runner")
    }

    /** Files, folders and links with their times and rights. A program may leave other things behind, such as sockets, which mean nothing without it. */
    private fun copy(source: File, target: File) {
        val from = source.toPath()
        val to = target.toPath()
        Files.walkFileTree(from, object : SimpleFileVisitor<Path>() {
            override fun preVisitDirectory(dir: Path, attributes: BasicFileAttributes): FileVisitResult {
                Files.createDirectories(to.resolve(from.relativize(dir)))
                return FileVisitResult.CONTINUE
            }

            override fun visitFile(file: Path, attributes: BasicFileAttributes): FileVisitResult {
                if (attributes.isRegularFile || attributes.isSymbolicLink) {
                    Files.copy(file, to.resolve(from.relativize(file)), StandardCopyOption.COPY_ATTRIBUTES, LinkOption.NOFOLLOW_LINKS)
                }
                return FileVisitResult.CONTINUE
            }
        })
    }

    /** Android only carries some kinds of exceptions over to the other app. */
    private inline fun <T> asked(work: () -> T): T {
        onlyForHost()
        val identity = Binder.clearCallingIdentity()
        try {
            return work()
        } catch (e: IOException) {
            // Those of java.nio only say which file it is.
            val about = (e as? FileSystemException)?.run { "Can't work with the file ${File(file).name}" + (reason?.let { ": $it" } ?: " (${javaClass.simpleName.removeSuffix("Exception")}).") }
            throw IllegalStateException(about ?: e.message ?: e.javaClass.simpleName)
        } finally {
            Binder.restoreCallingIdentity(identity)
        }
    }

    // Files

    private fun programDir(site: String) = inside(File(filesDir, "programs"), name(site))
    private fun versionDir(site: String, version: String) = inside(programDir(site), name(version))
    private fun dataDir(site: String) = inside(File(filesDir, "data"), name(site))

    /** What the data was like before a new version, until that has proved itself. */
    private fun copiesDir(site: String) = inside(File(filesDir, "copies"), name(site))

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

    /** Unlike deleteRecursively, never follows a link: a web app can have one to the data of another web app. */
    private fun File.deleteAll() {
        // A link to nowhere doesn't "exist".
        if (!Files.exists(toPath(), LinkOption.NOFOLLOW_LINKS)) return
        Files.walkFileTree(toPath(), object : SimpleFileVisitor<Path>() {
            override fun visitFile(file: Path, attributes: BasicFileAttributes): FileVisitResult {
                Files.deleteIfExists(file)
                return FileVisitResult.CONTINUE
            }

            override fun visitFileFailed(file: Path, e: IOException) = FileVisitResult.CONTINUE

            override fun postVisitDirectory(dir: Path, e: IOException?): FileVisitResult {
                // Not empty if something in it couldn't be deleted. Then the next step says what is wrong.
                runCatching { Files.deleteIfExists(dir) }
                return FileVisitResult.CONTINUE
            }
        })
    }

    /** Doesn't follow links: they could lead anywhere, also in a circle. */
    private fun size(dir: File): Long {
        var sum = 0L
        if (dir.isDirectory) Files.walkFileTree(dir.toPath(), object : SimpleFileVisitor<Path>() {
            override fun visitFile(file: Path, attributes: BasicFileAttributes): FileVisitResult {
                if (attributes.isRegularFile) sum += attributes.size()
                return FileVisitResult.CONTINUE
            }

            // A program that runs also deletes files.
            override fun visitFileFailed(file: Path, e: IOException) = FileVisitResult.CONTINUE
            override fun postVisitDirectory(dir: Path, e: IOException?) = FileVisitResult.CONTINUE
        })
        return sum
    }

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
        endAndRelease(program)
    }

    private fun endAndRelease(program: Program) = try { end(program) } finally { release(program) }

    /** Once it's gone, whoever sees that first. */
    private fun release(program: Program) {
        if (program.active.getAndSet(false)) countDown()
    }

    /** The lock keeps a new program from starting while the strays are killed. */
    private fun countDown() = synchronized(activeLock) {
        activeCount--
        if (activeCount == 0) killStrays()
    }

    /** What programs have started and left behind so that nothing leads to it anymore. Only when no program is there: it could belong to that one. */
    private fun killStrays() = File("/proc").list().orEmpty().mapNotNull(String::toIntOrNull)
        .filter { it != Process.myPid() && uidOf(it) == Process.myUid() }.forEach(Process::killProcess)

    /** First kindly, so it can close its database. */
    private fun end(program: Program) {
        val all = family(program).map { it.pid }
        all.firstOrNull()?.let { Process.sendSignal(it, OsConstants.SIGTERM) } ?: program.process.destroy()
        val patience = System.nanoTime() + PATIENCE_MS * 1_000_000
        while (alive(program) && System.nanoTime() < patience) Thread.sleep(50)
        // Also those that it has started and left behind. Look before killing the parent, or they lose it.
        val others = (all + family(program).map { it.pid }).distinct()
        if (alive(program)) {
            // While alive, the kernel hasn't reaped this child, so its PID can't belong to anything else — even if PR_SET_DUMPABLE(0) hid /proc/<pid>.
            program.pid?.let(Process::killProcess) ?: program.process.destroyForcibly()
        }
        others.filter { it != program.pid && File("/proc/$it").exists() && uidOf(it) == Process.myUid() }.forEach(Process::killProcess)
        program.process.waitFor()
    }

    private fun alive(program: Program) = runCatching { program.process.exitValue() }.isFailure

    private class Entry(val pid: Int, val parent: Int, val cpuMs: Long)

    private val ticksPerSecond by lazy { Os.sysconf(OsConstants._SC_CLK_TCK).coerceAtLeast(1) }
    private val pageSize by lazy { Os.sysconf(OsConstants._SC_PAGESIZE) }

    /** Process.pid() is only there since Android 17, but the text of a process has the number too. */
    private fun pidOf(process: java.lang.Process, file: String): Int? =
        PID.find(process.toString())?.groupValues?.get(1)?.toIntOrNull() ?: processes().firstOrNull { isStart(it, file) }?.pid

    private fun isStart(entry: Entry, file: String) = entry.parent == Process.myPid() && file in commandOf(entry.pid)

    /** An app only sees what runs in its own name. */
    private fun processes(): List<Entry> = File("/proc").list().orEmpty().mapNotNull { name ->
        val pid = name.toIntOrNull()?.takeIf { it != Process.myPid() } ?: return@mapNotNull null
        runCatching {
            // The name in front of it can have spaces.
            val stat = File("/proc/$pid/stat").readText().substringAfterLast(") ").split(' ')
            Entry(pid, stat[1].toInt(), (stat[11].toLong() + stat[12].toLong()) * 1000 / ticksPerSecond)
        }.getOrNull()
    }

    /** The program and everything it has started. */
    private fun family(program: Program): List<Entry> {
        val all = processes()
        // Android gives the number of a program that has ended to another one, which then has another parent.
        val first = all.firstOrNull { if (program.pid != null) it.pid == program.pid && it.parent == Process.myPid() else isStart(it, program.file) }
            ?: return emptyList()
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
        val PID = Regex("\\bpid=(\\d+)")
        const val PATIENCE_MS = 10_000L

        /** How many programs are starting, running or ending. For the whole process: Android may make a new service while the old one still ends its programs. */
        val activeLock = Any()
        var activeCount = 0

        /** A phone without any space left has bigger problems than an old web app. */
        const val SPARE_BYTES = 100_000_000L
    }
}
