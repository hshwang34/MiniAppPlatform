package dev.miniapp.companion.connections

import java.net.URI
import java.net.URISyntaxException
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

private val pathPart = Regex("""[A-Za-z0-9._~-]+""")

// Nothing in a query can change where a request goes, so it may hold escaped characters. A path may not.
// `*+` never goes back. With `*` each character would take its own room on the stack, and a long address would crash.
private val queryText = Regex("""([A-Za-z0-9._~!$&()*+,;=:@/?-]|%[0-9A-Fa-f]{2})*+""")
private const val MAX_HOST = 253

/** As many as an app may have. */
private const val MAX_ADDRESSES = 3

/** The most characters an app may add below its address: a path and a query together. */
private const val MAX_ADDED = 2048

/** The most characters of an address that an app may read below. Checked before anything reads the text closely. */
private const val MAX_ADDRESS = 2048

/**
 * True for an address that an app may read below: `https://host/path/` and nothing else, in its one plain form.
 *
 * The platform has this rule too, in the code that checks a mini-app's own addresses, and asks the person about the
 * address it let through. It is written again here because this app must not trust what it is handed, and the two
 * apps share no code but the door. Change both together.
 */
internal fun isOwnAddress(address: String): Boolean {
    if (address.length > MAX_ADDRESS) return false
    val uri = parsed(address) ?: return false
    val path = uri.rawPath.orEmpty()
    return uri.rawQuery == null && path.endsWith("/") && plainPath(path) && address == "https://${uri.host}$path"
}

/**
 * The address to ask for a `get`, or null when it must not be asked. [url] is taken apart and built again, and only
 * when that gives the same text, below one of [addresses], is it used. So `..`, a user name, a port, an escaped
 * slash or another host can't lead out of what the person approved.
 */
internal fun addressToRead(url: String, addresses: List<String>): HttpUrl? {
    if (url.length > MAX_ADDRESS + MAX_ADDED) return null
    if (addresses.isEmpty() || addresses.size > MAX_ADDRESSES || !addresses.all(::isOwnAddress)) return null
    val uri = parsed(url) ?: return null
    val path = uri.rawPath.orEmpty()
    val query = uri.rawQuery
    if (!plainPath(path) || query != null && !queryText.matches(query)) return null
    val rebuilt = "https://${uri.host}$path" + if (query == null) "" else "?$query"
    if (rebuilt != url) return null
    // Each of them ends with a slash, so a longer host or a path that only starts alike is not below it.
    val above = addresses.firstOrNull { rebuilt.startsWith(it) } ?: return null
    if (rebuilt.length - above.length > MAX_ADDED) return null
    // The web client reads addresses in its own way. Only what it reads exactly as written is asked for.
    return url.toHttpUrlOrNull()?.takeIf { it.toString() == url && above.startsWith("https://${it.host}/") }
}

/** Null for everything but `https://` with a host name in small letters and no user name, port or part after #. */
private fun parsed(address: String): URI? {
    val uri = try {
        URI(address)
    } catch (_: URISyntaxException) {
        return null
    }
    // Java gives no host when the name has a character that no host name may have.
    val host = uri.host ?: return null
    val plain = uri.scheme == "https" && uri.rawUserInfo == null && uri.port == -1 && uri.rawFragment == null
    return uri.takeIf { plain && host.length <= MAX_HOST && hostName.matches(host) }
}

/** Starts with a slash, and no part is empty, `.`, `..` or anything but plain letters and digits. It may end with a slash. */
private fun plainPath(path: String): Boolean {
    if (!path.startsWith("/")) return false
    val parts = path.split("/").drop(1)
    return parts.dropLast(1).all(::plainPart) && (parts.last().isEmpty() || plainPart(parts.last()))
}

private fun plainPart(part: String) = part != "." && part != ".." && pathPart.matches(part)
