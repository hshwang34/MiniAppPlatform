package dev.miniapp.companion.connections

import java.io.IOException
import java.net.Proxy
import java.util.concurrent.TimeUnit
import javax.net.SocketFactory
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.X509TrustManager
import okhttp3.Authenticator
import okhttp3.ConnectionPool
import okhttp3.ConnectionSpec
import okhttp3.CookieJar
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/** A host name in small letters whose last part starts with a letter. So an address written as numbers is never one. */
internal val hostName =
    Regex(
        """[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?(\.[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?)*\.[a-z]([a-z0-9-]{0,61}[a-z0-9])?""",
    )

/** One of this app's own rules said no, or the answer is not one that may be handed on. [message] holds no value. */
internal class Refused(why: String) : IOException(why)

/** The service wants fewer requests. */
internal class Limited(val retryAfterSeconds: Int?) : IOException("The service wants fewer requests.")

/**
 * The only way from this app to an outside service or an approved address. Everything that could carry a request
 * somewhere else is switched off: redirects, proxies, plain HTTP, and names that lead to a private address. It sends
 * no cookie and no key, keeps no cache, and gives up after [SECONDS] seconds or [get]'s size limit.
 *
 * @param resolver the phone's own. A test passes one that stands in for the internet, as it does for the rest.
 * @param seconds for the whole call. Only a test, which can't wait that long, passes another number.
 */
internal class GuardedClient(
    resolver: Dns = Dns.SYSTEM,
    sockets: SocketFactory? = null,
    tls: Pair<SSLSocketFactory, X509TrustManager>? = null,
    seconds: Long = SECONDS,
) {
    internal val client: OkHttpClient = OkHttpClient.Builder()
        // A redirect could carry the request to another place, also to one inside the phone's network.
        .followRedirects(false)
        .followSslRedirects(false)
        .dns(PublicOnly(resolver))
        // Also when the phone has one set: a proxy would look names up itself, past the check above.
        .proxy(Proxy.NO_PROXY)
        .proxyAuthenticator(Authenticator.NONE)
        .authenticator(Authenticator.NONE)
        .cookieJar(CookieJar.NO_COOKIES)
        .cache(null)
        .connectionSpecs(listOf(ConnectionSpec.MODERN_TLS))
        // A second try would send the same request twice.
        .retryOnConnectionFailure(false)
        // For the whole call, from looking up the name to the last byte of the answer. The other limits start
        // again with every byte, so a slow answer would never reach them.
        .callTimeout(seconds, TimeUnit.SECONDS)
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        .writeTimeout(5, TimeUnit.SECONDS)
        .connectionPool(ConnectionPool(2, 30, TimeUnit.SECONDS))
        // OkHttp sends a request again by itself when a service answers 503 and "wait 0 seconds". With the header
        // under another name it can't, and the wait is still heard below.
        .addNetworkInterceptor { chain ->
            val response = chain.proceed(chain.request())
            val wait = response.header(RETRY_AFTER)
            val renamed = response.newBuilder().removeHeader(WAIT)
            if (response.code == 503 && wait != null) renamed.removeHeader(RETRY_AFTER).header(WAIT, wait)
            renamed.build()
        }
        .apply {
            if (sockets != null) socketFactory(sockets)
            if (tls != null) sslSocketFactory(tls.first, tls.second)
        }
        .build()

    /**
     * Reads [url] with GET and returns the answer's text, which must be JSON of at most [longest] bytes.
     *
     * @param hosts the only hosts that may be asked for this request. A number is never one of them.
     * @throws Refused when a rule here says no, and for every answer but a plain 200.
     * @throws Limited when the service says so.
     * @throws IOException when the service can't be reached, or not in time.
     */
    fun get(url: HttpUrl, hosts: Set<String>, longest: Long, asking: Asking): String {
        // OkHttp never asks the resolver about a host written as numbers, in whatever spelling. So those are stopped
        // here, for every caller: this app may reach the home network, and nothing it is asked for may lead there.
        val named = url.host in hosts && hostName.matches(url.host)
        if (!url.isHttps || url.port != 443 || !named || url.username.isNotEmpty() || url.password.isNotEmpty()) {
            throw Refused("Not an address that may be asked.")
        }
        val request = Request.Builder().url(url)
            .header("User-Agent", CLIENT_NAME)
            .header("Accept", "application/json")
            .build()
        val call = client.newCall(request)
        asking.onCancel(call::cancel)
        return call.execute().use { response ->
            if (response.code == 429) throw Limited(retryAfter(response, RETRY_AFTER))
            if (response.code == 503 && response.header(WAIT) != null) throw Limited(retryAfter(response, WAIT))
            if (response.code != 200) throw Refused("The service did not answer with 200.")
            val kind = response.body.contentType()
            val json = kind != null && (kind.subtype == "json" || kind.subtype.endsWith("+json"))
            if (!json) throw Refused("The answer is not JSON.")
            val source = response.body.source()
            // Counted while reading, and after unpacking: a small packed answer can't grow past the limit either.
            if (source.request(longest + 1)) throw Refused("The answer is too long.")
            source.readUtf8()
        }
    }

    /** Seconds, whether the service gave a number or a time. Null when it gave neither. */
    private fun retryAfter(response: Response, header: String): Int? {
        val given = response.header(header)?.trim() ?: return null
        val seconds = if (given.length <= 9 && given.all { it in '0'..'9' } && given.isNotEmpty()) {
            given.toLong()
        } else {
            val until = response.headers.getDate(header) ?: return null
            (until.time - System.currentTimeMillis() + 999) / 1000
        }
        return seconds.coerceIn(1, LONGEST_WAIT).toInt()
    }

    internal companion object {
        const val SECONDS = 10L

        /** Says who asks and where to complain, as services ask of programs. Nothing about the phone or the person. */
        const val CLIENT_NAME = "MiniApps/1 (+https://github.com/hshwang34/MiniAppPlatform)"
        private const val RETRY_AFTER = "Retry-After"

        /** Only between the two halves of this client. A service that sends it itself is not heard. */
        private const val WAIT = "X-MiniApps-Retry-After"
        private const val LONGEST_WAIT = 24 * 60 * 60L
    }
}
