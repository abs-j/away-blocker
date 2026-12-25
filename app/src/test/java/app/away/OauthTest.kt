package app.away

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.interfaces.RSAPublicKey
import kotlin.concurrent.thread

class OauthTest {
    @Test fun challengeMatchesTheRfcExample() =
        assertEquals("E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM", Oauth.challenge("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"))

    @Test fun onlyAcceptsAGoodSignature() {
        val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val body = Oauth.encode("{}".toByteArray()) + "." + Oauth.encode("{\"a\":1}".toByteArray())
        val sig = Signature.getInstance("SHA256withRSA").run { initSign(pair.private); update(body.toByteArray()); sign() }
        val pub = pair.public as RSAPublicKey
        val n = Oauth.encode(pub.modulus.toByteArray())
        val e = Oauth.encode(pub.publicExponent.toByteArray())
        val jwt = body + "." + Oauth.encode(sig)
        assertTrue(Oauth.signed(jwt, n, e))
        assertFalse(Oauth.signed(jwt.replaceFirst(".", ".A"), n, e))
        assertFalse(Oauth.signed("a.b", n, e))
    }

    @Test fun waitsForItsOwnReply() {
        Oauth.listen().use { server ->
            val codes = IntArray(3)
            val browser = thread {
                listOf("/favicon.ico", "/auth/callback?code=bad&state=wrong", "/auth/callback?code=a%2Bb&state=right&client_id=oaiapp_1").forEachIndexed { i, path ->
                    codes[i] = (URL("http://127.0.0.1:${server.localPort}$path").openConnection() as HttpURLConnection).responseCode
                }
            }
            val got = Oauth.receive(server, "right", 5000)
            browser.join()
            assertEquals("a+b", got["code"])
            assertEquals("oaiapp_1", got["client_id"])
            assertArrayEquals(intArrayOf(404, 404, 200), codes)
            assertThrows(SocketTimeoutException::class.java) { Oauth.receive(server, "right", 50) }
        }
    }
}
