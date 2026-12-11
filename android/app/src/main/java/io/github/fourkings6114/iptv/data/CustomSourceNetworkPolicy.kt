package io.github.fourkings6114.iptv.data

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress

/**
 * Redirect-hop checks for user-supplied M3U/XMLTV downloads. Private LAN sources remain supported
 * only when the initial URL explicitly names a private IP or a `.local`/`.lan` host. Public sources
 * may not resolve or redirect into private, loopback, link-local, reserved, or metadata addresses.
 */
object CustomSourceNetworkPolicy {
    data class SourceRequestPolicy(val allowPrivateNetwork: Boolean)

    private val blockedMetadataHosts = setOf(
        "169.254.169.254",
        "metadata.google.internal",
        "metadata",
        "instance-data",
        "100.100.100.200",
    )

    fun policyForInitialUrl(rawUrl: String): SourceRequestPolicy {
        val host = rawUrl.trim().toHttpUrlOrNull()?.host?.lowercase()?.trimEnd('.').orEmpty()
        val literal = parseIpLiteral(host)
        return SourceRequestPolicy(
            allowPrivateNetwork = host.endsWith(".local") || host.endsWith(".lan") ||
                (literal != null && isPrivateAddress(literal)),
        )
    }

    /** Must be called for every address returned by DNS, not just the first address. */
    fun isSafeHop(
        url: HttpUrl,
        resolvedAddress: InetAddress?,
        policy: SourceRequestPolicy,
    ): Boolean {
        if (url.scheme != "http" && url.scheme != "https") return false
        if (url.username.isNotEmpty() || url.password.isNotEmpty()) return false

        val host = url.host.lowercase().trimEnd('.')
        if (host.isBlank() || host == "localhost" || host.endsWith(".localhost") || host in blockedMetadataHosts) {
            return false
        }
        if ((host.endsWith(".local") || host.endsWith(".lan")) && !policy.allowPrivateNetwork) return false

        // Unresolved hostnames are not safe. The downloader supplies and pins a checked DNS answer.
        val answer = resolvedAddress ?: parseIpLiteral(host) ?: return false
        val address = normalizeIpv4Mapped(answer)
        if (address.isAnyLocalAddress || address.isLoopbackAddress || address.isLinkLocalAddress || address.isMulticastAddress) {
            return false
        }
        if (isMetadataAddress(address)) return false
        if (isPrivateAddress(address)) return policy.allowPrivateNetwork
        return isGloballyRoutable(address)
    }

    private fun isMetadataAddress(address: InetAddress): Boolean {
        val bytes = address.address.map { it.toInt() and 0xff }
        return when (address) {
            is Inet4Address ->
                (bytes.size == 4 && bytes[0] == 169 && bytes[1] == 254 && bytes[2] == 169 && bytes[3] == 254) ||
                    (bytes.size == 4 && bytes[0] == 100 && bytes[1] == 100 && bytes[2] == 100 && bytes[3] == 200)
            is Inet6Address ->
                // AWS IPv6 instance metadata endpoint fd00:ec2::254.
                bytes.size == 16 && bytes[0] == 0xfd && bytes[1] == 0x00 &&
                    bytes[2] == 0x0e && bytes[3] == 0xc2 &&
                    bytes.slice(4..13).all { it == 0 } && bytes[14] == 0x02 && bytes[15] == 0x54
            else -> false
        }
    }

    private fun isPrivateAddress(address: InetAddress): Boolean {
        if (address.isSiteLocalAddress) return true
        if (address !is Inet6Address) return false
        val first = address.address.firstOrNull()?.toInt()?.and(0xff) ?: return false
        // IPv6 Unique Local Address (fc00::/7).
        return (first and 0xfe) == 0xfc
    }

    private fun isGloballyRoutable(address: InetAddress): Boolean {
        val bytes = address.address.map { it.toInt() and 0xff }
        return when (address) {
            is Inet4Address -> {
                if (bytes.size != 4) return false
                val a = bytes[0]
                val b = bytes[1]
                val c = bytes[2]
                when {
                    // This-network, private, loopback, link-local, multicast, and reserved ranges.
                    a == 0 || a >= 224 -> false
                    a == 100 && b in 64..127 -> false // Shared address space (100.64.0.0/10).
                    a == 192 && b == 0 && c == 0 -> false
                    a == 192 && b == 0 && c == 2 -> false // TEST-NET-1.
                    a == 198 && b in 18..19 -> false // Benchmarking.
                    a == 198 && b == 51 && c == 100 -> false // TEST-NET-2.
                    a == 203 && b == 0 && c == 113 -> false // TEST-NET-3.
                    else -> true
                }
            }
            is Inet6Address -> {
                if (bytes.size != 16) return false
                val first = bytes[0]
                // Only IPv6 global-unicast 2000::/3; exclude documentation and benchmarking space.
                val inGlobalUnicast = (first and 0xe0) == 0x20
                val documentation = first == 0x20 && bytes[1] == 0x01 && bytes[2] == 0x0d && bytes[3] == 0xb8
                val ietfProtocolAssignments = first == 0x20 && bytes[1] == 0x01 && bytes[2] <= 0x01
                val sixToFour = first == 0x20 && bytes[1] == 0x02
                inGlobalUnicast && !documentation && !ietfProtocolAssignments && !sixToFour
            }
            else -> false
        }
    }

    private fun normalizeIpv4Mapped(address: InetAddress): InetAddress {
        if (address !is Inet6Address) return address
        val bytes = address.address
        val mappedPrefix = bytes.take(10).all { it == 0.toByte() } &&
            bytes[10] == 0xff.toByte() && bytes[11] == 0xff.toByte()
        if (!mappedPrefix) return address
        return runCatching { InetAddress.getByAddress(bytes.copyOfRange(12, 16)) }.getOrDefault(address)
    }

    private fun parseIpLiteral(host: String): InetAddress? {
        if (host.isBlank()) return null
        val looksLikeIp = host.contains(':') || host.matches(Regex("[0-9.]+"))
        if (!looksLikeIp) return null
        return runCatching { InetAddress.getByName(host) }.getOrNull()
    }
}
