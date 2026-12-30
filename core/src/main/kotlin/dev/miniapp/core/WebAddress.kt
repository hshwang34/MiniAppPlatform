package dev.miniapp.core

import java.net.URI
import java.net.URISyntaxException

private val hostName =
    Regex(
        """[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?(\.[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?)*\.[a-z]([a-z0-9-]{0,61}[a-z0-9])?""",
    )
private val pathPart = Regex("""[A-Za-z0-9._~-]+""")
private const val MAX_HOST = 253

/**
 * Says what is wrong with a web address that an app wants to read below, or returns null. It must be
 * `https://host/path/` and nothing else, written in the one way that leaves nothing to guess: whatever the person is
 * shown is exactly what is asked later.
 *
 * The host is a name in small letters. A number as the host, a port, a user name, a query and an escaped character are
 * refused, because each is a way to show one place and reach another. Letters that look like others are refused too.
 * Such a name can only be written in its plain form, which starts with `xn--`.
 */
internal fun webAddressProblem(address: String): String? {
    val uri = try {
        URI(address)
    } catch (_: URISyntaxException) {
        return "is not a web address"
    }
    val host = uri.host
    val path = uri.rawPath.orEmpty()
    return when {
        uri.scheme != "https" -> "must start with https://"
        uri.rawUserInfo != null -> "must not have a user name"
        uri.port != -1 -> "must not have a port"
        uri.rawQuery != null || uri.rawFragment != null -> "must not have a query or a part after #"
        // Java gives no host when the name has a character that no host name may have.
        host == null || host.length > MAX_HOST || !hostName.matches(host) ->
            "needs a host name in small letters with a dot, not a number"
        !path.startsWith("/") || !path.endsWith("/") -> "must end with /"
        path.split("/").drop(1).dropLast(1).any { it == "." || it == ".." || !pathPart.matches(it) } ->
            "has a path with a part that is empty, \"..\" or not plain letters and digits"
        // Whatever the parts above let through, such as an empty port: only the plain form is accepted.
        address != "https://$host$path" -> "is not written in its plain form"
        else -> null
    }
}

// `*+` never goes back. With `*` each character would take its own room on the stack, and a long address would crash.
private val pathBelow = Regex("""([A-Za-z0-9._~-]++/)*+[A-Za-z0-9._~-]*+""")
private val queryBelow = Regex("""([A-Za-z0-9._~!$&'()*+,;=:@/?-]|%[0-9A-Fa-f]{2})*+""")
internal const val MAX_BELOW_CHARS = 2048

/**
 * The address to ask for, or null when [url] is not exactly below one of [addresses]. An app adds only a path of plain
 * parts and a query, together at most [MAX_BELOW_CHARS].
 *
 * The declared address ends with `/`, so whatever starts with it has the same scheme and host, and neither a user name
 * nor a port. What follows may not lead out again: no `..`, no escaped character in the path, which could be a slash
 * or a dot, no empty part and nothing after `#`. Then the address is taken apart once more by other code and put
 * together again, and only what comes out the same is asked for.
 */
internal fun webUrlBelow(url: String, addresses: List<String>): String? {
    val address = addresses.find { url.startsWith(it) && webAddressProblem(it) == null } ?: return null
    val below = url.substring(address.length)
    if (below.length > MAX_BELOW_CHARS) return null
    val path = below.substringBefore('?')
    val query = if ('?' in below) below.substringAfter('?') else null
    if (!pathBelow.matches(path) || path.split('/').any { it == "." || it == ".." }) return null
    if (query != null && !queryBelow.matches(query)) return null
    val uri = try {
        URI(url)
    } catch (_: URISyntaxException) {
        return null
    }
    val base = URI(address)
    val sameHost = uri.scheme == "https" && uri.rawUserInfo == null && uri.port == -1 && uri.host == base.host
    // Java says nothing about whether these can be missing, so the types are written out.
    val rawPath: String? = uri.rawPath
    val rawQuery: String? = uri.rawQuery
    if (!sameHost || uri.rawFragment != null || rawPath != base.rawPath + path || rawQuery != query) return null
    if (uri.normalize().rawPath != rawPath) return null
    val rebuilt = "https://${uri.host}$rawPath" + if (query == null) "" else "?$query"
    return rebuilt.takeIf { it == url }
}
