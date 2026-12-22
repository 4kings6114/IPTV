package io.github.fourkings6114.iptv

import io.github.fourkings6114.iptv.data.CustomSourceNetworkPolicy
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress

class CustomSourceNetworkPolicyTest {
    private fun address(value: String): InetAddress = InetAddress.getByName(value)

    @Test
    fun publicSourceCannotResolveOrRedirectIntoPrivateOrReservedNetworks() {
        val policy = CustomSourceNetworkPolicy.policyForInitialUrl("https://playlist.example/live.m3u")
        assertTrue(CustomSourceNetworkPolicy.isSafeHop(
            "https://playlist.example/live.m3u".toHttpUrl(), address("93.184.216.34"), policy,
        ))
        listOf(
            "10.0.0.8",
            "172.20.0.1",
            "192.168.1.1",
            "100.64.0.1",
            "127.0.0.1",
            "169.254.1.2",
            "192.0.2.10",
            "198.18.0.2",
            "224.0.0.1",
            "2001:db8::1",
            "2001:2::1",
            "2002:c0a8:101::1",
            "::ffff:127.0.0.1",
        ).forEach { ip ->
            assertFalse("$ip must not be a public source hop", CustomSourceNetworkPolicy.isSafeHop(
                "https://playlist.example/live.m3u".toHttpUrl(), address(ip), policy,
            ))
        }
    }

    @Test
    fun explicitlyNamedLanSourceCanReachPrivateAddressesButNotLoopbackOrMetadata() {
        val policy = CustomSourceNetworkPolicy.policyForInitialUrl("http://router.lan/list.m3u")
        assertTrue(policy.allowPrivateNetwork)
        assertTrue(CustomSourceNetworkPolicy.isSafeHop(
            "http://router.lan/list.m3u".toHttpUrl(), address("192.168.1.12"), policy,
        ))
        assertFalse(CustomSourceNetworkPolicy.isSafeHop(
            "http://router.lan/list.m3u".toHttpUrl(), address("127.0.0.1"), policy,
        ))
        assertFalse(CustomSourceNetworkPolicy.isSafeHop(
            "http://metadata.google.internal/".toHttpUrl(), address("10.0.0.5"), policy,
        ))
    }

    @Test
    fun explicitPrivateIpPermitsPrivateRangeButNotLinkLocalOrMetadata() {
        val policy = CustomSourceNetworkPolicy.policyForInitialUrl("http://192.168.1.5:8080/list.m3u")
        assertTrue(policy.allowPrivateNetwork)
        assertTrue(CustomSourceNetworkPolicy.isSafeHop(
            "http://192.168.1.5:8080/list.m3u".toHttpUrl(), address("192.168.1.5"), policy,
        ))
        assertFalse(CustomSourceNetworkPolicy.isSafeHop(
            "http://169.254.169.254/latest/".toHttpUrl(), address("169.254.169.254"), policy,
        ))
        assertFalse(CustomSourceNetworkPolicy.isSafeHop(
            "http://[fd00:ec2::254]/latest/".toHttpUrl(), address("fd00:ec2::254"), policy,
        ))
    }
}
