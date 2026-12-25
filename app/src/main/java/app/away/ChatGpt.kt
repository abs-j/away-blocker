package app.away

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.ServerSocket
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import java.util.UUID

/**
 * Sign in with ChatGPT, and requests that use the owner's own plan. Follows OpenAI's flow for locally run apps:
 * developers.openai.com/siwc/token-sharing-open-source. There is no API key and no Away server.
 */
object ChatGpt {
    private const val ISSUER = "https://auth.openai.com"
    private const val TOKENS = "$ISSUER/api/accounts/oauth/token"
    private const val API = "https://api.openai.com/v1"
    private const val USE = "chatgpt.tokens.use.direct"
    private const val SCOPE = "openid profile email offline_access resource.invoke $USE"
    const val AGAIN = "Sign in to ChatGPT again"

    data class Model(val slug: String, val name: String, val effort: String)

    private val main = Handler(Looper.getMainLooper())
    @Volatile private var server: ServerSocket? = null

    private fun load(): JSONObject = Prefs.chatGpt.let { if (it.isEmpty()) JSONObject() else JSONObject(it) }

    /** Opens the browser and waits for it to come back. [done] gets "" or a problem; nothing if replaced by a new attempt. */
    fun signIn(ctx: Context, done: (String) -> Unit) {
        val app = ctx.applicationContext
        cancel()
        Thread {
            var problem: String? = ""
            var mine: ServerSocket? = null
            try {
                val saved = load()
                if (!saved.has("host")) {
                    saved.put("host", "urn:uuid:" + UUID.randomUUID())
                    Prefs.chatGpt = saved.toString()
                }
                val socket = Oauth.listen().also { mine = it; server = it }
                val state = Oauth.token(24)
                val nonce = Oauth.token(24)
                val verifier = Oauth.token(48)
                val known = saved.optString("client")
                val back = "http://127.0.0.1:${socket.localPort}${Oauth.PATH}"
                val q = mutableListOf(
                    "client_id" to known.ifEmpty { "dynamic_agent_client" }, "ext_agent_host_id" to saved.getString("host"),
                    "response_type" to "code", "redirect_uri" to back, "scope" to SCOPE, "resource" to API,
                    "state" to state, "nonce" to nonce, "code_challenge_method" to "S256", "code_challenge" to Oauth.challenge(verifier),
                )
                if (known.isEmpty()) q += "agent_name_hint" to "Away" else if (saved.has("email")) q += "login_hint" to saved.getString("email")
                val url = "$ISSUER/api/accounts/authorize?" + Oauth.form(*q.toTypedArray())
                main.post { if (!browse(app, url)) { cancel(); done("No browser found to sign in with") } }

                val reply = Oauth.receive(socket, state, 300_000)
                reply["error"]?.let { throw IOException(if (it == "access_denied") "Sign-in was cancelled" else "ChatGPT sign-in failed: $it") }
                if (reply["iss"] != null && reply["iss"] != ISSUER) throw IOException("The sign-in reply was not from OpenAI")
                val client = reply["client_id"] ?: known
                val code = reply["code"]
                if (client.isEmpty() || client == "dynamic_agent_client" || code == null) throw IOException("ChatGPT did not finish the sign-in")
                if (known.isNotEmpty() && client != known) throw IOException("ChatGPT returned a different registration")
                val t = post(
                    TOKENS,
                    Oauth.form(
                        "grant_type" to "authorization_code", "client_id" to client, "code" to code,
                        "code_verifier" to verifier, "redirect_uri" to back, "resource" to API,
                    ),
                )
                val who = verify(t.getString("id_token"), client, nonce)
                if (saved.has("sub") && saved.getString("sub") != who.getString("sub")) {
                    throw IOException("That is a different ChatGPT account. Sign out and forget the old one first")
                }
                if (USE !in t.optString("scope").split(" ")) throw IOException("ChatGPT plan use was not allowed. Sign in again and allow it")
                saved.put("client", client).put("sub", who.getString("sub")).put("email", who.optString("email", "your account"))
                keep(saved, t)
                synchronized(this) {
                    Prefs.chatGpt = saved.toString()
                    Prefs.chatModel = null
                    Prefs.chatEmail = saved.getString("email")
                }
                if (Prefs.myName == null) Prefs.myName = who.optString("name").trim().substringBefore(' ')
                loadModels(saved.getString("access"))
            } catch (e: Exception) {
                problem = if (mine?.isClosed == true) null else explain(e)
            } finally {
                runCatching { mine?.close() }
                if (server === mine) server = null
            }
            problem?.let { p -> main.post { done(p) } }
        }.start()
    }

    fun cancel() { runCatching { server?.close() } }

    /** A sentence for the screen about what went wrong. */
    fun explain(e: Exception): String = when (e) {
        is UnknownHostException -> "No internet connection"
        is SocketTimeoutException -> "ChatGPT took too long"
        else -> e.message ?: e.javaClass.simpleName
    }

    /** OpenAI asks for the browser even when the ChatGPT app is installed. */
    private fun browse(ctx: Context, url: String): Boolean {
        val i = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        i.selector = Intent(Intent.ACTION_VIEW, Uri.fromParts("http", "", null)).addCategory(Intent.CATEGORY_BROWSABLE)
        return try { ctx.startActivity(i); true } catch (e: ActivityNotFoundException) {
            i.selector = null
            runCatching { ctx.startActivity(i) }.isSuccess
        }
    }

    private fun verify(jwt: String, client: String, nonce: String): JSONObject {
        val parts = jwt.split(".")
        val head = JSONObject(String(Oauth.decode(parts[0])))
        val body = JSONObject(String(Oauth.decode(parts[1])))
        val keys = JSONObject(read(open("$ISSUER/.well-known/jwks.json", null))).getJSONArray("keys")
        val signed = head.optString("alg") == "RS256" && (0 until keys.length()).map { keys.getJSONObject(it) }.any {
            it.optString("kty") == "RSA" && it.optString("kid") == head.optString("kid") && Oauth.signed(jwt, it.getString("n"), it.getString("e"))
        }
        val aud = body.get("aud")
        val ours = aud == client || (aud is JSONArray && (0 until aud.length()).any { aud.get(it) == client })
        if (!signed || !ours || body.optString("iss") != ISSUER || body.optString("nonce") != nonce ||
            body.getLong("exp") < System.currentTimeMillis() / 1000 - 60
        ) throw IOException("ChatGPT's identity check failed")
        return body
    }

    private fun keep(saved: JSONObject, t: JSONObject) {
        saved.put("access", t.getString("access_token")).put("expires", System.currentTimeMillis() + t.optLong("expires_in", 3600) * 1000)
        t.optString("refresh_token").takeIf { it.isNotEmpty() }?.let { saved.put("refresh", it) }
    }

    /** One refresh at a time, because each refresh token works once. */
    @Synchronized
    private fun access(): String {
        val saved = load()
        if (!saved.has("access")) { Prefs.chatEmail = ""; throw IOException(AGAIN) }
        if (saved.getLong("expires") - System.currentTimeMillis() > 120_000) return saved.getString("access")
        try {
            keep(
                saved,
                post(
                    TOKENS,
                    Oauth.form(
                        "grant_type" to "refresh_token", "client_id" to saved.getString("client"),
                        "refresh_token" to saved.optString("refresh"), "resource" to API,
                    ),
                ),
            )
        } catch (e: Refused) {
            if (e.code !in ENDED) throw e
            forget(saved)
            throw IOException(AGAIN)
        }
        Prefs.chatGpt = saved.toString()
        return saved.getString("access")
    }

    private val ENDED = setOf(
        "invalid_grant", "invalid_refresh_token", "token_expired", "refresh_token_expired", "refresh_token_invalidated", "refresh_token_reused",
    )

    private fun forget(saved: JSONObject) {
        listOf("access", "refresh", "expires").forEach { saved.remove(it) }
        Prefs.chatGpt = saved.toString()
        Prefs.chatEmail = ""
    }

    /** Clears this phone straight away, then ends the session at OpenAI. [everything] also allows a different account next time. */
    fun signOut(everything: Boolean, done: (String) -> Unit) {
        Thread {
            val problem = synchronized(this) {
                try {
                    val saved = load()
                    val refresh = saved.optString("refresh")
                    val client = saved.optString("client")
                    if (everything) listOf("client", "sub", "email").forEach { saved.remove(it) }
                    forget(saved)
                    if (refresh.isNotEmpty()) {
                        post("$ISSUER/api/accounts/oauth/revoke", Oauth.form("token" to refresh, "token_type_hint" to "refresh_token", "client_id" to client))
                    }
                    ""
                } catch (e: Exception) {
                    "Signed out here, but OpenAI did not confirm. You can disconnect Away in ChatGPT settings."
                }
            }
            main.post { done(problem) }
        }.start()
    }

    private fun Model.json() = JSONObject().put("slug", slug).put("name", name).put("effort", effort)
    private fun model(o: JSONObject) = Model(o.getString("slug"), o.optString("name"), o.optString("effort"))

    fun model(): Model? = Prefs.chatModel?.let { runCatching { model(JSONObject(it)) }.getOrNull() }
    fun models(): List<Model> = runCatching {
        JSONArray(Prefs.chatModels).let { a -> (0 until a.length()).map { model(a.getJSONObject(it)) } }
    }.getOrDefault(emptyList())
    fun choose(m: Model) { Prefs.chatModel = m.json().toString() }

    /** Saves the models this plan offers and picks the newest Sol, which wrote the best roasts. */
    private fun loadModels(access: String): Model {
        val all = JSONObject(read(open("$API/models", access))).getJSONArray("models")
        val shown = (0 until all.length()).map { all.getJSONObject(it) }.filter { it.optString("visibility") == "list" }.map { m ->
            val levels = m.optJSONArray("supported_reasoning_levels")
            val has = (0 until (levels?.length() ?: 0)).map { levels!!.optJSONObject(it)?.optString("effort") ?: levels.optString(it) }
            val slug = m.getString("slug")
            Model(slug, m.optString("display_name", slug), listOf("low", "minimal", "none").firstOrNull { it in has }.orEmpty())
        }
        val pick = shown.firstOrNull { it.slug.endsWith("-sol") } ?: shown.firstOrNull() ?: throw IOException("Your ChatGPT plan offers no models here")
        Prefs.chatModels = JSONArray(shown.map { it.json() }).toString()
        choose(pick)
        return pick
    }

    /** Blocking. Throws with a readable message when there is no full reply. */
    fun ask(system: String, content: String): String {
        val access = access()
        val model = model() ?: loadModels(access)
        val body = JSONObject().put("model", model.slug).put("instructions", system).put("store", false).put("stream", true)
            .put("input", JSONArray().put(JSONObject().put("role", "user").put("content", content)))
        if (model.effort.isNotEmpty()) body.put("reasoning", JSONObject().put("effort", model.effort))
        val c = open("$API/responses", access)
        try {
            send(c, "application/json", body.toString())
            val status = c.responseCode
            if (status != 200) {
                val e = refusal(c, status)
                // The saved model may be gone. Choose again next time.
                if (status == 400 || status == 404) Prefs.chatModel = null
                throw IOException(if (status == 401) AGAIN else explain(e.code, status))
            }
            val text = StringBuilder()
            c.inputStream.bufferedReader().useLines { lines ->
                for (line in lines) {
                    if (!line.startsWith("data:") || "[DONE]" in line) continue
                    val e = JSONObject(line.substring(5))
                    when (e.optString("type")) {
                        "response.output_text.delta" -> text.append(e.optString("delta"))
                        "response.completed" -> return text.toString()
                        "response.failed", "error" -> {
                            val x = (e.optJSONObject("response") ?: e).optJSONObject("error")
                            throw IOException(explain(x?.optString("code") ?: e.optString("code"), 0))
                        }
                        "response.incomplete" -> break
                    }
                }
            }
            throw IOException("ChatGPT stopped partway")
        } finally { c.disconnect() }
    }

    private fun explain(code: String, status: Int): String = when {
        code == "subscription_sharing_usage_limit_exceeded" -> "ChatGPT usage limit reached. Check Usage in ChatGPT settings"
        code == "subscription_sharing_user_not_eligible" -> "This ChatGPT plan cannot be used in other apps"
        code.startsWith("chatpass_v2") -> AGAIN
        else -> "ChatGPT error " + code.ifEmpty { "$status" }
    }

    private class Refused(val code: String, status: Int) : IOException("ChatGPT error " + code.ifEmpty { "$status" })

    private fun refusal(c: HttpURLConnection, status: Int): Refused {
        val code = try {
            val o = JSONObject(c.errorStream?.let { read(it) } ?: "{}")
            val e = o.optJSONObject("error")
            if (e == null) o.optString("error") else if (e.isNull("code")) "" else e.optString("code")
        } catch (e: IOException) { "" } catch (e: JSONException) { "" }
        return Refused(code, status)
    }

    private fun open(url: String, access: String?) = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 5000
        readTimeout = 15000
        instanceFollowRedirects = false
        if (access != null) setRequestProperty("Authorization", "Bearer $access")
    }

    private fun send(c: HttpURLConnection, type: String, body: String) {
        c.doOutput = true
        c.setRequestProperty("Content-Type", type)
        c.outputStream.use { it.write(body.toByteArray()) }
    }

    private fun read(s: InputStream) = s.bufferedReader().use { it.readText() }

    private fun read(c: HttpURLConnection): String = try {
        val status = c.responseCode
        if (status != 200) throw refusal(c, status)
        read(c.inputStream)
    } finally { c.disconnect() }

    private fun post(url: String, form: String): JSONObject {
        val c = open(url, null)
        send(c, "application/x-www-form-urlencoded", form)
        return read(c).let { if (it.isBlank()) JSONObject() else JSONObject(it) }
    }
}
