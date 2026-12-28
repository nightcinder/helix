package com.onyxlens.helix.tailnet

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.GeneralName
import org.bouncycastle.asn1.x509.GeneralNames
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.math.BigInteger
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.cert.X509Certificate
import java.util.Base64
import java.util.Date
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.ExtendedSSLSession
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

internal class FakeHomeTailnet(
    override val hasHomeHost: Boolean = true,
    var resolution: HomeForwardResolution = HomeForwardResolution.Ready(0),
) : HomeTailnetAccess {
    override val state: StateFlow<TailnetStatus> = MutableStateFlow(TailnetStatus(state = "Running"))
    var startedCount = 0

    /** One-shot message from a failed relay dial after a good check; it also marks the check failed. */
    var relayFailureMessage: String? = null

    override fun ensureStarted(retryOnError: Boolean) {
        startedCount++
    }

    override fun awaitHomeForwardPort(timeoutMs: Long): HomeForwardResolution = resolution

    override val currentHomeForwardPort: Int?
        get() = (resolution as? HomeForwardResolution.Ready)?.localPort

    override fun onNetworkChanged() = Unit

    override fun noteHomeRelayFailure(): String? {
        val message = relayFailureMessage ?: return null
        relayFailureMessage = null
        resolution = HomeForwardResolution.Unavailable(message)
        return message
    }
}

internal data class CertBundle(
    val serverSslContext: SSLContext,
    val clientSslContext: SSLContext,
    val trustManager: X509TrustManager,
)

internal fun generateSelfSignedCert(vararg dnsNames: String): CertBundle {
    val keyPair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
    val now = System.currentTimeMillis()
    val subject = X500Name("CN=${dnsNames.first()}")
    val builder = JcaX509v3CertificateBuilder(
        subject,
        BigInteger.valueOf(now),
        Date(now - 60_000L),
        Date(now + 86_400_000L),
        subject,
        keyPair.public,
    )
    val san = GeneralNames(dnsNames.map { GeneralName(GeneralName.dNSName, it) }.toTypedArray())
    builder.addExtension(Extension.subjectAlternativeName, false, san)
    val signer = JcaContentSignerBuilder("SHA256WithRSA").build(keyPair.private)
    val cert: X509Certificate = JcaX509CertificateConverter().getCertificate(builder.build(signer))

    val password = "changeit".toCharArray()
    val serverKs = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
        load(null, password)
        setKeyEntry("server", keyPair.private, password, arrayOf(cert))
    }
    val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply {
        init(serverKs, password)
    }
    val serverCtx = SSLContext.getInstance("TLS").apply { init(kmf.keyManagers, null, null) }

    val clientKs = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
        load(null, password)
        setCertificateEntry("ca", cert)
    }
    val tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply {
        init(clientKs)
    }
    val tm = tmf.trustManagers.filterIsInstance<X509TrustManager>().first()
    val clientCtx = SSLContext.getInstance("TLS").apply { init(null, arrayOf(tm), null) }
    return CertBundle(serverCtx, clientCtx, tm)
}

/** Minimal TLS HTTP/1.1 + WebSocket-upgrade test server that captures TLS SNI and Host headers. */
internal class TlsEchoServer(bundle: CertBundle) : AutoCloseable {
    private val serverSocket = bundle.serverSslContext.serverSocketFactory
        .createServerSocket(0, 16, InetAddress.getLoopbackAddress()) as SSLServerSocket
    val port: Int = serverSocket.localPort
    val requestsServed = AtomicInteger(0)
    val lastSni = AtomicReference<String?>(null)
    val lastHost = AtomicReference<String?>(null)
    @Volatile
    private var closed = false

    private val acceptThread = Thread {
        while (!closed) {
            val client = try {
                serverSocket.accept() as SSLSocket
            } catch (_: IOException) {
                break
            }
            Thread { handleClient(client) }.apply { isDaemon = true }.start()
        }
    }.apply {
        isDaemon = true
        start()
    }

    private fun handleClient(socket: SSLSocket) {
        socket.use { s ->
            try {
                s.startHandshake()
                val sni = (s.session as? ExtendedSSLSession)
                    ?.requestedServerNames
                    ?.filterIsInstance<SNIHostName>()
                    ?.firstOrNull()
                    ?.asciiName
                lastSni.set(sni)
                val reader = BufferedReader(InputStreamReader(s.inputStream))
                val requestLine = reader.readLine() ?: return
                val headers = linkedMapOf<String, String>()
                generateSequence { reader.readLine() }
                    .takeWhile { it.isNotEmpty() }
                    .forEach { line ->
                        val idx = line.indexOf(':')
                        if (idx > 0) {
                            headers[line.substring(0, idx).trim().lowercase()] = line.substring(idx + 1).trim()
                        }
                    }
                requestsServed.incrementAndGet()
                lastHost.set(headers["host"])
                val wsKey = headers["sec-websocket-key"]
                val out = s.outputStream
                if (wsKey != null && requestLine.startsWith("GET ")) {
                    val accept = Base64.getEncoder().encodeToString(
                        MessageDigest.getInstance("SHA-1")
                            .digest((wsKey + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").toByteArray()),
                    )
                    val upgrade = listOf(
                        "HTTP/1.1 101 Switching Protocols",
                        "Upgrade: websocket",
                        "Connection: Upgrade",
                        "Sec-WebSocket-Accept: $accept",
                    ).joinToString("\r\n", postfix = "\r\n\r\n")
                    out.write(upgrade.toByteArray())
                    out.flush()
                    s.soTimeout = 5_000
                    serveWebSocket(s.inputStream, out)
                } else {
                    val body = "sni=$sni host=${headers["host"]}".toByteArray()
                    val resp = listOf(
                        "HTTP/1.1 200 OK",
                        "Content-Length: ${body.size}",
                        "Connection: close",
                    ).joinToString("\r\n", postfix = "\r\n\r\n")
                    out.write(resp.toByteArray())
                    out.write(body)
                    out.flush()
                }
            } catch (_: IOException) {
                // Handshake rejection (expected in wrong-cert test) or client close.
            }
        }
    }

    private fun serveWebSocket(input: InputStream, out: OutputStream) {
        var open = true
        while (open) {
            val b0 = readFrameByte(input)
            val b1 = readFrameByte(input)
            val opcode = b0 and 0x0f
            val masked = (b1 and 0x80) != 0
            val payload = readPayload(input, b1 and 0x7f, masked)
            when (opcode) {
                0x8 -> { // close: echo the close frame so the client completes the closing handshake
                    val reply = if (payload.size in 2..125) payload else byteArrayOf(0x03, 0xe8.toByte())
                    writeFrame(out, 0x88, reply)
                    open = false
                }
                0x9 -> writeFrame(out, 0x8a, payload) // ping: answer with pong
            }
        }
    }

    private fun readPayload(input: InputStream, shortLength: Int, masked: Boolean): ByteArray {
        val length = when (shortLength) {
            126 -> (readFrameByte(input) shl 8) or readFrameByte(input)
            127 -> {
                var value = 0L
                repeat(8) { value = (value shl 8) or readFrameByte(input).toLong() }
                if (value < 0 || value > 1 shl 20) throw IOException("WebSocket frame too large.")
                value.toInt()
            }
            else -> shortLength
        }
        val mask = if (masked) ByteArray(4) { readFrameByte(input).toByte() } else null
        val payload = ByteArray(length)
        var read = 0
        while (read < payload.size) {
            val n = input.read(payload, read, payload.size - read)
            if (n == -1) throw IOException("Unexpected end of WebSocket frame.")
            read += n
        }
        if (mask != null) {
            for (i in payload.indices) {
                payload[i] = (payload[i].toInt() xor mask[i % 4].toInt()).toByte()
            }
        }
        return payload
    }

    private fun writeFrame(out: OutputStream, opcode: Int, payload: ByteArray) {
        out.write(opcode)
        out.write(payload.size)
        out.write(payload)
        out.flush()
    }

    private fun readFrameByte(input: InputStream): Int {
        val b = input.read()
        if (b == -1) throw IOException("Unexpected end of WebSocket frame.")
        return b
    }

    override fun close() {
        closed = true
        runCatching { serverSocket.close() }
        acceptThread.interrupt()
    }
}

/** Raw L4 TCP loopback relay mirroring tsnet/forward.go's TCP byte pipe. */
internal class LoopbackTcpRelay(private val targetPort: Int) : AutoCloseable {
    private val serverSocket = ServerSocket(0, 16, InetAddress.getLoopbackAddress())
    val port: Int = serverSocket.localPort
    val acceptedConnections = AtomicInteger(0)
    @Volatile
    private var closed = false

    private val acceptThread = Thread {
        while (!closed) {
            val local = try {
                serverSocket.accept()
            } catch (_: IOException) {
                break
            }
            acceptedConnections.incrementAndGet()
            Thread { pipe(local) }.apply { isDaemon = true }.start()
        }
    }.apply {
        isDaemon = true
        start()
    }

    private fun pipe(local: Socket) {
        local.use { l ->
            val remote = try {
                Socket(InetAddress.getLoopbackAddress(), targetPort)
            } catch (_: IOException) {
                return
            }
            remote.use { r ->
                val t = Thread {
                    runCatching { l.inputStream.copyTo(r.outputStream) }
                    runCatching { r.shutdownOutput() }
                }.apply { isDaemon = true; start() }
                runCatching { r.inputStream.copyTo(l.outputStream) }
                runCatching { l.shutdownOutput() }
                t.join(1_000)
            }
        }
    }

    override fun close() {
        closed = true
        runCatching { serverSocket.close() }
        acceptThread.interrupt()
    }
}
