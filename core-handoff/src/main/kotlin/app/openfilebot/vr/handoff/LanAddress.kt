package app.openfilebot.vr.handoff

import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface

/** The headset's address on the network it shares with the phone. */
object LanAddress {

    internal data class Candidate(val network: String, val address: InetAddress)

    /** Null when there is no Wi-Fi: then the page is simply not offered. */
    fun find(): InetAddress? = runCatching {
        val candidates = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            .filter { it.isUp && !it.isLoopback }
            .flatMap { network -> network.inetAddresses.toList().map { Candidate(network.name.orEmpty(), it) } }
        pick(candidates)
    }.getOrNull()

    /** Home addresses only. A public or a VPN address would be offering the page to strangers. */
    internal fun pick(candidates: List<Candidate>): InetAddress? = candidates
        .filter { it.address is Inet4Address && it.address.isSiteLocalAddress }
        .filterNot { c -> TUNNELS.any { c.network.startsWith(it) } }
        .minByOrNull { if (it.network.startsWith("wlan")) 0 else 1 }
        ?.address

    private val TUNNELS = listOf("tun", "tap", "ppp", "wg", "ipsec", "rmnet")
}
