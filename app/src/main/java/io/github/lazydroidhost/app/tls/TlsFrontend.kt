package io.github.lazydroidhost.app.tls

import io.github.lazydroidhost.app.web.RequestGuard
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Collections
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.ThreadFactory
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket

/**
 * Serves HTTPS: takes the encryption off, and hands the plain bytes to a web server on this phone, at [backendPort].
 *
 * Ktor's CIO engine has no TLS for servers. Android's own does the work here, and this class only copies bytes, so live
 * connections, long answers and so on work exactly as they do without it. [RequestGuard] stops requests with too many headers.
 */
class TlsFrontend(
    private val context: SSLContext,
    private val port: Int,
    private val backendPort: Int,
    /** Hears which port of this phone a visitor's connection goes on from, before anything is sent, and null once it has ended. */
    private val onCaller: (Int, InetAddress?) -> Unit = { _, _ -> },
    private val maxConnections: Int = 128,
    private val maxHeaderBytes: Int = RequestGuard.MAX_HEADER_BYTES,
) {
    private var serverSocket: ServerSocket? = null
    private var executor: ExecutorService? = null
    private val connections: MutableSet<Socket> = Collections.synchronizedSet(mutableSetOf())
    private val active = AtomicInteger()

    /** The port in use. Only differs from [port] when that is 0 (tests). */
    val localPort: Int get() = serverSocket?.localPort ?: -1

    /** Throws if the port can't be opened, for example because another app has it. */
    @Synchronized
    fun start(host: String = "0.0.0.0") {
        check(serverSocket == null) { "Already running" }
        val socket = context.serverSocketFactory.createServerSocket() as SSLServerSocket
        try {
            socket.reuseAddress = true
            socket.enabledProtocols = socket.supportedProtocols.filter { it == "TLSv1.2" || it == "TLSv1.3" }.toTypedArray()
            socket.bind(InetSocketAddress(InetAddress.getByName(host), port), BACKLOG)
        } catch (e: Exception) {
            runCatching { socket.close() }
            throw e
        }
        val pool = Executors.newCachedThreadPool(threads())
        serverSocket = socket
        executor = pool
        pool.execute { acceptAll(socket, pool) }
    }

    @Synchronized
    fun stop() {
        runCatching { serverSocket?.close() }
        serverSocket = null
        synchronized(connections) { connections.toList() }.forEach { runCatching { it.close() } }
        connections.clear()
        executor?.shutdownNow()
        executor = null
    }

    private fun acceptAll(server: ServerSocket, pool: ExecutorService) {
        while (!server.isClosed) {
            val visitor = try {
                server.accept()
            } catch (_: IOException) {
                if (server.isClosed) return
                // For example too many open files. It may be over in a moment.
                try { Thread.sleep(100) } catch (_: InterruptedException) { return }
                continue
            }
            if (active.incrementAndGet() > maxConnections) {
                active.decrementAndGet()
                runCatching { visitor.close() }
                continue
            }
            try {
                pool.execute { serve(visitor as SSLSocket, pool) }
            } catch (_: Exception) {
                active.decrementAndGet()
                runCatching { visitor.close() }
            }
        }
    }

    private fun serve(visitor: SSLSocket, pool: ExecutorService) {
        connections += visitor
        val backend = Socket()
        var from = 0
        // Both directions have to be done with it.
        val left = AtomicInteger(1)
        fun done() {
            if (left.decrementAndGet() > 0) return
            close(visitor, backend)
            if (from != 0) onCaller(from, null)
            active.decrementAndGet()
        }
        try {
            visitor.soTimeout = HANDSHAKE_MS
            visitor.startHandshake()
            // A live connection can be silent for hours. The web server ends those that nobody uses, and Android those whose other side is gone.
            visitor.soTimeout = 0
            visitor.keepAlive = true
            visitor.tcpNoDelay = true
            connections += backend
            val here = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))
            // First the port, so that the web server can find out who it is as soon as there is a request.
            backend.bind(InetSocketAddress(here, 0))
            from = backend.localPort
            onCaller(from, visitor.inetAddress)
            backend.tcpNoDelay = true
            backend.connect(InetSocketAddress(here, backendPort), CONNECT_MS)
            left.incrementAndGet()
            try {
                pool.execute {
                    try {
                        copy(backend.getInputStream(), visitor.getOutputStream())
                    } catch (_: IOException) {
                        // Closed in the meantime.
                    } finally {
                        // The answer is complete, or nobody wants it anymore. Either way, that's the end of the connection.
                        close(visitor, backend)
                        done()
                    }
                }
            } catch (e: Exception) {
                left.decrementAndGet()
                throw e
            }
            RequestGuard.forwardRequests(visitor.getInputStream(), backend.getOutputStream(), visitor.getOutputStream(), maxHeaderBytes)
            // The visitor has said everything, but may still wait for the answer.
            runCatching { backend.shutdownOutput() }
        } catch (_: Exception) {
            // Normal: for example a browser that doesn't trust the certificate.
            close(visitor, backend)
        } finally {
            done()
        }
    }

    private fun copy(input: InputStream, output: OutputStream) {
        val buffer = ByteArray(16 * 1024)
        try {
            while (true) {
                val read = input.read(buffer)
                if (read < 0) return
                output.write(buffer, 0, read)
                output.flush()
            }
        } catch (_: IOException) {
            // One side is gone.
        }
    }

    private fun close(vararg sockets: Socket) {
        for (socket in sockets) {
            runCatching { socket.close() }
            connections -= socket
        }
    }

    private fun threads(): ThreadFactory {
        val count = AtomicInteger()
        return ThreadFactory { work -> Thread(work, "https-$port-${count.incrementAndGet()}").apply { isDaemon = true } }
    }

    private companion object {
        const val BACKLOG = 50
        const val HANDSHAKE_MS = 15_000
        const val CONNECT_MS = 5_000
    }
}
