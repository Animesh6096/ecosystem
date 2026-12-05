package dev.eco

import android.Manifest.permission.POST_NOTIFICATIONS
import android.Manifest.permission.READ_CONTACTS
import android.Manifest.permission.READ_LOGS
import android.Manifest.permission.READ_MEDIA_IMAGES
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.os.Environment
import android.provider.OpenableColumns
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.ui.graphics.drawscope.Stroke
import kotlin.math.roundToInt
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import androidx.core.net.toUri
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning

val Blue = Color(0xFF3B82F6); val Green = Color(0xFF22C55E); val Amber = Color(0xFFF59E0B); val Red = Color(0xFFEF4444)
val Teal = Color(0xFF2DD4BF); val Purple = Color(0xFFA78BFA); val Pink = Color(0xFFF472B6)

/** Lucide-style outline icon from SVG path strings (24 grid, 2px stroke). Keeps us off the big icons library. */
fun lucide(vararg d: String) = ImageVector.Builder(defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f).apply {
    d.forEach { addPath(PathParser().parsePathString(it).toNodes(), stroke = SolidColor(Color.White), strokeLineWidth = 2f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) }
}.build()
val IcCopy = lucide("M10 8h10a2 2 0 0 1 2 2v10a2 2 0 0 1-2 2H10a2 2 0 0 1-2-2V10a2 2 0 0 1 2-2z", "M4 16c-1.1 0-2-.9-2-2V4c0-1.1.9-2 2-2h10c1.1 0 2 .9 2 2")
val IcSend = lucide("M14.536 21.686a.5.5 0 0 0 .937-.024l6.5-19a.496.496 0 0 0-.635-.635l-19 6.5a.5.5 0 0 0-.024.937l7.93 3.18a2 2 0 0 1 1.112 1.11z", "M21.854 2.147l-10.94 10.939")
val IcBell = lucide("M10.268 21a2 2 0 0 0 3.464 0", "M3.262 15.326A1 1 0 0 0 4 17h16a1 1 0 0 0 .74-1.673C19.41 13.956 18 12.499 18 8A6 6 0 0 0 6 8c0 4.499-1.411 5.956-2.738 7.326")
val IcLock = lucide("M5 11h14a2 2 0 0 1 2 2v7a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-7a2 2 0 0 1 2-2z", "M7 11V7a5 5 0 0 1 10 0v4")
val IcPhone = lucide("M7 2h10a2 2 0 0 1 2 2v16a2 2 0 0 1-2 2H7a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2z", "M12 18h.01")
val IcHistory = lucide("M3 12a9 9 0 1 0 9-9 9.75 9.75 0 0 0-6.74 2.74L3 8", "M3 3v5h5", "M12 7v5l4 2")
val IcBattery = lucide("M4 7h12a2 2 0 0 1 2 2v6a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2V9a2 2 0 0 1 2-2z", "M22 11v2", "M6 11v2", "M10 11v2", "M14 11v2")
val IcDrive = lucide("M22 12H2", "M5.45 5.11L2 12v6a2 2 0 0 0 2 2h16a2 2 0 0 0 2-2v-6l-3.45-6.89A2 2 0 0 0 16.76 4H7.24a2 2 0 0 0-1.79 1.11z", "M6 16h.01", "M10 16h.01")
val IcSliders = lucide("M21 4h-7", "M10 4H3", "M21 12h-9", "M8 12H3", "M21 20h-5", "M12 20H3", "M14 2v4", "M8 10v4", "M16 18v4")
val IcGrid = lucide("M4 3h5a1 1 0 0 1 1 1v5a1 1 0 0 1-1 1H4a1 1 0 0 1-1-1V4a1 1 0 0 1 1-1z", "M15 3h5a1 1 0 0 1 1 1v5a1 1 0 0 1-1 1h-5a1 1 0 0 1-1-1V4a1 1 0 0 1 1-1z",
    "M15 14h5a1 1 0 0 1 1 1v5a1 1 0 0 1-1 1h-5a1 1 0 0 1-1-1v-5a1 1 0 0 1 1-1z", "M4 14h5a1 1 0 0 1 1 1v5a1 1 0 0 1-1 1H4a1 1 0 0 1-1-1v-5a1 1 0 0 1 1-1z")
val IcSwap = lucide("M8 3L4 7l4 4", "M4 7h16", "M16 21l4-4-4-4", "M20 17H4")
val IcMonitor = lucide("M4 3h16a2 2 0 0 1 2 2v10a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2z", "M8 21h8", "M12 17v4")
val IcArrowUpRight = lucide("M7 7h10v10", "M7 17L17 7")
val IcChevron = lucide("M9 18l6-6-6-6")
val IcBack = lucide("M15 18l-6-6 6-6")
val IcCamera = lucide("M14.5 4h-5L7 7H4a2 2 0 0 0-2 2v9a2 2 0 0 0 2 2h16a2 2 0 0 0 2-2V9a2 2 0 0 0-2-2h-3l-2.5-3z", "M12 16a3 3 0 1 0 0-6 3 3 0 0 0 0 6z")
val IcList = lucide("M3 12h.01", "M3 18h.01", "M3 6h.01", "M8 12h13", "M8 18h13", "M8 6h13")

@Composable fun EcoTheme(dark: Boolean, content: @Composable () -> Unit) = MaterialTheme(
    if (dark) darkColorScheme(primary = Blue, background = Color.Black, surface = Color(0xFF121214), surfaceContainer = Color(0xFF121214),
        surfaceContainerHighest = Color(0xFF1C1C1F), onSurfaceVariant = Color(0xFF8E8E93), outlineVariant = Color(0xFF232327))
    else lightColorScheme(primary = Blue, background = Color(0xFFF3F4F6), surface = Color.White, surfaceContainer = Color.White, onSurfaceVariant = Color(0xFF6B7280), outlineVariant = Color(0xFFE5E7EB)),
    content = content)

class Main : ComponentActivity() {
    private var resumes by mutableIntStateOf(0)
    private var tab by mutableStateOf("Home") // outside key(resumes) so returning from a permission screen keeps the tab
    private var apps by mutableStateOf(false)
    private var theme by mutableStateOf("System")

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        enableEdgeToEdge(); Eco.init(this)
        // Recents re-deliver the old eco://pair link; only honour a fresh one.
        intent.takeIf { b == null && it.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0 }?.data?.let(::pair) ?: startEco()
        theme = prefs.getString("theme", "System")!!
        setContent {
            val dark = when (theme) { "Dark" -> true; "Light" -> false; else -> isSystemInDarkTheme() }
            LaunchedEffect(dark) { // status bar icons follow the chosen appearance
                val t = android.graphics.Color.TRANSPARENT
                enableEdgeToEdge(if (dark) SystemBarStyle.dark(t) else SystemBarStyle.light(t, t), if (dark) SystemBarStyle.dark(t) else SystemBarStyle.light(t, t))
            }
            EcoTheme(dark) { key(resumes) { Screen() } }
        }
    }

    override fun onResume() { super.onResume(); resumes++; Eco.stopRing(); nm.cancel(3); Eco.watchClipboard(this) } // restart the clipboard log watcher in case it died
    override fun onNewIntent(i: Intent) { super.onNewIntent(i); i.data?.let(::pair) }

    private fun pair(u: Uri) {
        prefs.edit().putString("mac", u.getQueryParameter("n")).putString("pk", u.getQueryParameter("k")).putString("token", u.getQueryParameter("t")).apply()
        startEco()
    }

    private fun scan() = GmsBarcodeScanning.getClient(this, GmsBarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build())
        .startScan().addOnSuccessListener { it.rawValue?.toUri()?.takeIf { u -> u.scheme == "eco" }?.let(::pair) }

    private fun unpair() { prefs.edit().remove("mac").remove("pk").remove("token").apply(); Eco.link?.close(); stopService(Intent(this, EcoService::class.java)); Eco.state.value = State() }
    private fun granted(p: String) = checkSelfPermission(p) == PERMISSION_GRANTED
    private fun open(action: String, extra: Pair<String, String>? = null) =
        startActivity(Intent(action, "package:$packageName".toUri().takeIf { extra == null }).apply { extra?.let { putExtra(it.first, it.second) } })
    private val cdm by lazy { getSystemService(android.companion.CompanionDeviceManager::class.java) }
    private val linkUi = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { resumes++ }
    /** Android's companion link to the Mac (paired over Bluetooth): while linked, Android and phone makers' app killers leave
     *  Ecosystem running and let it use data and start its service from the background. One tap in the system's chooser. */
    private fun linkMac() {
        val f = android.companion.BluetoothDeviceFilter.Builder()
            .apply { prefs.getString("mac", null)?.let { setNamePattern(java.util.regex.Pattern.compile(java.util.regex.Pattern.quote(it))) } }.build()
        cdm.associate(android.companion.AssociationRequest.Builder().addDeviceFilter(f).setSingleDevice(true).build(), mainExecutor,
            object : android.companion.CompanionDeviceManager.Callback() {
                override fun onAssociationPending(s: android.content.IntentSender) = linkUi.launch(androidx.activity.result.IntentSenderRequest.Builder(s).build())
                override fun onAssociationCreated(i: android.companion.AssociationInfo) { resumes++ }
                override fun onFailure(e: CharSequence?) { android.widget.Toast.makeText(this@Main, "Pair the Mac over Bluetooth first (Settings › Connected devices)", android.widget.Toast.LENGTH_LONG).show() }
            })
    }
    private fun sendClipboard() = startActivity(Intent(this, Share::class.java).setAction(Share.CLIP))
    private val pick = registerForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris ->
        uris.forEach { u -> runCatching { Eco.sendFile(contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> c.moveToFirst(); c.getString(0) } ?: "file", contentResolver.openInputStream(u)!!) } }
    }

    @Composable private fun Screen() {
        if (apps) return Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { Apps { apps = false } }
        Scaffold(containerColor = MaterialTheme.colorScheme.background, bottomBar = { TabBar() }) { pad ->
            val home = tab == "Home"
            Column(Modifier.padding(pad).fillMaxSize().then(if (home) Modifier else Modifier.verticalScroll(rememberScrollState())).padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                when (tab) { "Transfer" -> Transfer(); "Devices" -> Devices(); "Settings" -> SettingsTab(); else -> Home() }
            }
        }
    }

    @Composable private fun TabBar() = Surface(Modifier.navigationBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp), shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surface) {
        Row(Modifier.padding(vertical = 8.dp)) {
            listOf("Home" to IcGrid, "Transfer" to IcSwap, "Devices" to IcMonitor, "Settings" to null).forEach { (name, icon) ->
                val c = if (tab == name) Blue else MaterialTheme.colorScheme.onSurfaceVariant
                Column(Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).clickable { tab = name }.padding(vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(icon ?: Icons.Outlined.Settings, name, Modifier.size(22.dp), tint = c)
                    Text(name, fontSize = 11.sp, color = c, modifier = Modifier.padding(top = 4.dp))
                }
            }
        }
    }

    @Composable private fun Header(title: String, sub: String, action: (@Composable () -> Unit)? = null) = Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 26.sp, fontWeight = FontWeight.Bold)
            Text(sub, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        action?.invoke()
    }

    @Composable private fun ColumnScope.Home() {
        val s by Eco.state.collectAsState()
        Header("Ecosystem", "Your devices, connected.") {
            Surface({ tab = "Settings" }, Modifier.size(44.dp), shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surface) {
                Box(contentAlignment = Alignment.Center) { Icon(IcSliders, "Settings", Modifier.size(20.dp)) }
            }
        }
        DeviceCard(s, Modifier.weight(1f)) // grows to fill the screen
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Quick actions", Modifier.weight(1f), fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            Text("See all", Modifier.clickable { tab = "Transfer" }, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Quick(IcCopy, "Clipboard", Blue, s.connected, ::sendClipboard)
            Quick(IcSend, "Files", Teal, s.connected) { pick.launch("*/*") }
            Quick(IcBell, "Ping", Amber, s.connected) { Eco.send(msg("ping")) }
            Quick(IcLock, "Lock", Purple, s.connected) { Eco.send(msg("lock")) }
        }
        Card {
            Row(Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Ecosystem tools", Modifier.weight(1f), fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                Icon(IcArrowUpRight, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Tool(IcPhone, Teal, "Device management", "Manage paired devices") { tab = "Devices" }
            HorizontalDivider(Modifier.padding(horizontal = 16.dp), 0.5.dp, MaterialTheme.colorScheme.outlineVariant)
            Tool(IcHistory, Blue, "Recent transfers", "Your shared files and history") { tab = "Transfer" }
            HorizontalDivider(Modifier.padding(horizontal = 16.dp), 0.5.dp, MaterialTheme.colorScheme.outlineVariant)
            Tool(IcMonitor, Purple, "Phone mirroring", "Show and control this phone on your Mac") { Eco.send(msg("mirror")) }
        }
    }

    @Composable private fun Transfer() {
        val s by Eco.state.collectAsState()
        val history by Eco.history.collectAsState()
        Header("Transfer", "Move things between your devices.")
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Quick(IcSend, "Send files", Teal, s.connected) { pick.launch("*/*") }
            Quick(IcCopy, "Clipboard", Blue, s.connected, ::sendClipboard)
        }
        Card {
            Text("Recent transfers", Modifier.padding(16.dp), fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            if (history.isEmpty()) Text("Files you send or receive show up here.", Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp), fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            history.forEachIndexed { i, e ->
                if (i > 0) HorizontalDivider(Modifier.padding(horizontal = 16.dp), 0.5.dp, MaterialTheme.colorScheme.outlineVariant)
                val up = e.startsWith("↑")
                Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(if (up) IcSend else IcHistory, null, Modifier.size(20.dp), tint = if (up) Teal else Blue)
                    Column(Modifier.weight(1f).padding(start = 14.dp)) {
                        Text(e.drop(2).substringBeforeLast(" · "), fontSize = 15.sp, maxLines = 1)
                        Text((if (up) "Sent to Mac · " else "Received from Mac · ") + e.substringAfterLast(" · "), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }

    @Composable private fun Devices() {
        val s by Eco.state.collectAsState()
        Header("Devices", "Manage paired devices.")
        DeviceCard(s)
        Card {
            Tool(IcCamera, Blue, if (s.mac == null) "Pair a Mac" else "Pair another Mac", "Scan the QR code in the Mac menu bar", ::scan)
            if (s.mac != null) {
                HorizontalDivider(Modifier.padding(horizontal = 16.dp), 0.5.dp, MaterialTheme.colorScheme.outlineVariant)
                Tool(IcLock, Red, "Forget this Mac", "Stop syncing with ${s.mac}", ::unpair)
            }
        }
    }

    @Composable private fun SettingsTab() {
        val ask = rememberLauncherForActivityResult(RequestPermission()) { resumes++ }
        val listener = ComponentName(this, Notifs::class.java)
        Header("Settings", "Permissions and features.")
        Column {
            Text("APPEARANCE", Modifier.padding(start = 4.dp, bottom = 8.dp), fontSize = 12.sp, letterSpacing = 0.6.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                listOf("System", "Light", "Dark").forEachIndexed { i, m ->
                    SegmentedButton(theme == m, { theme = m; prefs.edit().putString("theme", m).apply() }, SegmentedButtonDefaults.itemShape(i, 3)) { Text(m) }
                }
            }
        }
        Group("Notifications",
            { Item(IcBell, Pink, "Mirror notifications", "Show phone notifications on your Mac", nm.isNotificationListenerAccessGranted(listener)) {
                open(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS, Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME to listener.flattenToString()) } },
            { Item(IcList, Blue, "Choose apps", "Pick which apps reach your Mac") { apps = true } })
        Group("Features",
            { Item(IcPhone, Green, "Caller names", "Who's calling, with photo", granted(READ_CONTACTS)) { ask.launch(READ_CONTACTS) } },
            { Item(IcCopy, Teal, "Auto clipboard", "Copies sync without a tap · adb setup", Settings.canDrawOverlays(this@Main) &&
                ("${Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)}".contains("ClipWatch") || granted(READ_LOGS))) { open(Settings.ACTION_MANAGE_OVERLAY_PERMISSION) } },
            { Item(IcCamera, Amber, "Photo sync", "New photos and screenshots go to your Mac", granted(READ_MEDIA_IMAGES)) { ask.launch(READ_MEDIA_IMAGES) } },
            { Item(IcDrive, Blue, "Phone files on Mac", "Browse and copy files from your Mac", Environment.isExternalStorageManager()) {
                startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName"))) } })
        Group("Permissions",
            { Item(IcBell, Purple, "Notifications", "Status, rings and received files", granted(POST_NOTIFICATIONS)) { ask.launch(POST_NOTIFICATIONS) } },
            { Item(IcBattery, Green, "Run in background", "Stay connected with the screen off", getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)) {
                open(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS) } },
            { Item(IcMonitor, Blue, "Link with Mac", "Android never stops Ecosystem in the background", cdm.myAssociations.isNotEmpty(), ::linkMac) })
    }

    /** Per-app switch: off = that app's notifications never leave the phone. All launcher apps + any seen posting. */
    @Composable private fun Apps(back: () -> Unit) {
        BackHandler(onBack = back)
        var muted by remember { mutableStateOf(prefs.getStringSet("muted", setOf())!!) }
        var q by remember { mutableStateOf("") }
        val apps = remember {
            val launcher = packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0).map { it.activityInfo.packageName }
            (launcher + prefs.getStringSet("seen", setOf())!! - packageName).distinct()
                .mapNotNull { p -> runCatching { p to packageManager.getApplicationLabel(packageManager.getApplicationInfo(p, 0)).toString() }.getOrNull() }.sortedBy { it.second.lowercase() }
        }
        val shown = apps.filter { it.second.contains(q, ignoreCase = true) }
        LazyColumn(Modifier.safeDrawingPadding(), contentPadding = PaddingValues(16.dp)) {
            item {
                TextButton(back, contentPadding = PaddingValues(0.dp)) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, null); Text(" Settings", fontSize = 16.sp) }
                Text("Notifications on Mac", fontSize = 26.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(vertical = 8.dp))
                TextField(q, { q = it }, Modifier.fillMaxWidth().padding(bottom = 16.dp), placeholder = { Text("Search") }, leadingIcon = { Icon(Icons.Rounded.Search, null) },
                    singleLine = true, shape = RoundedCornerShape(12.dp),
                    colors = TextFieldDefaults.colors(focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent))
            }
            itemsIndexed(shown, key = { _, a -> a.first }) { i, (pkg, label) ->
                val icon = remember(pkg) { packageManager.getApplicationIcon(pkg).toBitmap(96, 96).asImageBitmap() }
                val r = 16.dp
                val shape = RoundedCornerShape(if (i == 0) r else 0.dp, if (i == 0) r else 0.dp, if (i == shown.lastIndex) r else 0.dp, if (i == shown.lastIndex) r else 0.dp)
                Row(Modifier.background(MaterialTheme.colorScheme.surface, shape).padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Image(icon, null, Modifier.size(34.dp))
                    Text(label, Modifier.weight(1f).padding(start = 14.dp), fontSize = 16.sp)
                    Switch(pkg !in muted, { on -> muted = if (on) muted - pkg else muted + pkg; prefs.edit().putStringSet("muted", muted).apply() },
                        colors = SwitchDefaults.colors(checkedTrackColor = Green, checkedThumbColor = Color.White, checkedBorderColor = Color.Transparent))
                }
            }
        }
    }
}

/** Connection header, MacBook in a white frame + details, then Mac battery / storage. */
@Composable fun DeviceCard(s: State, modifier: Modifier = Modifier) = Card(modifier) {
    val tall = modifier != Modifier // on Home: bigger art, spare height spread out
    val on = s.connected
    val dot = if (on) Green else if (s.mac == null) Color.Gray else Amber
    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).background(dot, CircleShape))
        Text(if (on) "  CONNECTED" else if (s.mac == null) "  NOT PAIRED" else "  OFFLINE", Modifier.weight(1f), color = dot, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.6.sp)
        Text("Local network", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    val glow = Brush.radialGradient(listOf(if (MaterialTheme.colorScheme.surface.luminance() > .5f) Color(0xFFE6E8EC) else Color(0xFF2C2D33), MaterialTheme.colorScheme.surface)) // soft light behind the Mac
    if (tall) Column(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Box(Modifier.weight(1f, fill = false).fillMaxWidth().background(glow, RoundedCornerShape(16.dp)).padding(24.dp), contentAlignment = Alignment.Center) { MacBook(on, Modifier.fillMaxWidth(.78f)) }
        Text(s.mac ?: "No Mac paired", Modifier.padding(top = 16.dp), fontSize = 22.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        Text(s.macOs.substringBefore(" (").ifEmpty { if (s.mac == null) "Pair from the Devices tab" else "macOS" }, fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 4.dp))
        if (s.mac != null) Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(7.dp).background(dot, CircleShape))
            Text(if (on) "  Online now" else "  " + (s.error ?: "Searching…"), fontSize = 14.sp, color = dot, maxLines = 1)
        }
    } else
    Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(116.dp, 92.dp).background(glow, RoundedCornerShape(10.dp)).padding(10.dp), contentAlignment = Alignment.Center) { MacBook(on, Modifier.fillMaxWidth()) }
        Column(Modifier.padding(start = 14.dp)) {
            Text(s.mac ?: "No Mac paired", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 2)
            Text(s.macOs.substringBefore(" (").ifEmpty { if (s.mac == null) "Pair from the Devices tab" else "macOS" }, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 3.dp))
            if (s.mac != null) Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(7.dp).background(dot, CircleShape))
                Text(if (on) "  Online now" else "  " + (s.error ?: "Searching…"), fontSize = 13.sp, color = dot, maxLines = 1)
            }
        }
    }
    HorizontalDivider(Modifier.padding(16.dp), 0.5.dp, MaterialTheme.colorScheme.outlineVariant)
    Row(Modifier.height(IntrinsicSize.Min).padding(start = 16.dp, end = 16.dp, bottom = 16.dp)) {
        Metric(IcBattery, Green, if (on && s.macBat >= 0) "${s.macBat}%" else "—", if (s.macChg) "Charging" else "Battery", if (on) s.macBat / 100f else 0f)
        VerticalDivider(Modifier.padding(horizontal = 14.dp), 0.5.dp, MaterialTheme.colorScheme.outlineVariant) // splits battery | storage
        Metric(IcDrive, Purple, if (on && s.macFree >= 0) "${s.macFree} GB" else "—", if (s.macTotal > 0) "Free of ${s.macTotal} GB" else "Storage available", if (on && s.macTotal > 0) 1 - s.macFree / s.macTotal.toFloat() else 0f)
    }
}

/** Metric with a donut chart beside it (track + animated arc, percent in the middle). */
@Composable fun RowScope.Metric(icon: ImageVector, tint: Color, value: String, label: String, level: Float) = Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, Modifier.size(18.dp), tint = tint)
            Text("  $value", fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
        }
        Text(label, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
    }
    val lv by animateFloatAsState(level.coerceIn(0f, 1f), tween(900))
    val track = MaterialTheme.colorScheme.outlineVariant
    Box(Modifier.weight(1f), contentAlignment = androidx.compose.ui.BiasAlignment(.55f, 0f)) { Box(Modifier.size(46.dp), contentAlignment = Alignment.Center) { // centered in the space after the number
        Canvas(Modifier.matchParentSize()) {
            val s = 5.dp.toPx(); val tl = Offset(s / 2, s / 2); val sz = Size(size.width - s, size.height - s)
            drawArc(track, 0f, 360f, false, tl, sz, style = Stroke(s))
            drawArc(tint, -90f, 360f * lv, false, tl, sz, style = Stroke(s, cap = StrokeCap.Round))
        }
        Text("${(lv * 100).roundToInt()}%", fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
    } }
}

@Composable fun Card(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) =
    Surface(modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surface) { Column(content = content) }

@Composable fun RowScope.Quick(icon: ImageVector, label: String, tint: Color, enabled: Boolean, onClick: () -> Unit) =
    Surface(onClick, Modifier.weight(1f).alpha(if (enabled) 1f else .45f), enabled = enabled, shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.padding(vertical = 14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(icon, null, Modifier.size(24.dp), tint = tint)
            Text(label, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp), maxLines = 1)
        }
    }

@Composable fun Tool(icon: ImageVector, tint: Color, title: String, sub: String, onClick: () -> Unit) =
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(22.dp), tint = tint)
        Column(Modifier.weight(1f).padding(start = 14.dp)) {
            Text(title, fontSize = 16.sp, fontWeight = FontWeight.Medium)
            Text(sub, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(IcChevron, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }

/** Grouped settings card with a caption. */
@Composable fun Group(title: String, vararg rows: @Composable () -> Unit) = Column {
    Text(title.uppercase(), Modifier.padding(start = 4.dp, bottom = 8.dp), fontSize = 12.sp, letterSpacing = 0.6.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Card { rows.forEachIndexed { i, r -> if (i > 0) HorizontalDivider(Modifier.padding(start = 52.dp), 0.5.dp, MaterialTheme.colorScheme.outlineVariant); r() } }
}

/** Settings row. ok = true ✓, false "Allow" pill, null chevron. */
@Composable fun Item(icon: ImageVector, tint: Color, title: String, sub: String, ok: Boolean? = null, onClick: () -> Unit) =
    Row(Modifier.fillMaxWidth().clickable(enabled = ok != true, onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(22.dp), tint = tint)
        Column(Modifier.weight(1f).padding(start = 14.dp)) {
            Text(title, fontSize = 16.sp)
            Text(sub, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        when (ok) {
            true -> Icon(Icons.Rounded.CheckCircle, "Done", tint = Green)
            false -> Text("Allow", Modifier.background(Blue.copy(alpha = .14f), CircleShape).padding(horizontal = 14.dp, vertical = 6.dp), color = Blue, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            null -> Icon(IcChevron, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }

/** Illustrated MacBook, front view: aluminium lid, slim bezel + notch, wallpaper with glass sheen, hinge, perspective deck, front lip, soft shadow. */
@Composable fun MacBook(on: Boolean, modifier: Modifier = Modifier) = Canvas(modifier.aspectRatio(1.62f)) {
    val w = size.width; val h = size.height
    val lidW = w * .80f; val lx = (w - lidW) / 2; val lidH = h * .82f; val deck = h * .035f; val lip = h * .03f
    drawOval(Brush.radialGradient(listOf(Color.Black.copy(alpha = .45f), Color.Transparent), Offset(w / 2, lidH + deck + lip), w * .5f),
        Offset(0f, lidH + deck), Size(w, lip * 4))                                                                          // shadow
    drawRoundRect(Brush.verticalGradient(listOf(Color(0xFFE2E4E8), Color(0xFFA9ACB3)), 0f, lidH), Offset(lx, 0f), Size(lidW, lidH), CornerRadius(w * .03f)) // lid
    val b = w * .005f
    drawRoundRect(Color(0xFF050506), Offset(lx + b, b), Size(lidW - 2 * b, lidH - 2 * b), CornerRadius(w * .027f))       // bezel
    val d = w * .014f; val o = Offset(lx + d, d); val ds = Size(lidW - 2 * d, lidH - d * 2.2f)
    if (on) {
        drawRoundRect(Brush.linearGradient(listOf(Color(0xFF0B1530), Color(0xFF1D3F91), Color(0xFF4F8DF0), Color(0xFFA5C8FF)), o, Offset(o.x + ds.width, o.y + ds.height)), o, ds, CornerRadius(w * .01f))
        clipRect(o.x, o.y, o.x + ds.width, o.y + ds.height) {
            for (k in 0..3) drawOval(Color.White.copy(alpha = .07f), Offset(o.x - ds.width * (.45f - k * .18f), o.y + ds.height * (.25f + k * .13f)), Size(ds.width * 1.5f, ds.height * 1.1f)) // wallpaper waves
            drawPath(androidx.compose.ui.graphics.Path().apply { moveTo(o.x, o.y); lineTo(o.x + ds.width * .55f, o.y); lineTo(o.x, o.y + ds.height * .8f); close() },
                Color.White.copy(alpha = .05f))                                                                                 // glass sheen
            drawRect(Color.Black.copy(alpha = .25f), o, Size(ds.width, ds.height * .045f))                                       // menu bar
        }
    } else drawRoundRect(Color(0xFF0E0E10), o, ds, CornerRadius(w * .01f))
    drawRoundRect(Color(0xFF050506), Offset(w / 2 - w * .04f, o.y - 1f), Size(w * .08f, ds.height * .055f), CornerRadius(w * .008f))   // notch
    drawRect(Color(0xFF2B2C30), Offset(lx + w * .06f, lidH - h * .012f), Size(lidW - w * .12f, h * .012f))                     // hinge
    drawPath(androidx.compose.ui.graphics.Path().apply { moveTo(lx - w * .05f, lidH); lineTo(lx + lidW + w * .05f, lidH); lineTo(w, lidH + deck); lineTo(0f, lidH + deck); close() },
        Brush.verticalGradient(listOf(Color(0xFFCFD1D6), Color(0xFFE9EAED)), lidH, lidH + deck))                                  // deck
    drawRoundRect(Brush.verticalGradient(listOf(Color(0xFFC3C5CA), Color(0xFF8E9197)), lidH + deck, lidH + deck + lip), Offset(0f, lidH + deck), Size(w, lip), CornerRadius(lip)) // lip
    drawRoundRect(Color(0xFF7D8086), Offset(w / 2 - w * .07f, lidH + deck), Size(w * .14f, lip * .45f), CornerRadius(lip * .4f))       // thumb notch
}
