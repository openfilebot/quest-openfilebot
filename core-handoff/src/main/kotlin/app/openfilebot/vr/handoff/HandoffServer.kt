package app.openfilebot.vr.handoff

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import timber.log.Timber
import java.io.InputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * Puts one page on the local network for as long as a code is on screen, so a phone that cannot see
 * into the headset can still open what the code says.
 *
 * A handful of connections at a time, each with a hard deadline: the only visitor is one phone, and
 * anything else should find it dull.
 */
class HandoffServer(
    private val findAddress: () -> InetAddress? = LanAddress::find,
    private val preferredPort: Int = PORT,
    private val random: SecureRandom = SecureRandom(),
) {
    private class Session(val socket: ServerSocket, val desk: HandoffDesk)

    private val lock = Any()
    private var session: Session? = null

    private val _address = MutableStateFlow<String?>(null)

    /** `192.168.1.20:4680/K7QP`, or null while nothing is served. Show it; never log it. */
    val address: StateFlow<String?> = _address.asStateFlow()

    /**
     * Serves [offer] under a new code, in place of whatever was served before. Opens a socket, so it
     * is not for the main thread.
     */
    fun offer(offer: PhoneOffer) {
        close()
        val host = findAddress() ?: return
        val socket = bind(host) ?: return
        val started = Session(socket, HandoffDesk(HandoffDesk.newCode(random), offer))
        synchronized(lock) {
            session = started
            _address.value = "${host.hostAddress}:${socket.localPort}/${started.desk.code}"
        }
        Thread({ serve(started) }, "phone-page").apply { isDaemon = true }.start()
    }

    fun close() {
        val ending = synchronized(lock) {
            _address.value = null
            session.also { session = null }
        }
        ending?.let { runCatching { it.socket.close() } }
    }

    private fun bind(host: InetAddress): ServerSocket? {
        for (port in listOf(preferredPort, 0)) {
            val socket = ServerSocket()
            val bound = runCatching {
                socket.reuseAddress = true
                socket.bind(InetSocketAddress(host, port), BACKLOG)
            }
            if (bound.isSuccess) return socket
            runCatching { socket.close() }
        }
        Timber.w("The phone page could not be opened on this network")
        return null
    }

    private fun serve(running: Session) {
        // Browsers open a spare connection and say nothing on it, so one visitor may need two.
        val visitors = ThreadPoolExecutor(0, MAX_VISITORS, 5L, TimeUnit.SECONDS, SynchronousQueue()) { task ->
            Thread(task, "phone-page-visitor").apply { isDaemon = true }
        }
        while (true) {
            // Closing the socket is how this ends: accept() throws and the thread is done.
            val visitor = runCatching { running.socket.accept() }.getOrNull() ?: break
            val taken = runCatching {
                visitors.execute {
                    runCatching { visitor.use { reply(it, running.desk) } }
                    if (running.desk.closed) end(running)
                }
            }
            if (taken.isFailure) runCatching { visitor.close() }
        }
        visitors.shutdown()
        end(running)
    }

    /** Ends this page only: by now another code may be on screen. */
    private fun end(running: Session) {
        val shown = synchronized(lock) { session === running }
        if (shown) close() else runCatching { running.socket.close() }
    }

    private fun reply(visitor: Socket, desk: HandoffDesk) {
        visitor.soTimeout = READ_TIMEOUT_MS
        val line = firstLine(visitor.getInputStream()) ?: return
        val answer = desk.answer(line)
        val body = answer.html.toByteArray(Charsets.UTF_8)
        val head = buildString {
            append("HTTP/1.1 ").append(answer.status).append("\r\n")
            append("Content-Type: text/html; charset=utf-8\r\n")
            append("Content-Length: ").append(body.size).append("\r\n")
            append("Cache-Control: no-store\r\n")
            append("Referrer-Policy: no-referrer\r\n")
            append("X-Content-Type-Options: nosniff\r\n")
            append("X-Frame-Options: DENY\r\n")
            append("Content-Security-Policy: default-src 'none'; style-src 'unsafe-inline'; base-uri 'none'; ")
            append("form-action 'none'; frame-ancestors 'none'\r\n")
            append("Connection: close\r\n\r\n")
        }
        visitor.getOutputStream().apply {
            write(head.toByteArray(Charsets.US_ASCII))
            write(body)
            flush()
        }
        visitor.shutdownOutput()
        visitor.soTimeout = DRAIN_MS
        drain(visitor.getInputStream())
    }

    /** Null for a connection that never said anything. The rest of the request is not read for meaning. */
    private fun firstLine(input: InputStream): String? {
        val deadline = System.nanoTime() + READ_TIMEOUT_MS * 1_000_000L
        val line = StringBuilder()
        while (line.length < MAX_LINE && System.nanoTime() < deadline) {
            val next = input.read()
            if (next < 0 || next == '\n'.code) break
            if (next != '\r'.code) line.append(next.toChar())
        }
        return line.toString().ifEmpty { null }
    }

    /** Closing with unread bytes resets the connection, and some phones then show an error page. */
    private fun drain(input: InputStream) {
        val scrap = ByteArray(1024)
        val deadline = System.nanoTime() + DRAIN_MS * 1_000_000L
        while (System.nanoTime() < deadline) {
            val read = runCatching { input.read(scrap) }.getOrDefault(-1)
            if (read < 0) break
        }
    }

    companion object {
        const val PORT = 4680
        private const val BACKLOG = 4
        private const val MAX_VISITORS = 4
        private const val READ_TIMEOUT_MS = 2_000
        private const val DRAIN_MS = 500
        private const val MAX_LINE = 1_024
    }
}
