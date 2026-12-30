package com.nucdroid.app.nuclei

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.InputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Proxy HTTP lokal kecil yang meng-resolve hostname memakai resolver Android.
 *
 * Binary nuclei adalah build Linux statis. Resolver Go pada build Linux membaca
 * /etc/resolv.conf, yang tidak tersedia untuk aplikasi Android. Dengan mengarahkan
 * -proxy ke loopback ini, koneksi HTTP/HTTPS dan CONNECT tetap memakai DNS Android.
 */
class LocalDnsProxy : Closeable {

    private val running = AtomicBoolean(false)
    private val sockets = ConcurrentHashMap.newKeySet<Socket>()
    private val executor = Executors.newCachedThreadPool { runnable ->
        Thread(runnable, "nucdroid-dns-proxy").apply { isDaemon = true }
    }
    private var serverSocket: ServerSocket? = null

    fun start(): Int? {
        if (running.get()) return serverSocket?.localPort
        return try {
            val socket = ServerSocket()
            socket.reuseAddress = true
            socket.bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 100)
            serverSocket = socket
            running.set(true)
            executor.execute { acceptLoop(socket) }
            socket.localPort
        } catch (_: Exception) {
            runCatching { serverSocket?.close() }
            serverSocket = null
            null
        }
    }

    private fun acceptLoop(server: ServerSocket) {
        while (running.get() && !server.isClosed) {
            try {
                val client = server.accept()
                client.tcpNoDelay = true
                sockets.add(client)
                executor.execute { handleClient(client) }
            } catch (_: SocketException) {
                break
            } catch (_: Exception) {
                if (!running.get()) break
            }
        }
    }

    private fun handleClient(client: Socket) {
        try {
            client.soTimeout = 20_000
            val headerBytes = readHeaderBlock(client.getInputStream()) ?: return
            val headerText = String(headerBytes, Charsets.ISO_8859_1)
            val lines = headerText.split("\r\n").filter { it.isNotEmpty() }
            if (lines.isEmpty()) return
            val requestParts = lines.first().split(" ", limit = 3)
            if (requestParts.size < 3) {
                sendError(client, 400, "Bad Request")
                return
            }
            val method = requestParts[0]
            val target = requestParts[1]
            val version = requestParts[2]
            val headers = lines.drop(1)

            if (method.equals("CONNECT", ignoreCase = true)) {
                handleConnect(client, target)
            } else {
                handleHttp(client, method, target, version, headers)
            }
        } catch (_: Exception) {
        } finally {
            closeQuietly(client)
        }
    }

    private fun handleConnect(client: Socket, target: String) {
        val hostPort = parseHostPort(target, 443)
        if (hostPort == null) {
            sendError(client, 400, "Bad Request")
            return
        }
        val upstream = connectUpstream(hostPort.first, hostPort.second)
        if (upstream == null) {
            sendError(client, 502, "Bad Gateway")
            return
        }
        try {
            client.getOutputStream().write(
                "HTTP/1.1 200 Connection Established\r\nProxy-Agent: NucDroid\r\n\r\n"
                    .toByteArray(Charsets.ISO_8859_1)
            )
            client.getOutputStream().flush()
            relay(client, upstream)
        } catch (_: Exception) {
            closeQuietly(upstream)
            closeQuietly(client)
        }
    }

    private fun handleHttp(
        client: Socket,
        method: String,
        target: String,
        version: String,
        headers: List<String>
    ) {
        val uri = runCatching { URI(target) }.getOrNull()
        val host: String
        val port: Int
        val originPath: String
        if (uri != null && uri.isAbsolute) {
            if (uri.scheme.equals("https", ignoreCase = true)) {
                sendError(client, 400, "Bad Request")
                return
            }
            host = cleanHost(uri.host) ?: run {
                sendError(client, 400, "Bad Request")
                return
            }
            port = if (uri.port > 0) uri.port else 80
            val rawPath = uri.rawPath.takeIf { it.isNotBlank() } ?: "/"
            originPath = rawPath + (uri.rawQuery?.let { "?$it" } ?: "")
        } else {
            val hostHeader = headers.firstOrNull { it.startsWith("Host:", ignoreCase = true) }
                ?.substringAfter(":")
                ?.trim()
                ?: run {
                    sendError(client, 400, "Bad Request")
                    return
                }
            val hostPort = parseHostPort(hostHeader, 80) ?: run {
                sendError(client, 400, "Bad Request")
                return
            }
            host = hostPort.first
            port = hostPort.second
            originPath = target
        }

        val upstream = connectUpstream(host, port)
        if (upstream == null) {
            sendError(client, 502, "Bad Gateway")
            return
        }

        try {
            val filtered = headers.filterNot { header ->
                val name = header.substringBefore(":").trim().lowercase()
                name == "proxy-connection" || name == "connection" || name == "proxy-authorization"
            }.toMutableList()
            if (filtered.none { it.startsWith("Host:", ignoreCase = true) }) {
                filtered.add(0, "Host: $host")
            }
            filtered.add("Connection: close")
            val head = buildString {
                append(method)
                append(' ')
                append(originPath)
                append(' ')
                append(version)
                append("\r\n")
                append(filtered.joinToString("\r\n"))
                append("\r\n\r\n")
            }
            upstream.getOutputStream().write(head.toByteArray(Charsets.ISO_8859_1))
            upstream.getOutputStream().flush()
            relay(client, upstream)
        } catch (_: Exception) {
            closeQuietly(upstream)
            closeQuietly(client)
        }
    }

    private fun connectUpstream(host: String, port: Int): Socket? {
        return try {
            val socket = Socket()
            socket.tcpNoDelay = true
            socket.connect(InetSocketAddress(host, port), 15_000)
            sockets.add(socket)
            socket
        } catch (_: Exception) {
            null
        }
    }

    private fun relay(client: Socket, upstream: Socket) {
        try {
            client.soTimeout = 0
            upstream.soTimeout = 0
        } catch (_: Exception) {
        }
        val upload = Thread({
            try {
                client.getInputStream().copyTo(upstream.getOutputStream(), 16 * 1024)
                upstream.getOutputStream().flush()
                runCatching { upstream.shutdownOutput() }
            } catch (_: Exception) {
                closeQuietly(upstream)
                closeQuietly(client)
            }
        }, "nucdroid-proxy-up").apply { isDaemon = true }
        upload.start()

        try {
            upstream.getInputStream().copyTo(client.getOutputStream(), 16 * 1024)
            client.getOutputStream().flush()
        } catch (_: Exception) {
        } finally {
            closeQuietly(upstream)
            closeQuietly(client)
        }
    }

    private fun readHeaderBlock(input: InputStream): ByteArray? {
        val output = ByteArrayOutputStream()
        var p3 = -1
        var p2 = -1
        var p1 = -1
        while (output.size() < MAX_HEADER_BYTES) {
            val current = input.read()
            if (current < 0) return null
            output.write(current)
            if (p3 == 13 && p2 == 10 && p1 == 13 && current == 10) return output.toByteArray()
            if (p1 == 10 && current == 10) return output.toByteArray()
            p3 = p2
            p2 = p1
            p1 = current
        }
        return null
    }

    private fun sendError(client: Socket, code: Int, reason: String) {
        try {
            val body = "$code $reason"
            val response = "HTTP/1.1 $code $reason\r\n" +
                "Content-Type: text/plain; charset=utf-8\r\n" +
                "Content-Length: ${body.toByteArray().size}\r\n" +
                "Connection: close\r\n\r\n" +
                body
            client.getOutputStream().write(response.toByteArray(Charsets.ISO_8859_1))
            client.getOutputStream().flush()
        } catch (_: Exception) {
        } finally {
            closeQuietly(client)
        }
    }

    private fun parseHostPort(value: String, defaultPort: Int): Pair<String, Int>? {
        val input = value.trim()
        if (input.isEmpty()) return null
        if (input.startsWith("[")) {
            val end = input.indexOf(']')
            if (end <= 1) return null
            val host = input.substring(1, end)
            val rest = input.substring(end + 1)
            val port = if (rest.startsWith(":")) rest.substring(1).toIntOrNull() else defaultPort
            return if (port != null && port in 1..65535) host to port else null
        }
        val firstColon = input.indexOf(':')
        val lastColon = input.lastIndexOf(':')
        if (firstColon > 0 && firstColon == lastColon) {
            val host = input.substring(0, firstColon)
            val port = input.substring(firstColon + 1).toIntOrNull() ?: return null
            return if (port in 1..65535) host to port else null
        }
        return input to defaultPort
    }

    private fun cleanHost(host: String?): String? {
        if (host.isNullOrBlank()) return null
        return host.removePrefix("[").removeSuffix("]")
    }

    private fun closeQuietly(socket: Socket?) {
        if (socket == null) return
        runCatching { socket.close() }
        sockets.remove(socket)
    }

    override fun close() {
        running.set(false)
        runCatching { serverSocket?.close() }
        serverSocket = null
        sockets.toList().forEach { closeQuietly(it) }
        sockets.clear()
        executor.shutdownNow()
    }

    companion object {
        private const val MAX_HEADER_BYTES = 128 * 1024
    }
}
