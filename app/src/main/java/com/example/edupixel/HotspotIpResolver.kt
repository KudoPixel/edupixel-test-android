package com.example.edupixel

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import java.net.Inet4Address
import java.net.NetworkInterface

internal data class NetworkInterfaceSnapshot(
  val name: String,
  val isUp: Boolean,
  val isLoopback: Boolean,
  val isPointToPoint: Boolean,
  val ipv4Addresses: List<String>,
)

internal data class HotspotDetectionInput(
  val interfaces: List<NetworkInterfaceSnapshot>,
  val activeWifiClientInterfaces: Set<String>,
  val activeNonHotspotClientInterfaces: Set<String>,
  val isWifiClientEnabled: Boolean,
  val isWifiApEnabled: Boolean?,
)

internal data class ResolvedHostIp(
  val address: String,
  val isHotspot: Boolean,
)

/**
 * Resolves the device's active Wi-Fi Hotspot (SoftAP) IPv4 address when tethering / SoftAP is on,
 * falling back to [LOOPBACK_IP] (`127.0.0.1`) when the hotspot is off.
 *
 * Per AOSP (`config_tether_wifi_regexs`) and OEM Wi-Fi driver conventions, SoftAP downstream
 * interfaces commonly appear as `ap_br_wlan*` / `ap_br*` (Android 12+ bridged SoftAP), `ap0` /
 * `ap1`, `swlan0` (Samsung), `softap0`, `wlan_ap0` / `wlanap0`, `wlan1` / `wlan2` (STA/AP
 * concurrency), or `wlan0` on single-interface chipsets when client Wi-Fi is inactive.
 */
object HotspotIpResolver {
  const val LOOPBACK_IP = "127.0.0.1"

  private const val WIFI_AP_STATE_ENABLED = 13
  private val AP_NUMBERED_REGEX = Regex("^ap\\d+$")
  private val SECONDARY_WLAN_REGEX = Regex("^wlan[1-9]\\d*$")
  private val IGNORED_INTERFACE_PREFIXES = listOf(
    "lo",
    "p2p",
    "rmnet",
    "v4-rmnet",
    "ccmni",
    "tun",
    "tap",
    "ppp",
    "dummy",
    "clat",
    "eth",
    "usb",
    "rndis",
    "bt-pan",
  )

  internal fun resolve(context: Context): ResolvedHostIp {
    val appContext = context.applicationContext
    val connectivityManager =
      appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
    val wifiManager =
      appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager

    val activeWifiClientInterfaces = mutableSetOf<String>()
    val activeNonHotspotClientInterfaces = mutableSetOf<String>()

    if (connectivityManager != null) {
      @Suppress("DEPRECATION")
      val networks = runCatching { connectivityManager.allNetworks }.getOrNull().orEmpty()
      for (network in networks) {
        val caps = runCatching { connectivityManager.getNetworkCapabilities(network) }.getOrNull()
        val lp = runCatching { connectivityManager.getLinkProperties(network) }.getOrNull()
        val ifName = lp?.interfaceName?.trim()?.lowercase().orEmpty()
        if (ifName.isEmpty() || caps == null) continue

        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
          activeWifiClientInterfaces += ifName
        }
        if (
          caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ||
          caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) ||
          caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
        ) {
          activeNonHotspotClientInterfaces += ifName
        }
      }
    }

    val isWifiClientEnabled = runCatching { wifiManager?.isWifiEnabled == true }.getOrDefault(false)
    val isWifiApEnabled = queryWifiApEnabled(wifiManager)
    val snapshots = readNetworkInterfaces()

    return resolveFromInput(
      HotspotDetectionInput(
        interfaces = snapshots,
        activeWifiClientInterfaces = activeWifiClientInterfaces,
        activeNonHotspotClientInterfaces = activeNonHotspotClientInterfaces,
        isWifiClientEnabled = isWifiClientEnabled,
        isWifiApEnabled = isWifiApEnabled,
      ),
    )
  }

  internal fun resolveFromInput(input: HotspotDetectionInput): ResolvedHostIp {
    val excludedClientNames = (input.activeWifiClientInterfaces + input.activeNonHotspotClientInterfaces)
      .map { it.lowercase() }
      .toSet()

    val candidates = input.interfaces
      .asSequence()
      .filter { it.isUp && !it.isLoopback && !it.isPointToPoint }
      .mapNotNull { iface ->
        val normalizedName = iface.name.trim().lowercase()
        if (normalizedName.isEmpty()) return@mapNotNull null
        if (IGNORED_INTERFACE_PREFIXES.any { normalizedName.startsWith(it) }) return@mapNotNull null
        if (normalizedName in excludedClientNames) return@mapNotNull null

        val priority = interfacePriority(
          normalizedName = normalizedName,
          isWifiClientEnabled = input.isWifiClientEnabled,
          isWifiApEnabled = input.isWifiApEnabled,
        ) ?: return@mapNotNull null

        val ip = selectBestIpv4(iface.ipv4Addresses) ?: return@mapNotNull null
        priority to ip
      }
      .sortedBy { it.first }
      .toList()

    val bestIp = candidates.firstOrNull()?.second
    return if (bestIp != null) {
      ResolvedHostIp(address = bestIp, isHotspot = true)
    } else {
      ResolvedHostIp(address = LOOPBACK_IP, isHotspot = false)
    }
  }

  private fun interfacePriority(
    normalizedName: String,
    isWifiClientEnabled: Boolean,
    isWifiApEnabled: Boolean?,
  ): Int? = when {
    normalizedName.startsWith("ap_br") -> 0
    normalizedName.startsWith("swlan") -> 1
    normalizedName.startsWith("softap") -> 2
    normalizedName.startsWith("wlan_ap") || normalizedName.startsWith("wlanap") -> 2
    AP_NUMBERED_REGEX.matches(normalizedName) -> 3
    SECONDARY_WLAN_REGEX.matches(normalizedName) -> 4
    normalizedName == "wlan0" -> {
      val apActiveOnSingleInterface =
        isWifiApEnabled == true || (isWifiApEnabled == null && !isWifiClientEnabled)
      if (apActiveOnSingleInterface) 5 else null
    }
    else -> null
  }

  private fun selectBestIpv4(addresses: List<String>): String? {
    val valid = addresses.filter(::isValidHostIpv4)
    if (valid.isEmpty()) return null
    return valid.firstOrNull(::isPrivateIpv4) ?: valid.first()
  }

  private fun isValidHostIpv4(address: String): Boolean {
    if (address.isBlank() || address == "0.0.0.0" || address == LOOPBACK_IP) return false
    if (address.startsWith("127.") || address.startsWith("169.254.")) return false
    val parts = address.split('.')
    if (parts.size != 4) return false
    return parts.all { segment ->
      val value = segment.toIntOrNull() ?: return@all false
      value in 0..255
    }
  }

  private fun isPrivateIpv4(address: String): Boolean {
    val parts = address.split('.').mapNotNull { it.toIntOrNull() }
    if (parts.size != 4) return false
    val first = parts[0]
    val second = parts[1]
    return first == 10 ||
      (first == 172 && second in 16..31) ||
      (first == 192 && second == 168)
  }

  private fun queryWifiApEnabled(wifiManager: WifiManager?): Boolean? {
    if (wifiManager == null) return null
    val direct = runCatching {
      val method = wifiManager.javaClass.getDeclaredMethod("isWifiApEnabled")
      method.isAccessible = true
      method.invoke(wifiManager) as? Boolean
    }.getOrNull()
    if (direct != null) return direct

    return runCatching {
      val method = wifiManager.javaClass.getDeclaredMethod("getWifiApState")
      method.isAccessible = true
      val state = method.invoke(wifiManager) as? Int ?: return@runCatching null
      state == WIFI_AP_STATE_ENABLED
    }.getOrNull()
  }

  private fun readNetworkInterfaces(): List<NetworkInterfaceSnapshot> {
    val enumIfaces = runCatching { NetworkInterface.getNetworkInterfaces() }.getOrNull()
      ?: return emptyList()
    val result = mutableListOf<NetworkInterfaceSnapshot>()
    while (enumIfaces.hasMoreElements()) {
      val iface = enumIfaces.nextElement()
      val isUp = runCatching { iface.isUp }.getOrDefault(false)
      val isLoopback = runCatching { iface.isLoopback }.getOrDefault(false)
      val isP2p = runCatching { iface.isPointToPoint }.getOrDefault(false)
      val ipv4s = mutableListOf<String>()
      val addrs = runCatching { iface.inetAddresses }.getOrNull()
      if (addrs != null) {
        while (addrs.hasMoreElements()) {
          val addr = addrs.nextElement()
          if (addr is Inet4Address && !addr.isLoopbackAddress && !addr.isLinkLocalAddress && !addr.isAnyLocalAddress) {
            addr.hostAddress?.let { ipv4s += it }
          }
        }
      }
      result += NetworkInterfaceSnapshot(
        name = iface.name.orEmpty(),
        isUp = isUp,
        isLoopback = isLoopback,
        isPointToPoint = isP2p,
        ipv4Addresses = ipv4s,
      )
    }
    return result
  }
}
