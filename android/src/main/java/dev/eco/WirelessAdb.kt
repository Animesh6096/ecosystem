package dev.eco

import android.Manifest.permission.WRITE_SECURE_SETTINGS
import android.content.Context
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.provider.Settings
import java.net.NetworkInterface

/**
 * Mirroring and the adb features without a cable after a reboot. Android switches wireless debugging off at every boot;
 * with WRITE_SECURE_SETTINGS (granted once over adb, install.sh) we switch it back on, and tell the Mac its port (it
 * changes each time) from our own mDNS. The Mac's key is already trusted from USB, so no pairing code; the Wi-Fi needs
 * "Always allow on this network" once.
 */
object WirelessAdb {
    @Volatile var port = 0
    private var listening = false

    fun start(c: Context) {
        val cr = c.contentResolver
        if (c.checkSelfPermission(WRITE_SECURE_SETTINGS) == PERMISSION_GRANTED && Settings.Global.getInt(cr, "adb_wifi_enabled", 0) == 0)
            runCatching { Settings.Global.putInt(cr, "adb_wifi_enabled", 1) }
        if (listening) return
        listening = true
        val nsd = c.getSystemService(NsdManager::class.java)
        nsd.discoverServices("_adb-tls-connect._tcp", NsdManager.PROTOCOL_DNS_SD, object : NsdManager.DiscoveryListener {
            @Suppress("DEPRECATION") // resolveService: fine for one service at a time
            override fun onServiceFound(s: NsdServiceInfo) = nsd.resolveService(s, object : NsdManager.ResolveListener {
                override fun onServiceResolved(r: NsdServiceInfo) {
                    @Suppress("DEPRECATION") val ours = r.host in NetworkInterface.getNetworkInterfaces().toList().flatMap { it.inetAddresses.toList() }
                    if (ours && r.port != port) { port = r.port; Eco.send(msg("adb", "port" to port)) } // other phones on the Wi-Fi announce theirs too
                }
                override fun onResolveFailed(s: NsdServiceInfo, e: Int) {}
            })
            override fun onServiceLost(s: NsdServiceInfo) {}
            override fun onDiscoveryStarted(t: String) {}
            override fun onDiscoveryStopped(t: String) { listening = false }
            override fun onStartDiscoveryFailed(t: String, e: Int) { listening = false }
            override fun onStopDiscoveryFailed(t: String, e: Int) {}
        })
    }
}
