package io.github.lazydroidhost.app.program

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Build
import android.os.DeadObjectException
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.util.Log
import io.github.lazydroidhost.app.site.SiteStore
import io.github.lazydroidhost.app.stats.TunnelReading
import io.github.lazydroidhost.runner.IEnding
import io.github.lazydroidhost.runner.IRunner
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.IOException
import java.util.TimeZone
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.concurrent.thread

/** Runs the program of the website [id] in a Runner. */
class RunnerStarter(
    private val context: Context,
    private val id: String,
    private val store: SiteStore,
    private val programPackage: ProgramPackage,
) : ProgramStarter {
    /** While a program runs: how to reach its Runner, and its process. */
    private class Session(val runner: IRunner, val pid: Int)

    @Volatile private var session: Session? = null

    override suspend fun prepare(target: ProgramTarget, step: DataStep?) = connected(context, target.runner) { runner, _ ->
        // An old Runner has no copies. Where one is needed, the update waits for the new Runner, see HostedSites.
        if (runner.version() < COPIES_SINCE) {
            if (step is DataStep.Keep) throw IOException("Runner ${target.runner} is too old to keep a copy of the data.")
            return@connected
        }
        when (step) {
            is DataStep.Keep -> runner.keep(id, dataName(target), step.copy)
            is DataStep.Restore -> runner.restore(id, dataName(target), step.copy)
            null -> runner.forget(id)
        }
    }

    override suspend fun forget(target: ProgramTarget) { withContext(Dispatchers.IO) { session?.runner?.forget(id) } }

    /** The folder for its data in the Runner. */
    private fun dataName(target: ProgramTarget) = target.repo.replace('/', '_').lowercase()

    override suspend fun run(target: ProgramTarget, port: Int, said: (String) -> Unit): String =
        connected(context, target.runner) { runner, gone ->
            val folder = File(store.home, target.version)
            val program = programPackage.program(folder)
            if (!runner.has(id, target.version)) send(runner, target.version, folder)

            val ended = CompletableDeferred<Int>()
            val (reading, writing) = ParcelFileDescriptor.createPipe()
            val environment = target.values.byName + mapOf(
                "PORT" to "$port",
                "HOST" to "127.0.0.1",
                "LDH_VERSION" to target.tag,
                // Programs without Android's own library otherwise think they're in Greenwich.
                "TZ" to TimeZone.getDefault().id,
            )
            coroutineScope {
                // Not a coroutine: it can't be cancelled while it waits for the next line.
                val listening = thread(name = "output of $id") { runCatching { listen(reading, said) } }
                try {
                    val pid = writing.use {
                        runner.start(id, target.version, program, dataName(target), environment.flatMap { (name, value) -> listOf(name, value) }.toTypedArray(), it, object : IEnding.Stub() {
                            override fun ended(code: Int) { ended.complete(code) }
                        })
                    }
                    session = Session(runner, pid)
                    val code = select<Int?> {
                        ended.onAwait { it }
                        gone.onAwait { null }
                    }
                    // Its last words may still be on the way.
                    listening.join(1_000)
                    if (code == null) "Runner ${target.runner} was stopped, and the web app with it." else explain(code)
                } finally {
                    session = null
                    withContext(NonCancellable + Dispatchers.IO) {
                        if (!ended.isCompleted && !gone.isCompleted) runCatching { runner.stop(id) }
                    }
                }
            }
        }

    /** What the program uses, in the form of the other programs of this app. Null if it doesn't run. */
    fun reading(port: Int): TunnelReading? = session?.let { session ->
        runCatching { session.runner.usage(id) }.getOrNull()?.takeIf { it.size == 2 }?.let { (cpuMs, memory) -> TunnelReading(session.pid, port, cpuMs, memory) }
    }

    /** The size of its data and of its files in the Runner. Null if it doesn't run. */
    fun disk(): Pair<Long, Long>? = session?.let { session ->
        runCatching { session.runner.disk(id) }.getOrNull()?.takeIf { it.size == 2 }?.let { (data, files) -> data to files }
    }

    private suspend fun send(runner: IRunner, version: String, folder: File) = coroutineScope {
        val (reading, writing) = ParcelFileDescriptor.createPipe()
        val sending = async(Dispatchers.IO) {
            runCatching {
                ZipOutputStream(ParcelFileDescriptor.AutoCloseOutputStream(writing).buffered()).use { zip ->
                    zip.setLevel(Deflater.NO_COMPRESSION)
                    folder.walk().filter { it != folder }.forEach { file ->
                        zip.putNextEntry(ZipEntry(file.relativeTo(folder).path + if (file.isDirectory) "/" else ""))
                        if (file.isFile) file.inputStream().use { it.copyTo(zip) }
                        zip.closeEntry()
                    }
                }
            }
        }
        // If this fails, the other end of the pipe closes too, and the sending ends.
        reading.use { withContext(Dispatchers.IO) { runner.install(id, version, it) } }
        sending.await().getOrThrow()
    }

    private fun listen(output: ParcelFileDescriptor, said: (String) -> Unit) =
        ParcelFileDescriptor.AutoCloseInputStream(output).bufferedReader().use { reader ->
            val line = StringBuilder()
            while (true) {
                val next = reader.read()
                if (next < 0) break
                if (next != '\n'.code) line.append(next.toChar())
                // Some programs print without ever ending a line.
                if (next == '\n'.code || line.length >= LONGEST_LINE) {
                    if (line.isNotBlank()) said(line.toString())
                    line.clear()
                }
            }
            if (line.isNotBlank()) said(line.toString())
        }

    companion object {
        private const val LONGEST_LINE = 4_000

        /** The version of the Runner that can keep a copy of the data, and put it back. */
        const val COPIES_SINCE = 2

        /** Programs say this by a number, which few people know. */
        internal fun explain(code: Int) = when (code) {
            0 -> "The web app ended by itself, without an error."
            128 + 9 -> "Android ended the web app, for example because the phone ran out of memory (signal 9)."
            128 + 11, 128 + 6 -> "The web app crashed (signal ${code - 128})."
            in 129..192 -> "The web app was ended (signal ${code - 128})."
            else -> "The web app ended with the error code $code. What it printed may say why."
        }

        /** Deletes a web app and its data from a Runner. */
        suspend fun remove(context: Context, id: String, runner: Int) {
            runCatching { connected(context, runner) { it, _ -> withContext(Dispatchers.IO) { it.remove(id) } } }
                .onFailure { Log.w("RunnerStarter", "Couldn't delete the data of $id in Runner $runner", it) }
        }

        /** Holds on to a Runner while [work] goes on. The deferred that it gets completes if Android ends the Runner. */
        private suspend fun <T> connected(context: Context, number: Int, work: suspend (IRunner, CompletableDeferred<Unit>) -> T): T {
            val found = CompletableDeferred<IRunner?>()
            val gone = CompletableDeferred<Unit>()
            val connection = object : ServiceConnection {
                override fun onServiceConnected(name: ComponentName, service: IBinder) { found.complete(IRunner.Stub.asInterface(service)) }
                override fun onServiceDisconnected(name: ComponentName) { found.complete(null); gone.complete(Unit) }
                override fun onBindingDied(name: ComponentName) { found.complete(null); gone.complete(Unit) }
                override fun onNullBinding(name: ComponentName) { found.complete(null) }
            }
            val intent = Intent().setComponent(ComponentName(Runners.packageName(number), "io.github.lazydroidhost.runner.RunnerService"))
            // As important to Android as this app, which says so with its notification.
            val flags = Context.BIND_AUTO_CREATE or Context.BIND_IMPORTANT or
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) Context.BIND_INCLUDE_CAPABILITIES else 0
            try {
                if (!context.bindService(intent, connection, flags)) throw IOException("Runner $number isn't installed, or Android doesn't let it start.")
                val runner = withTimeoutOrNull(30_000) { found.await() } ?: throw IOException("Runner $number doesn't start.")
                return withContext(Dispatchers.IO) { work(runner, gone) }
            } catch (e: DeadObjectException) {
                throw IOException("Runner $number stopped at that moment.", e)
            } finally {
                runCatching { context.unbindService(connection) }
            }
        }
    }
}
