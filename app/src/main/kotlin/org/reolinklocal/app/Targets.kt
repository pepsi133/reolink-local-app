package org.reolinklocal.app

import org.reolinklocal.bc.BcClient

/** An address where a camera can be. */
data class Target(val host: String, val port: Int = BcClient.DEFAULT_PORT) {
    val label: String get() = if (port == BcClient.DEFAULT_PORT) host else "$host:$port"
}

class TargetList(val targets: List<Target>, val invalid: List<String>)

/**
 * Reads a typed list of addresses. Spaces, commas, semicolons and line ends separate the items.
 *
 * An item is an IP address or a host name, with an optional `:port`. The last number of an IPv4 address can be a
 * range, for example `192.0.2.10-20`. An IPv6 address with a port needs brackets.
 */
fun parseTargets(text: String): TargetList {
    val targets = linkedSetOf<Target>()
    val invalid = mutableListOf<String>()
    for (item in text.split(SEPARATORS).filter { it.isNotEmpty() }) {
        val found = parseItem(item)
        if (found == null) invalid += item else targets += found
    }
    return TargetList(targets.toList(), invalid)
}

private fun parseItem(item: String): List<Target>? {
    val host: String
    val portText: String?
    when {
        item.startsWith("[") -> {
            val end = item.indexOf(']')
            if (end < 0) return null
            host = item.substring(1, end)
            val rest = item.substring(end + 1)
            if (rest.isNotEmpty() && !rest.startsWith(":")) return null
            portText = rest.removePrefix(":").takeIf { rest.isNotEmpty() }
            if (!isIpv6(host)) return null
        }
        item.count { it == ':' } > 1 -> return if (isIpv6(item)) listOf(Target(item)) else null
        else -> {
            host = item.substringBefore(':')
            portText = if (':' in item) item.substringAfter(':') else null
        }
    }
    val port = if (portText == null) BcClient.DEFAULT_PORT else portText.toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
    if (item.startsWith("[")) return listOf(Target(host, port))

    RANGE.matchEntire(host)?.let { match ->
        val (start, first, last) = match.destructured
        if (!isIpv4("$start.$first") || last.toInt() > 255 || first.toInt() > last.toInt()) return null
        return (first.toInt()..last.toInt()).map { Target("$start.$it", port) }
    }
    val isValid = if (host.all { it.isDigit() || it == '.' }) isIpv4(host) else HOST_NAME.matches(host)
    return if (isValid) listOf(Target(host, port)) else null
}

private fun isIpv4(text: String): Boolean {
    val parts = text.split('.')
    return parts.size == 4 && parts.all { it.length in 1..3 && it.all(Char::isDigit) && it.toInt() <= 255 }
}

private fun isIpv6(text: String) = ':' in text && text.length <= 45 && text.all { it in "0123456789abcdefABCDEF:." }

/**
 * The addresses that a search in the network of [address] asks, without [address] itself.
 *
 * The list is empty if [address] is not a private address, so a search never leaves the local network. In a
 * network that is larger than [LARGEST_PREFIX], the search covers only the 256 addresses around [address].
 */
fun subnetHosts(address: Int, prefixLength: Int): List<Int> {
    if (!isPrivate(address) || prefixLength !in 1..30) return emptyList()
    val bits = 32 - prefixLength.coerceAtLeast(if (prefixLength < LARGEST_PREFIX) 24 else LARGEST_PREFIX)
    val network = address ushr bits shl bits
    val broadcast = network or ((1 shl bits) - 1)
    return (network + 1 until broadcast).filter { it != address }
}

/** RFC 1918 and link-local addresses. */
fun isPrivate(address: Int): Boolean {
    val first = address ushr 24
    val second = address ushr 16 and 0xff
    return first == 10 || (first == 172 && second in 16..31) || (first == 192 && second == 168) ||
        (first == 169 && second == 254)
}

fun ipv4(bytes: ByteArray): Int = bytes.fold(0) { value, byte -> value shl 8 or (byte.toInt() and 0xff) }

fun ipv4Bytes(address: Int): ByteArray = ByteArray(4) { (address ushr (24 - 8 * it)).toByte() }

fun ipv4Text(address: Int): String = ipv4Bytes(address).joinToString(".") { (it.toInt() and 0xff).toString() }

/** A search asks at most 1022 addresses. */
const val LARGEST_PREFIX = 22

private val SEPARATORS = Regex("[\\s,;]+")
private val RANGE = Regex("""(\d{1,3}\.\d{1,3}\.\d{1,3})\.(\d{1,3})-(\d{1,3})""")
private val HOST_NAME = Regex("""[A-Za-z0-9]([A-Za-z0-9._-]{0,251}[A-Za-z0-9])?""")
