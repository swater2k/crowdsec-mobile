package tech.robben.csmobile.data

import java.net.InetAddress

/**
 * IPv4/IPv6 address or CIDR range, parsed without DNS lookups.
 * Used to match decisions against the user's protected IPs.
 */
class IpRange private constructor(private val network: ByteArray, private val prefix: Int) {

    /** A single address (/32 or /128), not a range. */
    val isSingle: Boolean get() = prefix == network.size * 8

    /**
     * True for a routable public address: not private, loopback, link-local, CGNAT,
     * multicast or a documentation range. Only such addresses go to outside services.
     */
    val isPublic: Boolean get() = RESERVED.none { it.overlaps(this) }

    /** True when both ranges overlap, i.e. one contains the other. */
    fun overlaps(other: IpRange): Boolean {
        if (network.size != other.network.size) return false
        val bits = minOf(prefix, other.prefix)
        return samePrefix(network, other.network, bits)
    }

    companion object {
        private val RESERVED by lazy {
            listOf(
                "0.0.0.0/8", "10.0.0.0/8", "100.64.0.0/10", "127.0.0.0/8", "169.254.0.0/16",
                "172.16.0.0/12", "192.0.0.0/24", "192.0.2.0/24", "192.168.0.0/16", "198.18.0.0/15",
                "198.51.100.0/24", "203.0.113.0/24", "224.0.0.0/4", "240.0.0.0/4",
                "::/128", "::1/128", "fc00::/7", "fe80::/10", "ff00::/8", "2001:db8::/32",
            ).mapNotNull(::parse)
        }

        /** Parses "203.0.113.7", "198.51.100.0/24", "2001:db8::1" or "2001:db8::/32"; null if invalid. */
        fun parse(text: String?): IpRange? {
            val value = text?.trim().orEmpty()
            if (value.isEmpty()) return null
            val address = value.substringBefore('/')
            // Only literal addresses: InetAddress would otherwise resolve host names.
            val literal = address.all { it.isDigit() || it == '.' } && address.count { it == '.' } == 3 ||
                (':' in address && address.all { it.isLetterOrDigit() || it == ':' || it == '.' })
            if (!literal) return null
            val bytes = runCatching { InetAddress.getByName(address).address }.getOrNull() ?: return null
            val maxBits = bytes.size * 8
            val prefix = if ('/' in value) value.substringAfter('/').toIntOrNull() ?: return null else maxBits
            if (prefix !in 0..maxBits) return null
            return IpRange(bytes, prefix)
        }

        private fun samePrefix(a: ByteArray, b: ByteArray, bits: Int): Boolean {
            var remaining = bits
            var i = 0
            while (remaining > 0) {
                val mask = if (remaining >= 8) 0xFF else (0xFF shl (8 - remaining)) and 0xFF
                if ((a[i].toInt() and mask) != (b[i].toInt() and mask)) return false
                remaining -= 8
                i++
            }
            return true
        }
    }
}

/** The user's protected addresses; [matches] tells whether a decision value hits one of them. */
class ProtectedIps(entries: List<String>) {
    private val ranges = entries.mapNotNull(IpRange::parse)

    val isEmpty: Boolean get() = ranges.isEmpty()

    fun matches(value: String?): Boolean {
        val target = IpRange.parse(value) ?: return false
        return ranges.any { it.overlaps(target) }
    }

    companion object {
        /** Splits a comma, space or newline separated list. */
        fun split(text: String): List<String> =
            text.split(',', ';', '\n', ' ').map(String::trim).filter(String::isNotEmpty)
    }
}
