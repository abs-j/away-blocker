package app.away

import java.io.IOException
import java.math.BigInteger
import java.net.BindException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketTimeoutException
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.Signature
import java.security.spec.RSAPublicKeySpec
import java.util.Base64

/** The parts of signing in that need no Android classes, so they can be unit tested. */
object Oauth {
    const val PATH = "/auth/callback"

    fun encode(b: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(b)
    fun decode(s: String): ByteArray = Base64.getUrlDecoder().decode(s)
    fun token(bytes: Int): String = encode(ByteArray(bytes).also { SecureRandom().nextBytes(it) })
    fun challenge(verifier: String): String =
        encode(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)))

    fun form(vararg pairs: Pair<String, String>): String =
        pairs.joinToString("&") { (k, v) -> k + "=" + URLEncoder.encode(v, "UTF-8") }

    fun query(s: String): Map<String, String> = s.split("&").filter { it.indexOf('=') > 0 }.associate {
        URLDecoder.decode(it.substringBefore('='), "UTF-8") to URLDecoder.decode(it.substringAfter('='), "UTF-8")
    }

    /** Checks an RS256 signature. The caller still has to check the claims. */
    fun signed(jwt: String, n: String, e: String): Boolean {
        val p = jwt.split(".")
        if (p.size != 3) return false
        val key = KeyFactory.getInstance("RSA").generatePublic(RSAPublicKeySpec(BigInteger(1, decode(n)), BigInteger(1, decode(e))))
        return Signature.getInstance("SHA256withRSA").run {
            initVerify(key)
            update("${p[0]}.${p[1]}".toByteArray(Charsets.US_ASCII))
            verify(decode(p[2]))
        }
    }

    fun listen(): ServerSocket {
        val here = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))
        return try { ServerSocket(1455, 4, here) } catch (busy: BindException) { ServerSocket(0, 4, here) }
    }

    /** Waits for the browser to come back with our [state]. Anything else that connects is turned away. */
    fun receive(server: ServerSocket, state: String, ms: Long): Map<String, String> {
        val end = System.nanoTime() + ms * 1_000_000
        while (true) {
            val left = (end - System.nanoTime()) / 1_000_000
            if (left <= 0) throw SocketTimeoutException()
            server.soTimeout = left.toInt().coerceAtLeast(1)
            try {
                server.accept().use { s ->
                    s.soTimeout = 3000
                    val parts = s.getInputStream().bufferedReader(Charsets.US_ASCII).readLine()?.split(" ").orEmpty()
                    val q = if (parts.size > 1 && parts[0] == "GET" && parts[1].startsWith("$PATH?")) query(parts[1].substringAfter('?')) else emptyMap()
                    val ours = q["state"] == state
                    val text = when {
                        !ours -> "This page is not part of a sign-in."
                        "code" in q -> "Almost done. Go back to Away to finish."
                        else -> "Sign-in was cancelled. You can go back to Away."
                    }
                    val body = ("<!doctype html><meta name=viewport content='width=device-width'><title>Away</title>" +
                        "<body style='background:#0a0f1c;color:#e9eef5;font:500 22px sans-serif;padding:60px 26px'>$text").toByteArray()
                    s.getOutputStream().apply {
                        write(
                            ("HTTP/1.1 ${if (ours) "200 OK" else "404 Not Found"}\r\nContent-Type: text/html; charset=utf-8\r\n" +
                                "Cache-Control: no-store\r\nReferrer-Policy: no-referrer\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n")
                                .toByteArray(Charsets.US_ASCII),
                        )
                        write(body)
                        flush()
                    }
                    if (ours) return q
                }
            } catch (slow: SocketTimeoutException) {
                // The loop checks whether time is up.
            } catch (malformed: IllegalArgumentException) {
                // Not our browser.
            } catch (dropped: IOException) {
                if (server.isClosed) throw dropped
            }
        }
    }
}
