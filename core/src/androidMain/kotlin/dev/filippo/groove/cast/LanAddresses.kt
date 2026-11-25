package dev.filippo.groove.cast

import java.net.Inet4Address
import java.net.NetworkInterface

internal actual fun lanAddresses(): List<LanAddress> = runCatching {
    NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback }.flatMap { it.interfaceAddresses }.mapNotNull { ia ->
        (ia.address as? Inet4Address)?.let { LanAddress(it.address.fold(0) { acc, b -> (acc shl 8) or (b.toInt() and 0xff) }, ia.networkPrefixLength.toInt()) }
    }
}.getOrDefault(emptyList())
