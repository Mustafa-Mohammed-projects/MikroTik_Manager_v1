package com.mikrotik.manager.data.api

import android.annotation.SuppressLint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

/** Base class of every error raised by the API client (is an IOException). */
open class MikroTikException(message: String) : IOException(message)

/** A `!trap` reply: the router understood the command but refused / failed it. */
class MikroTikTrapException(message: String, val category: Int?) : MikroTikException(message)

/** Login failed. */
class MikroTikAuthException(message: String) : MikroTikException(message)

/** One row of an API reply: attribute name -> value. */
typealias Row = Map<String, String>

/** A parsed reply sentence. */
private data class Sentence(val type: String, val attrs: Map<String, String>)

/**
 * RouterOS API client (v6 and v7) over a plain socket (8728) or TLS (8729).
 *
 * Protocol summary
 *  - Everything is a *sentence*: a list of *words* terminated by an empty word.
 *  - A word is prefixed by its length, encoded in 1..5 bytes (see [writeLength]).
 *  - Replies: `!re` (row), `!done` (end), `!trap` (error), `!fatal` (connection closed),
 *    `!empty` (v7.18+: empty result, followed by `!done`).
 *  - Login: v6.43+/v7 send `/login =name= =password=` in one go (plain).
 *    Older v6 (<6.43) answer with `=ret=<challenge>` and expect an MD5 response.
 *    Both are handled.
 *
 * One command is in flight at a time ([lock]); the socket is closed on any I/O failure so
 * the next call can reconnect cleanly.
 */
class MikroTikApiClient(
    private val host: String,
    private val port: Int,
    private val useSsl: Boolean,
    private val trustSelfSigned: Boolean = true,
    private val connectTimeoutMs: Int = 8_000,
    private val readTimeoutMs: Int = 15_000
) : Closeable {

    private var socket: Socket? = null
    private var input: InputStream? = null
    private var output: OutputStream? = null
    private val lock = Mutex()

    val isConnected: Boolean
        get() = socket?.let { it.isConnected && !it.isClosed } == true

    // ---------------------------------------------------------------- connect / login

    suspend fun connect(username: String, password: String) = withContext(Dispatchers.IO) {
        lock.withLock {
            closeQuietly()
            val raw = Socket()
            try {
                raw.connect(InetSocketAddress(host, port), connectTimeoutMs)
                raw.tcpNoDelay = true
                raw.soTimeout = readTimeoutMs
                val s: Socket = if (useSsl) {
                    val factory = if (trustSelfSigned) trustAllFactory()
                    else SSLSocketFactory.getDefault() as SSLSocketFactory
                    val ssl = factory.createSocket(raw, host, port, true) as SSLSocket
                    ssl.useClientMode = true
                    ssl.startHandshake()
                    ssl
                } else raw
                socket = s
                input = BufferedInputStream(s.getInputStream())
                output = BufferedOutputStream(s.getOutputStream())
                login(username, password)
            } catch (e: Exception) {
                closeQuietly()
                try { raw.close() } catch (_: Exception) {}
                throw e
            }
        }
    }

    private fun login(username: String, password: String) {
        val first = try {
            executeLocked(listOf("/login", "=name=$username", "=password=$password"), readTimeoutMs)
        } catch (e: MikroTikTrapException) {
            throw MikroTikAuthException(e.message ?: "Invalid user name or password")
        }
        // Legacy (RouterOS < 6.43): router returns a hex challenge in =ret=
        val challenge = first.firstOrNull()?.get("ret") ?: return
        val md = MessageDigest.getInstance("MD5")
        md.update(0.toByte())
        md.update(password.toByteArray(Charsets.UTF_8))
        md.update(hexToBytes(challenge))
        val response = "00" + md.digest().joinToString("") { "%02x".format(it.toInt() and 0xFF) }
        try {
            executeLocked(listOf("/login", "=name=$username", "=response=$response"), readTimeoutMs)
        } catch (e: MikroTikTrapException) {
            throw MikroTikAuthException(e.message ?: "Invalid user name or password")
        }
    }

    // ---------------------------------------------------------------- public command API

    /**
     * Runs a command and returns all `!re` rows (plus the `!done` attributes, e.g. `ret`, when present).
     *
     * @param command   e.g. `/ip/hotspot/active/print`
     * @param params    sent as `=key=value`
     * @param queries   sent as-is, e.g. `?name=abc`, `?comment=foo`
     * @param proplist  comma separated property list to reduce payload
     * @throws MikroTikTrapException when the router replies with `!trap`
     */
    suspend fun execute(
        command: String,
        params: Map<String, String> = emptyMap(),
        queries: List<String> = emptyList(),
        proplist: String? = null,
        timeoutMs: Int = readTimeoutMs
    ): List<Row> = withContext(Dispatchers.IO) {
        val words = ArrayList<String>(2 + params.size + queries.size)
        words += command
        params.forEach { (k, v) -> words += "=$k=$v" }
        if (proplist != null) words += "=.proplist=$proplist"
        words += queries
        lock.withLock { executeLocked(words, timeoutMs) }
    }

    /** `print` helper that returns rows of a menu path (`/ip/hotspot/user`). */
    suspend fun print(
        path: String,
        queries: List<String> = emptyList(),
        proplist: String? = null,
        timeoutMs: Int = readTimeoutMs
    ): List<Row> = execute("$path/print", emptyMap(), queries, proplist, timeoutMs)

    /** `print count-only` helper. */
    suspend fun count(path: String, queries: List<String> = emptyList()): Int =
        execute("$path/print", mapOf("count-only" to ""), queries)
            .firstOrNull()?.get("ret")?.toIntOrNull() ?: 0

    override fun close() {
        closeQuietly()
    }

    // ---------------------------------------------------------------- core

    private fun executeLocked(words: List<String>, timeoutMs: Int): List<Row> {
        val s = socket ?: throw MikroTikException("Not connected")
        try {
            s.soTimeout = timeoutMs
            writeSentence(words)
            val rows = ArrayList<Row>()
            var trap: MikroTikTrapException? = null
            loop@ while (true) {
                val sentence = readSentence()
                when (sentence.type) {
                    "!re" -> rows += sentence.attrs
                    "!done" -> {
                        if (sentence.attrs.isNotEmpty()) rows += sentence.attrs
                        break@loop
                    }
                    "!trap" -> trap = MikroTikTrapException(
                        sentence.attrs["message"] ?: "Unknown error",
                        sentence.attrs["category"]?.toIntOrNull()
                    )
                    "!fatal" -> {
                        closeQuietly()
                        throw MikroTikException(sentence.attrs["message"] ?: "Connection closed by router")
                    }
                    else -> { /* !empty and unknown replies are ignored */ }
                }
            }
            trap?.let { throw it }
            return rows
        } catch (e: MikroTikException) {
            throw e
        } catch (e: IOException) {
            // timeouts / resets leave the stream out of sync: drop the connection
            closeQuietly()
            throw e
        }
    }

    private fun writeSentence(words: List<String>) {
        val out = output ?: throw MikroTikException("Not connected")
        for (w in words) {
            val bytes = w.toByteArray(Charsets.UTF_8)
            writeLength(out, bytes.size)
            out.write(bytes)
        }
        out.write(0)
        out.flush()
    }

    private fun readSentence(): Sentence {
        val words = ArrayList<String>()
        while (true) {
            val len = readLength()
            if (len == 0) break
            words += String(readFully(len), Charsets.UTF_8)
        }
        if (words.isEmpty()) return Sentence("", emptyMap())
        val type = words[0]
        val attrs = LinkedHashMap<String, String>()
        for (i in 1 until words.size) {
            val w = words[i]
            when {
                w.startsWith("=") -> {
                    val eq = w.indexOf('=', 1)
                    if (eq > 0) attrs[w.substring(1, eq)] = w.substring(eq + 1)
                    else attrs[w.substring(1)] = ""
                }
                w.startsWith(".tag=") -> { /* ignored */ }
                type == "!fatal" -> attrs["message"] = w
            }
        }
        return Sentence(type, attrs)
    }

    // ---------------------------------------------------------------- length encoding

    private fun writeLength(out: OutputStream, len: Int) {
        when {
            len < 0x80 -> out.write(len)
            len < 0x4000 -> {
                val v = len or 0x8000
                out.write(v shr 8); out.write(v)
            }
            len < 0x200000 -> {
                val v = len or 0xC00000
                out.write(v shr 16); out.write(v shr 8); out.write(v)
            }
            len < 0x10000000 -> {
                val v = len or 0xE0000000.toInt()
                out.write(v ushr 24); out.write(v shr 16); out.write(v shr 8); out.write(v)
            }
            else -> {
                out.write(0xF0)
                out.write(len ushr 24); out.write(len shr 16); out.write(len shr 8); out.write(len)
            }
        }
    }

    private fun readLength(): Int {
        val b = readByte()
        return when {
            b and 0x80 == 0 -> b
            b and 0xC0 == 0x80 -> ((b and 0x3F) shl 8) or readByte()
            b and 0xE0 == 0xC0 -> {
                val b2 = readByte(); val b3 = readByte()
                ((b and 0x1F) shl 16) or (b2 shl 8) or b3
            }
            b and 0xF0 == 0xE0 -> {
                val b2 = readByte(); val b3 = readByte(); val b4 = readByte()
                ((b and 0x0F) shl 24) or (b2 shl 16) or (b3 shl 8) or b4
            }
            b == 0xF0 -> {
                val b1 = readByte(); val b2 = readByte(); val b3 = readByte(); val b4 = readByte()
                (b1 shl 24) or (b2 shl 16) or (b3 shl 8) or b4
            }
            else -> throw MikroTikException("Protocol error: bad length byte $b")
        }
    }

    private fun readByte(): Int {
        val v = (input ?: throw MikroTikException("Not connected")).read()
        if (v < 0) throw IOException("Connection closed by router")
        return v
    }

    private fun readFully(len: Int): ByteArray {
        val inp = input ?: throw MikroTikException("Not connected")
        val buf = ByteArray(len)
        var off = 0
        while (off < len) {
            val n = inp.read(buf, off, len - off)
            if (n < 0) throw IOException("Connection closed by router")
            off += n
        }
        return buf
    }

    // ---------------------------------------------------------------- helpers

    private fun closeQuietly() {
        try { socket?.close() } catch (_: Exception) {}
        socket = null
        input = null
        output = null
    }

    private fun hexToBytes(hex: String): ByteArray {
        val out = ByteArray(hex.length / 2)
        for (i in out.indices) {
            out[i] = hex.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
        return out
    }

    /**
     * Routers ship with self-signed certificates (or none: ADH on old v6), so by default the
     * certificate is not validated. The traffic is still encrypted. Turn this off per router
     * when a real certificate is installed.
     */
    @SuppressLint("CustomX509TrustManager", "TrustAllX509TrustManager")
    private fun trustAllFactory(): SSLSocketFactory {
        val tm = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<X509Certificate>?, authType: String?) {}
            override fun checkServerTrusted(chain: Array<X509Certificate>?, authType: String?) {}
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }
        val ctx = SSLContext.getInstance("TLS")
        ctx.init(null, arrayOf<TrustManager>(tm), SecureRandom())
        return ctx.socketFactory
    }
}
