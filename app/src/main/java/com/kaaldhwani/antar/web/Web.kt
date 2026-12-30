package com.kaaldhwani.antar.web

import com.kaaldhwani.antar.model.StoppedException
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.Inet6Address
import java.net.InetAddress
import java.net.URI
import java.net.URL
import java.net.UnknownHostException

/** The page sends the reader to another site, which needs its own yes. */
class MovedException(val to: String) : IOException("Moved to $to")

/** A web address that passed the rules: https, a public name, nothing hidden in it. */
data class Address(val uri: URI) {
    val site get() = siteOf(uri.host)
    override fun toString() = uri.toString()

    companion object {
        private const val MAX_LETTERS = 300
        private const val MAX_QUERY = 200
        private val github = setOf("api.github.com", "codeload.github.com", "raw.githubusercontent.com")
        private val name = Regex("""([a-z0-9]([a-z0-9-]*[a-z0-9])?\.)+[a-z][a-z0-9-]*[a-z0-9]""")

        /** Reads an address as people write it: without "https://" too, and with the sentence's full stop after it. */
        fun parse(text: String): Address {
            var s = text.trim().trim('<', '>', '"', '\'', '`').trimEnd('.', ',', ')', ';')
            if ("://" !in s) s = "https://$s"
            if (s.startsWith("http://")) s = "https://" + s.removePrefix("http://")
            if (s.length > MAX_LETTERS) throw IOException("That address is too long.")
            val uri = try {
                URI(s.replace(" ", "%20"))
            } catch (e: java.net.URISyntaxException) {
                throw IOException("That is not a web address.", e)
            }
            val host = uri.host?.lowercase() ?: throw IOException("That is not a web address.")
            if (uri.scheme != "https" || uri.userInfo != null || uri.port !in setOf(-1, 443) || !name.matches(host) ||
                listOf(".local", ".internal", ".localhost", ".lan", ".home").any { host.endsWith(it) }
            ) {
                throw IOException("Antar opens only public https pages.")
            }
            // Room enough for real pages, not for carrying a conversation out.
            if ((uri.rawQuery?.length ?: 0) > MAX_QUERY) throw IOException("That address carries too much with it.")
            // Built from the raw parts: decoding them would turn a "%26" inside a search into a real "&".
            val query = uri.rawQuery?.let { "?$it" }.orEmpty()
            return Address(URI(URI("https://$host${uri.rawPath.orEmpty().ifEmpty { "/" }}$query").toASCIIString()))
        }

        fun siteOf(host: String): String {
            val h = host.lowercase().removePrefix("www.")
            return when {
                h in github -> "github.com"
                h.endsWith(".wikipedia.org") -> "wikipedia.org"
                else -> h
            }
        }
    }
}

/** The site answered, but not with what was asked for. */
class RefusedException(val code: Int, message: String) : IOException(message)

data class Page(val address: Address, val type: String, val bytes: ByteArray)

/**
 * Antar's only way to the internet besides the model's own download. It fetches one address at a time, sends nothing
 * about the person or the chat but the words they allowed, keeps no cookies, and works only while the switch is on:
 * [isOn] is asked at every hop.
 */
class Web(
    private val isOn: () -> Boolean,
    private val resolve: (String) -> List<InetAddress> = { InetAddress.getAllByName(it).toList() },
    private val connect: (URL) -> HttpURLConnection = { it.openConnection() as HttpURLConnection }
) {
    fun page(address: Address, keepGoing: () -> Boolean): Page = open(address, keepGoing) { at, conn ->
        val type = conn.contentType.orEmpty().substringBefore(';').trim().lowercase()
        if (type.isNotEmpty() && !type.startsWith("text/") && readable.none { it in type }) {
            throw IOException("That is not a page with text ($type).")
        }
        val out = java.io.ByteArrayOutputStream()
        copy(conn.inputStream, MAX_PAGE, keepGoing, {}) { b, n -> out.write(b, 0, n) }
        Page(at, type, out.toByteArray())
    }

    fun download(address: Address, to: File, max: Long, keepGoing: () -> Boolean, onBytes: (Long) -> Unit) =
        open(address, keepGoing) { _, conn ->
            to.outputStream().use { out ->
                copy(conn.inputStream, max, keepGoing, onBytes) { b, n -> out.write(b, 0, n) }
            }
        }

    /** Sends [body] to a service Antar itself chose: never to an address from the model or a page. */
    fun post(address: Address, body: String, header: Pair<String, String>?, keepGoing: () -> Boolean): String =
        open(address, keepGoing, { conn ->
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            conn.setRequestProperty("Accept", "application/json, text/event-stream")
            header?.let { (name, value) -> conn.setRequestProperty(name, value) }
            conn.outputStream.use { it.write(body.toByteArray()) }
        }, mayMove = false) { _, conn ->
            val out = java.io.ByteArrayOutputStream()
            copy(conn.inputStream, MAX_PAGE, keepGoing, {}) { b, n -> out.write(b, 0, n) }
            out.toByteArray().decodeToString()
        }

    private fun <T> open(
        start: Address,
        keepGoing: () -> Boolean,
        send: (HttpURLConnection) -> Unit = {},
        mayMove: Boolean = true,
        use: (Address, HttpURLConnection) -> T
    ): T {
        var at = start
        repeat(MAX_HOPS) {
            if (!isOn()) throw IOException("Internet is switched off in Antar.")
            if (!keepGoing()) throw StoppedException()
            val conn = try {
                if (resolve(at.uri.host).any(::isPrivate)) throw IOException("Antar opens only public https pages.")
                connect(at.uri.toURL())
            } catch (e: UnknownHostException) {
                throw IOException("${at.uri.host} could not be found. Check the connection and the address.", e)
            }
            try {
                conn.instanceFollowRedirects = false
                conn.connectTimeout = TIMEOUT_MS
                conn.readTimeout = TIMEOUT_MS
                conn.setRequestProperty("User-Agent", "Mozilla/5.0 (compatible; Antar)")
                send(conn)
                val code = conn.responseCode
                when (code) {
                    HttpURLConnection.HTTP_OK -> return use(at, conn)

                    301, 302, 303, 307, 308 -> {
                        if (!mayMove) throw IOException("${start.site} has moved. Antar needs an update.")
                        val to =
                            conn.getHeaderField("Location") ?: throw IOException("The page moved without saying where.")
                        val next = Address.parse(at.uri.resolve(to).toString())
                        if (next.site != start.site) throw MovedException(next.toString())
                        at = next
                    }

                    404 -> throw IOException("${start.site} has nothing at that address.")

                    401, 403, 429 -> throw RefusedException(
                        code,
                        "${start.site} did not let Antar in, or was asked too often. Try later."
                    )

                    else -> throw IOException("${start.site} answered with error $code.")
                }
            } finally {
                conn.disconnect()
            }
        }
        throw IOException("The page kept moving.")
    }

    private fun copy(
        from: InputStream,
        max: Long,
        keepGoing: () -> Boolean,
        onBytes: (Long) -> Unit,
        write: (ByteArray, Int) -> Unit
    ) = from.use {
        val buf = ByteArray(1 shl 16)
        var total = 0L
        while (true) {
            val n = it.read(buf)
            if (n < 0) break
            total += n
            if (total > max) throw IOException("That is too big. The limit is ${max / 1_000_000} MB.")
            if (!keepGoing() || !isOn()) throw StoppedException()
            write(buf, n)
            onBytes(total)
        }
    }

    companion object {
        private const val MAX_HOPS = 5
        private const val MAX_PAGE = 3_000_000L
        private const val TIMEOUT_MS = 20_000
        private val readable = listOf("json", "xml", "javascript")

        /** Addresses inside the phone or the home network: a page must not reach those through Antar. */
        fun isPrivate(a: InetAddress) = a.isLoopbackAddress || a.isAnyLocalAddress || a.isLinkLocalAddress ||
            a.isSiteLocalAddress || a.isMulticastAddress ||
            (a is Inet6Address && (a.address[0].toInt() and 0xfe) == 0xfc) ||
            (a.address.size == 4 && a.address[0].toInt() == 100 && (a.address[1].toInt() and 0xc0) == 64)
    }
}
