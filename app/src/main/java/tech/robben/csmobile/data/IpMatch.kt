package tech.robben.csmobile.data

import java.net.InetAddress

/** An IPv4 or IPv6 address or a CIDR range. */
class IpRange private constructor(private val network: ByteArray, private val prefix: Int) {

    val isSingle: Boolean get() = prefix == network.size * 8

    /** False for private, loopback, link-local, CGNAT, multicast and documentation addresses. */
    val isPublic: Boolean get() = RESERVED.none { it.overlaps(this) }

    fun overlaps(other: IpRange): Boolean {
        if (network.size != other.network.size) return false
        val bits = minOf(prefix, other.prefix)
        return samePrefix(network, other.network, bits)
    }

    /** True if [other] is this range or a part of it. */
    fun contains(other: IpRange): Boolean = prefix <= other.prefix && overlaps(other)

    companion object {
        private val IPV4 = Regex("""(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})""")
        private val IPV6 = Regex("""[0-9a-fA-F:.]*:[0-9a-fA-F:.]*:[0-9a-fA-F:.]*""")

        private val RESERVED by lazy {
            listOf(
                "0.0.0.0/8", "10.0.0.0/8", "100.64.0.0/10", "127.0.0.0/8", "169.254.0.0/16",
                "172.16.0.0/12", "192.0.0.0/24", "192.0.2.0/24", "192.168.0.0/16", "198.18.0.0/15",
                "198.51.100.0/24", "203.0.113.0/24", "224.0.0.0/4", "240.0.0.0/4",
                "::/128", "::1/128", "fc00::/7", "fe80::/10", "ff00::/8", "2001:db8::/32",
            ).mapNotNull(::parse)
        }

        fun parse(text: String?): IpRange? {
            val value = text?.trim().orEmpty()
            if (value.isEmpty()) return null
            val address = value.substringBefore('/')
            // InetAddress does a DNS lookup for all other text.
            val ipv4 = IPV4.matchEntire(address)
            if (ipv4 == null && !IPV6.matches(address)) return null
            if (ipv4 != null && ipv4.groupValues.drop(1).any { it.toInt() > 255 }) return null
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

class ProtectedIps(entries: List<String>) {
    private val ranges = entries.mapNotNull(IpRange::parse)

    val isEmpty: Boolean get() = ranges.isEmpty()

    fun matches(value: String?): Boolean {
        val target = IpRange.parse(value) ?: return false
        return ranges.any { it.overlaps(target) }
    }

    companion object {
        fun split(text: String): List<String> =
            text.split(',', ';', '\n', ' ').map(String::trim).filter(String::isNotEmpty)
    }
}
