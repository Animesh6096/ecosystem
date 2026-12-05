package dev.eco

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.PendingIntent.FLAG_IMMUTABLE
import android.app.Service
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentUris
import android.content.ContentValues
import android.database.ContentObserver
import android.provider.MediaStore.Images
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.Ringtone
import android.media.RingtoneManager
import android.net.Uri
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.BatteryManager
import android.os.Environment
import android.os.Build
import android.provider.MediaStore.Downloads
import android.provider.Settings
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.telephony.TelephonyManager
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.spec.ECGenParameterSpec
import java.util.Base64
import kotlin.concurrent.thread
import kotlin.coroutines.resume
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject

data class State(val mac: String? = null, val connected: Boolean = false, val error: String? = null,
                 val macOs: String = "", val macBat: Int = -1, val macChg: Boolean = false, val macFree: Int = -1, val macTotal: Int = 0)

fun msg(t: String, vararg kv: Pair<String, Any>): JSONObject = JSONObject().put("t", t).apply { kv.forEach { put(it.first, it.second) } }

object Eco {
    val state = MutableStateFlow(State())
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile var link: Link? = null
    var notifs: Notifs? = null
    private var app: Context? = null
    val history = MutableStateFlow(listOf<String>()) // "↑ name · time" newest first, persisted

    fun init(c: Context) { if (app == null) { app = c.applicationContext; history.value = c.prefs.getString("history", "")!!.split("\n").filter { it.isNotEmpty() } } }
    fun log(entry: String) {
        history.value = (listOf("$entry · " + java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date())) + history.value).take(30)
        app?.prefs?.edit()?.putString("history", history.value.joinToString("\n"))?.apply()
    }
    var ringtone: Ringtone? = null
    fun send(m: JSONObject) = scope.launch { runCatching { link?.send(m) } }
    @Volatile var quietUntil = 0L
    private var logcat: Process? = null

    /** Auto clipboard: Android denies background apps clip-change events but logs "Denying clipboard access to <pkg>".
     *  With READ_LOGS (adb) we see that line, then a focusable invisible activity reads the clip (overlay permission lets it launch).
     *  A reinstall silently loses log visibility; install.sh re-grants READ_LOGS. */
    fun watchClipboard(c: Context) {
        if (c.checkSelfPermission(android.Manifest.permission.READ_LOGS) != android.content.pm.PackageManager.PERMISSION_GRANTED) return
        val app = c.applicationContext
        logcat?.destroy()
        val p = Runtime.getRuntime().exec(arrayOf("logcat", "-T", "1", "ClipboardService:E", "*:S")).also { logcat = it }
        thread(isDaemon = true) {
            runCatching { p.inputStream.bufferedReader().forEachLine { if (app.packageName in it) copied(app) } }
        }
    }

    private var lastCopy = 0L
    /** Something was copied on the phone (logcat line or ClipWatch): a focusable invisible activity reads and sends it. */
    @Synchronized fun copied(c: Context) {
        val now = System.currentTimeMillis()
        if (now < quietUntil || link == null || now - lastCopy < 800) return // our own write from the Mac, offline, or the other trigger already fired
        lastCopy = now
        c.applicationContext.run { startActivity(Intent(this, Share::class.java).setAction(Share.CLIP).putExtra("auto", true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    fun stopRing() { if (ringtone != null) send(msg("ringend")); ringtone?.stop(); ringtone = null } // tells the Mac to flip Stop back to Ring

    /** Files travel as 1 MB base64 chunks: {t:file, name, off, last, data}. */
    fun sendFile(name: String, input: InputStream, auto: Boolean = false, clip: Boolean = false) = scope.launch {
        runCatching { input.use { s ->
            val buf = ByteArray(1 shl 20); var off = 0L; var n: Int
            do {
                n = s.readNBytes(buf, 0, buf.size)
                link!!.send(msg("file", "name" to name, "off" to off, "last" to (n < buf.size), "auto" to auto, "clip" to clip, "data" to Base64.getEncoder().encodeToString(buf.copyOf(n))))
                off += n
            } while (n == buf.size)
            log("↑ $name")
        } }.onFailure { android.util.Log.w("eco", "sendFile $name", it) }
    }
}

val Context.prefs get() = getSharedPreferences("eco", 0)!!
val Context.nm get() = getSystemService(NotificationManager::class.java)!!
fun Context.startEco() = startForegroundService(Intent(this, EcoService::class.java))

class Boot : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) { if (c.prefs.contains("mac")) c.startEco() }
}

/** Keeps the encrypted link to the paired Mac alive; reconnects forever. */
class EcoService : Service() {
    private var job: Job? = null
    private var mac = ""
    private val incoming = mutableMapOf<String, Pair<Uri, OutputStream>>()
    private val name by lazy { Settings.Global.getString(contentResolver, Settings.Global.DEVICE_NAME) ?: Build.MODEL }

    private val photos = object : ContentObserver(null) { override fun onChange(self: Boolean) { syncPhotos() } }

    override fun onBind(i: Intent?) = null

    override fun onCreate() {
        super.onCreate(); Eco.init(this); contentResolver.registerContentObserver(Images.Media.EXTERNAL_CONTENT_URI, true, photos); syncPhotos()
        // Wi-Fi back → retry now instead of waiting out the backoff
        getSystemService(android.net.ConnectivityManager::class.java).registerDefaultNetworkCallback(object : android.net.ConnectivityManager.NetworkCallback() {
            override fun onAvailable(n: android.net.Network) { WirelessAdb.start(this@EcoService); if (Eco.link == null) startEco() }
        })
        getSystemService(ClipboardManager::class.java).addPrimaryClipChangedListener {} // makes Android log a denial on every copy
        Eco.watchClipboard(this)
        WirelessAdb.start(this)
    }
    override fun onDestroy() { job?.cancel(); Eco.link?.close(); contentResolver.unregisterContentObserver(photos) }

    /** Auto-sends new camera photos and screenshots. First run only records where the library ends. */
    @Synchronized private fun syncPhotos() = runCatching {
        val last = prefs.getLong("photoId", -1)
        contentResolver.query(Images.Media.EXTERNAL_CONTENT_URI, arrayOf(Images.Media._ID, Images.Media.DISPLAY_NAME, Images.Media.RELATIVE_PATH),
            "${Images.Media._ID} > ? AND ${Images.Media.IS_PENDING} = 0", arrayOf("$last"), Images.Media._ID)?.use { c ->
            while (c.moveToNext()) {
                prefs.edit().putLong("photoId", c.getLong(0)).apply()
                if (last >= 0 && Eco.link != null && c.getString(2).let { it.startsWith("DCIM/Camera") || it.contains("Screenshots") })
                    Eco.sendFile(c.getString(1), contentResolver.openInputStream(ContentUris.withAppendedId(Images.Media.EXTERNAL_CONTENT_URI, c.getLong(0)))!!, auto = true)
            }
        }
    }

    override fun onStartCommand(i: Intent?, flags: Int, id: Int): Int {
        startForeground(1, note("status", "Ecosystem", "Connecting…"), FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        job?.cancel(); Eco.link?.close()
        job = Eco.scope.launch { run() }
        return START_STICKY
    }

    private suspend fun run() {
        val keys = keyPair()
        while (true) {
            mac = prefs.getString("mac", null) ?: return stopSelf().also { Eco.state.value = State() }
            val pk = prefs.getString("pk", null)!!
            val token = prefs.getString("token", null)
            if (Eco.state.value.mac != mac) Eco.state.value = State(mac)
            runCatching {
                val a = withTimeout(15_000) { resolve(mac) }
                Link(a.address.hostAddress!!, a.port, keys, name, pk, token?.unb64()).use { l ->
                    if (token != null) prefs.edit().remove("token").apply() // one try only: a stale token must never stick
                    l.send(msg("info", "name" to name, "ip" to l.ip)); val info = l.recv()
                    Eco.link = l; Eco.state.value = State(mac, true, macOs = info.optString("os")); status("Connected to $mac", clip = true); Eco.notifs?.pushMedia(); l.send(msg("apps", "list" to apps())); if (WirelessAdb.port > 0) l.send(msg("adb", "port" to WirelessAdb.port))
                    coroutineScope {
                        launch { while (true) { l.send(heartbeat()); delay(20_000) } }
                        while (true) handle(l.recv())
                    }
                }
            }.onFailure { Eco.link = null; Eco.state.value = State(mac, error = it.message ?: it.javaClass.simpleName); status("Searching for $mac…") }
            delay(3000)
        }
    }

    /** Folder listing for the Mac's file browser; paths are relative to shared storage. Needs "All files access". */
    private fun ls(path: String) {
        val items = java.io.File(Environment.getExternalStorageDirectory(), path).listFiles()?.filter { !it.name.startsWith(".") }
            ?.sortedWith(compareBy({ !it.isDirectory }, { it.name.lowercase() }))
            ?.map { org.json.JSONObject().put("n", it.name).put("d", it.isDirectory).put("s", it.length()).put("m", it.lastModified() / 1000) }
        val err = if (items != null) "" else if (Environment.isExternalStorageManager()) "This folder doesn't exist or can't be opened." else "On your phone, open Ecosystem → Settings → Phone files on Mac and allow access."
        Eco.send(msg("ls", "path" to path, "items" to org.json.JSONArray(items ?: listOf<Any>()), "err" to err))
    }

    /** Launcher apps as [{p: package, n: name}], for opening one in its own mirror window on the Mac. */
    private fun apps() = org.json.JSONArray(packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
        .map { it.activityInfo.packageName to "${it.loadLabel(packageManager)}" }.filter { it.first != packageName }.distinctBy { it.first }.sortedBy { it.second.lowercase() }
        .map { org.json.JSONObject().put("p", it.first).put("n", it.second) })

    /** Heartbeat doubles as status: battery %, charging, signal bars 0-4. */
    private fun heartbeat() = getSystemService(BatteryManager::class.java).run {
        msg("hb", "bat" to getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY), "chg" to isCharging,
            "sig" to (runCatching { getSystemService(TelephonyManager::class.java).signalStrength?.level }.onFailure { Eco.state.value = Eco.state.value.copy(error = "signal: ${it.message}") }.getOrNull() ?: -1))
    }

    private fun handle(m: JSONObject) {
        when (m.optString("t")) {
            "hb" -> Eco.state.value = Eco.state.value.copy(macBat = m.optInt("bat", -1), macChg = m.optBoolean("chg"), macFree = m.optInt("free", -1), macTotal = m.optInt("total"))
            "clip" -> { Eco.quietUntil = System.currentTimeMillis() + 2000; getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Mac", m.getString("text"))) }
            "clipimg" -> {
                val f = java.io.File(cacheDir, "clip.png").apply { writeBytes(m.getString("data").unb64()) }
                Eco.quietUntil = System.currentTimeMillis() + 2000
                getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newUri(contentResolver, "Mac image", androidx.core.content.FileProvider.getUriForFile(this, "$packageName.files", f)))
            }
            "display" -> startActivity(Intent(this, MacScreen::class.java).putExtra("host", Eco.link?.macIp).putExtra("port", m.getInt("port"))
                .putExtra("k", m.getString("k")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            "capture" -> startActivity(Intent(this, Capture::class.java).putExtra("mode", m.getString("mode")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            "ring" -> ring()
            "stopring" -> { Eco.stopRing(); nm.cancel(3) }
            "reply" -> Eco.notifs?.reply(m.getString("key"), m.getString("text"))
            "tap" -> Eco.notifs?.open(m.getString("key"))
            "ls" -> ls(m.getString("path"))
            "get" -> java.io.File(Environment.getExternalStorageDirectory(), m.getString("path")).takeIf { it.isFile }?.let { Eco.sendFile(it.name, it.inputStream()) }
            "file" -> receive(m)
            "mute" -> prefs.edit().putStringSet("muted", prefs.getStringSet("muted", setOf())!! + m.getString("pkg")).apply()
            "call" -> Eco.notifs?.callAction(m.getString("act"), m.optString("key"))
            "media" -> Eco.notifs?.control(m.getString("cmd"))
            "open" -> m.getString("url").let { nm.notify(4, note("alerts", "Open link from $mac", it, Intent(Intent.ACTION_VIEW, Uri.parse(it)))) }
        }
    }

    private fun ring() {
        getSystemService(AudioManager::class.java).run { setStreamVolume(AudioManager.STREAM_ALARM, getStreamMaxVolume(AudioManager.STREAM_ALARM), 0) }
        Eco.stopRing()
        Eco.ringtone = RingtoneManager.getRingtone(this, RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM) ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE))
            ?.apply { audioAttributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build(); isLooping = true; play() }
        nm.notify(3, note("alerts", "$mac is ringing this phone", "Open Ecosystem to stop"))
        Eco.scope.launch { delay(30_000); Eco.stopRing(); nm.cancel(3) }
    }

    private fun receive(m: JSONObject) {
        val name = m.getString("name")
        if (m.getLong("off") == 0L) contentResolver.insert(Downloads.EXTERNAL_CONTENT_URI, ContentValues().apply { put(Downloads.DISPLAY_NAME, name); put(Downloads.IS_PENDING, 1) })!!
            .let { incoming[name] = it to contentResolver.openOutputStream(it)!! }
        val (uri, out) = incoming[name] ?: return
        out.write(Base64.getDecoder().decode(m.getString("data")))
        if (m.getBoolean("last")) {
            out.close(); incoming.remove(name); Eco.log("↓ $name")
            contentResolver.update(uri, ContentValues().apply { put(Downloads.IS_PENDING, 0) }, null, null)
            nm.notify(name.hashCode(), note("alerts", "Received $name", "From $mac · Tap to open",
                Intent(Intent.ACTION_VIEW).setDataAndType(uri, contentResolver.getType(uri)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)))
        }
    }

    private fun status(text: String, clip: Boolean = false) = nm.notify(1, note("status", "Ecosystem", text, clip = clip))

    private fun note(ch: String, title: String, text: String, tap: Intent = Intent(this, Main::class.java), clip: Boolean = false): Notification {
        nm.createNotificationChannel(NotificationChannel(ch, if (ch == "alerts") "Alerts" else "Connection status",
            if (ch == "alerts") NotificationManager.IMPORTANCE_HIGH else NotificationManager.IMPORTANCE_LOW))
        return Notification.Builder(this, ch).setSmallIcon(R.drawable.ic_devices).setContentTitle(title).setContentText(text)
            .setContentIntent(PendingIntent.getActivity(this, 0, tap, FLAG_IMMUTABLE))
            .apply { if (clip) addAction(Notification.Action.Builder(null, "Send clipboard", PendingIntent.getActivity(this@EcoService, 1, Intent(this@EcoService, Share::class.java).setAction(Share.CLIP), FLAG_IMMUTABLE)).build()) }
            .build()
    }

    /** Finds the Mac's Bonjour service (_eco._tcp) by name. */
    private suspend fun resolve(mac: String): InetSocketAddress {
        val nsd = getSystemService(NsdManager::class.java)
        lateinit var l: NsdManager.DiscoveryListener
        return try { suspendCancellableCoroutine { k -> l = object : NsdManager.DiscoveryListener {
            override fun onServiceFound(s: NsdServiceInfo) {
                if (s.serviceName == mac) nsd.resolveService(s, object : NsdManager.ResolveListener {
                    override fun onServiceResolved(r: NsdServiceInfo) { runCatching { k.resume(InetSocketAddress(r.host, r.port)) } }
                    override fun onResolveFailed(r: NsdServiceInfo, e: Int) {}
                })
            }
            override fun onDiscoveryStarted(t: String) {}
            override fun onDiscoveryStopped(t: String) {}
            override fun onServiceLost(s: NsdServiceInfo) {}
            override fun onStartDiscoveryFailed(t: String, e: Int) {}
            override fun onStopDiscoveryFailed(t: String, e: Int) {}
        }; nsd.discoverServices("_eco._tcp", NsdManager.PROTOCOL_DNS_SD, l) } } finally { runCatching { nsd.stopServiceDiscovery(l) } }
    }

    /** Phone identity: P-256 key that never leaves the Keystore. */
    private fun keyPair(): KeyPair {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry("eco", null) as? KeyStore.PrivateKeyEntry)?.let { return KeyPair(it.certificate.publicKey, it.privateKey) }
        return KeyPairGenerator.getInstance("EC", "AndroidKeyStore").apply {
            initialize(KeyGenParameterSpec.Builder("eco", KeyProperties.PURPOSE_AGREE_KEY).setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1")).build())
        }.generateKeyPair()
    }
}
