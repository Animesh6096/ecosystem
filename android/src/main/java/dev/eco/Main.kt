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
import android.provider.OpenableColumns
import android.provider.Settings
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.ui.graphics.Path
import kotlin.math.PI
import kotlin.math.sin
import androidx.compose.foundation.Canvas
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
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
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.List
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import androidx.core.net.toUri
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning

// Apple system colors + brand gradient (same as the app icon).
val Blue = Color(0xFF0A84FF); val Green = Color(0xFF30C759); val Orange = Color(0xFFFF9500); val Red = Color(0xFFFF3B30)
val Teal = Color(0xFF30B0C7); val Purple = Color(0xFFAF52DE); val Indigo = Color(0xFF5856D6)
val Brand = Brush.linearGradient(listOf(Color(0xFF3B82F6), Color(0xFF14B8A6)))

/** Material path string → white-filled icon (keeps us off the large icons library). */
fun vec(d: String) = ImageVector.Builder(defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
    .addPath(PathParser().parsePathString(d).toNodes(), fill = SolidColor(Color.White)).build()
val ClipIcon = vec("M16,1H4c-1.1,0 -2,0.9 -2,2v14h2V3h12V1zM19,5H8c-1.1,0 -2,0.9 -2,2v14c0,1.1 0.9,2 2,2h11c1.1,0 2,-0.9 2,-2V7c0,-1.1 -0.9,-2 -2,-2zM19,21H8V7h11v14z")
val PhotoIcon = vec("M21,19V5c0,-1.1 -0.9,-2 -2,-2H5c-1.1,0 -2,0.9 -2,2v14c0,1.1 0.9,2 2,2h14c1.1,0 2,-0.9 2,-2zM8.5,13.5l2.5,3.01L14.5,12l4.5,6H5l3.5,-4.5z")
val BatteryIcon = vec("M15.67,4H14V2h-4v2H8.33C7.6,4 7,4.6 7,5.33v15.33C7,21.4 7.6,22 8.33,22h7.33c0.74,0 1.34,-0.6 1.34,-1.33V5.33C17,4.6 16.4,4 15.67,4z")
val DiskIcon = vec("M19,3H5c-1.11,0 -2,0.9 -2,2v14c0,1.1 0.89,2 2,2h14c1.1,0 2,-0.9 2,-2V5c0,-1.1 -0.9,-2 -2,-2zM12,18c-1.66,0 -3,-1.34 -3,-3s1.34,-3 3,-3 3,1.34 3,3 -1.34,3 -3,3zM15,9H5V5h10v4z")

@Composable fun EcoTheme(content: @Composable () -> Unit) = MaterialTheme(
    if (isSystemInDarkTheme()) darkColorScheme(primary = Blue, background = Color.Black, surface = Color(0xFF1C1C1E), onSurfaceVariant = Color(0xFF8E8E93), outlineVariant = Color(0xFF38383A))
    else lightColorScheme(primary = Blue, background = Color(0xFFF2F2F7), surface = Color.White, onSurfaceVariant = Color(0xFF6C6C70), outlineVariant = Color(0xFFD1D1D6)),
    content = content)

class Main : ComponentActivity() {
    private var resumes by mutableIntStateOf(0)

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        enableEdgeToEdge()
        // Recents re-deliver the old eco://pair link; only honour a fresh one.
        intent.takeIf { b == null && it.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0 }?.data?.let(::pair) ?: startEco()
        setContent { EcoTheme { key(resumes) { Screen() } } }
    }

    override fun onResume() { super.onResume(); resumes++; Eco.stopRing(); nm.cancel(3) }
    override fun onNewIntent(i: Intent) { super.onNewIntent(i); i.data?.let(::pair) }

    private fun pair(u: Uri) {
        prefs.edit().putString("mac", u.getQueryParameter("n")).putString("pk", u.getQueryParameter("k")).putString("token", u.getQueryParameter("t")).apply()
        startEco()
    }

    private fun scan() = GmsBarcodeScanning.getClient(this, GmsBarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build())
        .startScan().addOnSuccessListener { it.rawValue?.toUri()?.takeIf { u -> u.scheme == "eco" }?.let(::pair) }

    private fun unpair() { prefs.edit().clear().apply(); Eco.link?.close(); stopService(Intent(this, EcoService::class.java)); Eco.state.value = State() }
    private fun granted(p: String) = checkSelfPermission(p) == PERMISSION_GRANTED
    private fun open(action: String, extra: Pair<String, String>? = null) =
        startActivity(Intent(action, "package:$packageName".toUri().takeIf { extra == null }).apply { extra?.let { putExtra(it.first, it.second) } })

    @Composable private fun Screen() {
        var page by remember { mutableStateOf("home") }
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            when (page) {
                "settings" -> Settings({ page = "home" }) { page = "apps" }
                "apps" -> Apps { page = "settings" }
                else -> Home { page = "settings" }
            }
        }
    }

    private val pick = registerForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris ->
        uris.forEach { u -> runCatching { Eco.sendFile(contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> c.moveToFirst(); c.getString(0) } ?: "file", contentResolver.openInputStream(u)!!) } }
    }

    /** Tiled home: Mac tile (illustration + status), Mac stats, four big action tiles. Everything else lives in Settings. */
    @Composable private fun Home(settings: () -> Unit) {
        val s by Eco.state.collectAsState()
        val on = s.connected
        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) { // tiles stretch to fill the screen
            Row(Modifier.padding(start = 4.dp, top = 8.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Ecosystem", Modifier.weight(1f), fontSize = 30.sp, fontWeight = FontWeight.Bold)
                IconButton(settings) { Icon(Icons.Rounded.Settings, "Settings", Modifier.size(28.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            Tile(Modifier.fillMaxWidth().weight(1.5f)) {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) { MacBook(on, Modifier.fillMaxHeight(.9f)) }
                Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(s.mac ?: "No Mac paired", fontSize = 20.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                        Text(if (s.mac == null) "Scan the QR code on your Mac" else s.macOs.substringBefore(" (").ifEmpty { if (on) "Connected" else s.error ?: "Searching…" },
                            fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                    }
                    val dot by animateColorAsState(if (on) Green else Orange)
                    if (s.mac != null) Row(Modifier.background(dot.copy(alpha = .14f), CircleShape).padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(8.dp).background(dot, CircleShape)); Text(if (on) "  Connected" else "  Offline", color = dot, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }
            if (s.mac == null) Button(::scan, Modifier.fillMaxWidth().height(54.dp), shape = RoundedCornerShape(16.dp)) { Text("Pair with Mac", fontSize = 17.sp, fontWeight = FontWeight.SemiBold) }
            else {
                Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Stat(BatteryIcon, if (on && s.macBat >= 0) "${s.macBat}%" else "—", if (s.macChg) "Mac charging" else "Mac battery", s.macBat / 100f, Green)
                    Stat(DiskIcon, if (on && s.macFree >= 0) "${s.macFree} GB" else "—", "Free of ${s.macTotal} GB", if (s.macTotal > 0) 1 - s.macFree / s.macTotal.toFloat() else 0f, Purple)
                }
                Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Act(ClipIcon, Blue, "Clipboard", "Send what you copied", on) { startActivity(Intent(this@Main, Share::class.java).setAction(Share.CLIP)) }
                    Act(Icons.Rounded.Share, Teal, "Send files", "Photos, docs, anything", on) { pick.launch("*/*") }
                }
                Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Act(Icons.Rounded.Notifications, Orange, "Ping Mac", "Show an alert on Mac", on) { Eco.send(msg("ping")) }
                    Act(Icons.Rounded.Lock, Indigo, "Lock Mac", "Sleep the display", on) { Eco.send(msg("lock")) }
                }
            }
        }
    }

    @Composable private fun Settings(back: () -> Unit, apps: () -> Unit) {
        BackHandler(onBack = back)
        val s by Eco.state.collectAsState()
        val ask = rememberLauncherForActivityResult(RequestPermission()) { resumes++ }
        val listener = ComponentName(this, Notifs::class.java)
        Column(Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(22.dp)) {
            Column {
                TextButton(back, contentPadding = PaddingValues(0.dp)) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, null); Text(" Ecosystem", fontSize = 17.sp) }
                Text("Settings", fontSize = 30.sp, fontWeight = FontWeight.Bold)
            }
            Group("Notifications",
                { Item(Icons.Rounded.Notifications, Red, "Mirror notifications", "Show phone notifications on your Mac", nm.isNotificationListenerAccessGranted(listener)) {
                    open(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS, Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME to listener.flattenToString()) } },
                { Item(Icons.AutoMirrored.Rounded.List, Blue, "Choose apps", "Pick which apps reach your Mac", onClick = apps) })
            Group("Features",
                { Item(Icons.Rounded.Phone, Green, "Caller names", "Who's calling, with photo", granted(READ_CONTACTS)) { ask.launch(READ_CONTACTS) } },
                { Item(ClipIcon, Teal, "Auto clipboard", "Copies sync without a tap · adb setup", Settings.canDrawOverlays(this@Main) && granted(READ_LOGS)) { open(Settings.ACTION_MANAGE_OVERLAY_PERMISSION) } },
                { Item(PhotoIcon, Orange, "Photo sync", "New photos and screenshots go to your Mac", granted(READ_MEDIA_IMAGES)) { ask.launch(READ_MEDIA_IMAGES) } })
            Group("Permissions",
                { Item(Icons.Rounded.Notifications, Purple, "Notifications", "Status, rings and received files", granted(POST_NOTIFICATIONS)) { ask.launch(POST_NOTIFICATIONS) } },
                { Item(BatteryIcon, Green, "Run in background", "Stay connected with the screen off", getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)) {
                    open(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS) } })
            if (s.mac != null) Group(null, { Text("Unpair Mac", Modifier.fillMaxWidth().clickable { unpair(); back() }.padding(16.dp), color = Red, fontSize = 17.sp) })
        }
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
                TextButton(back, contentPadding = PaddingValues(0.dp)) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, null); Text(" Ecosystem", fontSize = 17.sp) }
                Text("Notifications on Mac", fontSize = 30.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(vertical = 8.dp))
                TextField(q, { q = it }, Modifier.fillMaxWidth().padding(bottom = 16.dp), placeholder = { Text("Search") }, leadingIcon = { Icon(Icons.Rounded.Search, null) },
                    singleLine = true, shape = RoundedCornerShape(12.dp),
                    colors = TextFieldDefaults.colors(focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent))
            }
            itemsIndexed(shown, key = { _, a -> a.first }) { i, (pkg, label) ->
                val icon = remember(pkg) { packageManager.getApplicationIcon(pkg).toBitmap(96, 96).asImageBitmap() }
                val r = 14.dp
                val shape = RoundedCornerShape(if (i == 0) r else 0.dp, if (i == 0) r else 0.dp, if (i == shown.lastIndex) r else 0.dp, if (i == shown.lastIndex) r else 0.dp)
                Row(Modifier.background(MaterialTheme.colorScheme.surface, shape).padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Image(icon, null, Modifier.size(34.dp))
                    Text(label, Modifier.weight(1f).padding(start = 14.dp), fontSize = 17.sp)
                    Switch(pkg !in muted, { on -> muted = if (on) muted - pkg else muted + pkg; prefs.edit().putStringSet("muted", muted).apply() },
                        colors = SwitchDefaults.colors(checkedTrackColor = Green, checkedThumbColor = Color.White, checkedBorderColor = Color.Transparent))
                }
            }
        }
    }
}

/** Illustrated MacBook (canvas): aluminium lid, black bezel + notch, macOS-style wallpaper when connected, dark when not, silver base. */
@Composable fun MacBook(on: Boolean, modifier: Modifier = Modifier) {
    val glow by animateFloatAsState(if (on) 1f else 0f)
    Canvas(modifier.aspectRatio(1.6f)) {
        val w = size.width; val lidW = w * .84f; val lx = (w - lidW) / 2; val lidH = size.height * .84f; val r = w * .035f
        drawOval(Color.Black.copy(alpha = .12f), Offset(w * .06f, size.height * .9f), Size(w * .88f, size.height * .08f)) // shadow
        drawRoundRect(Color(0xFFC4C6CB), Offset(lx, 0f), Size(lidW, lidH), CornerRadius(r))                       // aluminium edge
        val b = w * .008f
        drawRoundRect(Color(0xFF0B0B0C), Offset(lx + b, b), Size(lidW - 2 * b, lidH - b), CornerRadius(r * .9f))  // bezel
        val d = w * .02f; val o = Offset(lx + d, d * 1.1f); val ds = Size(lidW - 2 * d, lidH - d * 2f)
        drawRoundRect(Color(0xFF151517), o, ds, CornerRadius(w * .008f))                                           // display off
        drawRoundRect(Brush.linearGradient(listOf(Color(0xFF1B2A6B), Color(0xFF3557C8), Color(0xFF6E9BEA)), o, Offset(o.x + ds.width, o.y + ds.height)),
            o, ds, CornerRadius(w * .008f), alpha = glow)                                                           // wallpaper
        clipRect(o.x, o.y, o.x + ds.width, o.y + ds.height) { drawOval(Color.White.copy(alpha = .10f * glow), Offset(o.x - ds.width * .25f, o.y + ds.height * .5f), Size(ds.width * 1.5f, ds.height * .9f)) }
        drawRect(Color.White.copy(alpha = .14f * glow), o, Size(ds.width, ds.height * .05f))                       // menu bar
        drawRoundRect(Color(0xFF0B0B0C), Offset(w / 2 - w * .045f, o.y), Size(w * .09f, ds.height * .06f), CornerRadius(w * .008f)) // notch
        val by = lidH; val bh = size.height * .07f
        drawRoundRect(Brush.verticalGradient(listOf(Color(0xFFE6E7EA), Color(0xFFA9ABB1)), by, by + bh), Offset(0f, by), Size(w, bh), CornerRadius(w * .02f)) // base
        drawRoundRect(Color(0xFF9C9EA4), Offset(w / 2 - w * .075f, by), Size(w * .15f, bh * .38f), CornerRadius(w * .01f))    // thumb notch
    }
}

/** Rounded card tile; clickable when onClick given. */
@Composable fun Tile(modifier: Modifier, enabled: Boolean = true, onClick: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) =
    Surface(onClick ?: {}, modifier.alpha(if (enabled) 1f else .45f), enabled = enabled && onClick != null, shape = RoundedCornerShape(22.dp), color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.padding(16.dp), content = content)
    }

/** Stat tile with liquid filling to `level` (0..1) and a gently moving wave on top. */
@Composable fun RowScope.Stat(icon: ImageVector, value: String, label: String, level: Float, tint: Color) {
    val lvl by animateFloatAsState(level.coerceIn(0f, 1f), tween(1200))
    val phase by rememberInfiniteTransition().animateFloat(0f, 2 * PI.toFloat(), infiniteRepeatable(tween(2600, easing = LinearEasing)))
    Box(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(22.dp)).background(MaterialTheme.colorScheme.surface)) {
        Canvas(Modifier.matchParentSize()) {
            for ((shift, a) in listOf(0f to .16f, PI.toFloat() to .09f)) { // two offset waves = depth
                val top = size.height * (1 - lvl); val amp = 5.dp.toPx()
                drawPath(Path().apply {
                    moveTo(0f, size.height); lineTo(0f, top)
                    for (x in 0..size.width.toInt() step 6) lineTo(x.toFloat(), top + amp * sin(x / size.width * 2 * PI.toFloat() + phase + shift))
                    lineTo(size.width, size.height); close()
                }, tint.copy(alpha = a))
            }
        }
        Column(Modifier.padding(16.dp)) {
            Icon(icon, null, Modifier.size(26.dp), tint = tint)
            Text(value, Modifier.padding(top = 14.dp), fontSize = 30.sp, fontWeight = FontWeight.SemiBold)
            Text(label, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable fun RowScope.Act(icon: ImageVector, tint: Color, title: String, sub: String, enabled: Boolean, onClick: () -> Unit) = Tile(Modifier.weight(1f).fillMaxHeight(), enabled, onClick) {
    Icon(icon, null, Modifier.size(44.dp).background(tint.copy(alpha = .15f), RoundedCornerShape(12.dp)).padding(10.dp), tint = tint)
    Spacer(Modifier.weight(1f))
    Text(title, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
    Text(sub, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
}

/** iOS-style inset group: optional caption + rounded card with hairline dividers. */
@Composable fun Group(title: String?, vararg rows: @Composable () -> Unit) = Column {
    title?.let { Text(it.uppercase(), Modifier.padding(start = 16.dp, bottom = 6.dp), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surface) {
        Column { rows.forEachIndexed { i, r -> if (i > 0) HorizontalDivider(Modifier.padding(start = 58.dp), 0.5.dp, MaterialTheme.colorScheme.outlineVariant); r() } }
    }
}

/** Row with a colored rounded-square icon. ok = true ✓, false "Allow" pill, null chevron. */
@Composable fun Item(icon: ImageVector, tint: Color, title: String, sub: String, ok: Boolean? = null, onClick: () -> Unit) =
    Row(Modifier.fillMaxWidth().clickable(enabled = ok != true, onClick = onClick).padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(30.dp).background(tint, RoundedCornerShape(7.dp)).padding(6.dp), tint = Color.White)
        Column(Modifier.weight(1f).padding(start = 14.dp)) {
            Text(title, fontSize = 17.sp)
            Text(sub, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        when (ok) {
            true -> Icon(Icons.Rounded.CheckCircle, "Done", tint = Green)
            false -> Text("Allow", Modifier.background(Blue.copy(alpha = .12f), CircleShape).padding(horizontal = 14.dp, vertical = 6.dp), color = Blue, fontWeight = FontWeight.SemiBold)
            null -> Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
