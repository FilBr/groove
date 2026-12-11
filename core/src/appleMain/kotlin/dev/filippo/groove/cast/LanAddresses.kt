package dev.filippo.groove.cast

import kotlinx.cinterop.CPointerVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.value
import platform.posix.AF_INET
import platform.posix.IFF_LOOPBACK
import platform.posix.IFF_UP
import platform.darwin.freeifaddrs
import platform.darwin.getifaddrs
import platform.darwin.ifaddrs
import platform.posix.sockaddr_in

@OptIn(ExperimentalForeignApi::class)
internal actual fun lanAddresses(): List<LanAddress> = memScoped {
    val head = alloc<CPointerVar<ifaddrs>>()
    if (getifaddrs(head.ptr) != 0) return emptyList()
    val out = mutableListOf<LanAddress>()
    var p = head.value
    while (p != null) {
        val ifa = p.pointed
        val addr = ifa.ifa_addr
        val mask = ifa.ifa_netmask
        val flags = ifa.ifa_flags.toInt()
        if (addr != null && mask != null && addr.pointed.sa_family.toInt() == AF_INET && flags and IFF_UP != 0 && flags and IFF_LOOPBACK == 0) {
            // s_addr is in network byte order, so the first octet is the lowest byte.
            fun Int.swapped() = ((this and 0xff) shl 24) or ((this shr 8 and 0xff) shl 16) or ((this shr 16 and 0xff) shl 8) or (this ushr 24 and 0xff)
            val ip = addr.reinterpret<sockaddr_in>().pointed.sin_addr.s_addr.toInt().swapped()
            val m = mask.reinterpret<sockaddr_in>().pointed.sin_addr.s_addr.toInt().swapped()
            out += LanAddress(ip, m.countOneBits())
        }
        p = ifa.ifa_next
    }
    freeifaddrs(head.value)
    out
}
