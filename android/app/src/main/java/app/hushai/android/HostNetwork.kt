package app.hushai.android

import android.content.Context
import android.net.wifi.WifiManager
import java.net.InetAddress
import java.net.NetworkInterface
import java.security.SecureRandom

fun getOrCreateHostToken(context: Context): String {
    val prefs = context.getSharedPreferences("offlineai", Context.MODE_PRIVATE)
    val existing = prefs.getString("host_access_token", null)
    if (!existing.isNullOrBlank()) return existing
    val bytes = ByteArray(24)
    SecureRandom().nextBytes(bytes)
    val token = bytes.joinToString("") { "%02x".format(it) }
    prefs.edit().putString("host_access_token", token).apply()
    return token
}

@Suppress("DEPRECATION")
fun getLocalWifiIpv4(context: Context): String {
    return try {
        val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        val address = wifi.connectionInfo.ipAddress
        if (address == 0) "Connect to Wi-Fi" else
            listOf(address and 0xff, address shr 8 and 0xff, address shr 16 and 0xff, address shr 24 and 0xff).joinToString(".")
    } catch (_: Exception) {
        "Connect to Wi-Fi"
    }
}
