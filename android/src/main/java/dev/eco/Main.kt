package dev.eco

import android.Manifest.permission.POST_NOTIFICATIONS
import android.Manifest.permission.READ_CONTACTS
import android.Manifest.permission.READ_MEDIA_IMAGES
import android.provider.Settings
import android.content.Intent
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.content.ComponentName
import android.provider.Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS
import android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS
import android.provider.Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Search
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.drawable.toBitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning

class Main : ComponentActivity() {
    private var resumes by mutableIntStateOf(0)

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        enableEdgeToEdge()
        // Recents re-deliver the old eco://pair link; only honour a fresh one.
        intent.takeIf { b == null && it.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0 }?.data?.let(::pair) ?: startEco()
        setContent {
            MaterialTheme(if (isSystemInDarkTheme()) dynamicDarkColorScheme(this) else dynamicLightColorScheme(this)) { key(resumes) { Screen() } }
        }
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

    @Composable private fun Screen() {
        val s by Eco.state.collectAsState()
        val notif = rememberLauncherForActivityResult(RequestPermission()) { resumes++ }
        var apps by remember { mutableStateOf(false) }
        Surface(Modifier.fillMaxSize()) { if (apps) Apps { apps = false } else Column(Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text("Ecosystem", style = MaterialTheme.typography.displaySmall, modifier = Modifier.padding(top = 24.dp, bottom = 8.dp))
            Status(s)
            if (s.mac == null) Button(::scan, Modifier.fillMaxWidth().height(56.dp)) { Text("Pair with Mac") }
            else Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button({ startActivity(Intent(this@Main, Share::class.java).setAction(Share.CLIP)) }, Modifier.weight(1f).height(56.dp), enabled = s.connected) { Text("Send clipboard") }
                FilledTonalButton({ Eco.send(msg("ping")) }, Modifier.weight(1f).height(56.dp), enabled = s.connected) {
                    Icon(Icons.Rounded.Notifications, null); Spacer(Modifier.width(8.dp)); Text("Ping Mac")
                }
            }
            Text("Setup", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 16.dp))
            val listener = ComponentName(this@Main, Notifs::class.java)
            Setup("Mirror notifications", "Show phone notifications on your Mac", nm.isNotificationListenerAccessGranted(listener)) {
                startActivity(Intent(ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS).putExtra(EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, listener.flattenToString()))
            }
            ListItem(headlineContent = { Text("Choose apps") }, supportingContent = { Text("Pick which apps' notifications reach your Mac") },
                trailingContent = { Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null) },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent), modifier = Modifier.clickable { apps = true })
            Setup("Caller names", "Show who's calling, with photo, on your Mac", checkSelfPermission(READ_CONTACTS) == PERMISSION_GRANTED) { notif.launch(READ_CONTACTS) }
            Setup("Auto clipboard", "Copies on phone reach Mac without a tap (needs adb setup)", Settings.canDrawOverlays(this@Main) &&
                checkSelfPermission(android.Manifest.permission.READ_LOGS) == PERMISSION_GRANTED) { startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, "package:$packageName".toUri())) }
            Setup("Photo sync", "New photos and screenshots go to your Mac", checkSelfPermission(READ_MEDIA_IMAGES) == PERMISSION_GRANTED) { notif.launch(READ_MEDIA_IMAGES) }
            Setup("Notifications", "Connection status, rings and files", checkSelfPermission(POST_NOTIFICATIONS) == PERMISSION_GRANTED) { notif.launch(POST_NOTIFICATIONS) }
            Setup("Run in background", "Stay connected with the screen off", getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)) {
                startActivity(Intent(ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, "package:$packageName".toUri()))
            }
            if (s.mac != null) TextButton(::unpair) { Text("Unpair") }
        } }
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
        LazyColumn(Modifier.safeDrawingPadding()) {
            item {
                Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(back) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") }
                    Text("Notifications on Mac", style = MaterialTheme.typography.titleLarge)
                }
                OutlinedTextField(q, { q = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), placeholder = { Text("Search apps") },
                    leadingIcon = { Icon(Icons.Rounded.Search, null) }, singleLine = true, shape = CircleShape)
            }
            items(apps.filter { it.second.contains(q, ignoreCase = true) }, key = { it.first }) { (pkg, label) ->
                val icon = remember(pkg) { packageManager.getApplicationIcon(pkg).toBitmap(96, 96).asImageBitmap() }
                ListItem(headlineContent = { Text(label) }, leadingContent = { Image(icon, null, Modifier.size(40.dp)) },
                    trailingContent = { Switch(pkg !in muted, { on -> muted = if (on) muted - pkg else muted + pkg; prefs.edit().putStringSet("muted", muted).apply() }) })
            }
        }
    }
}

@Composable fun Status(s: State) = ElevatedCard(Modifier.fillMaxWidth()) {
    Row(Modifier.padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
        val bg by animateColorAsState(if (s.connected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant)
        Icon(painterResource(R.drawable.ic_devices), null, Modifier.size(56.dp).background(bg, CircleShape).padding(14.dp))
        Column(Modifier.padding(start = 16.dp)) {
            Text(when { s.mac == null -> "Not paired"; s.connected -> "Connected"; else -> "Searching…" }, style = MaterialTheme.typography.titleLarge)
            Text(listOfNotNull(s.mac, s.error.takeIf { !s.connected }).joinToString(" · ").ifEmpty { "Scan the QR code on your Mac" }, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable fun Setup(title: String, sub: String, ok: Boolean, fix: () -> Unit) = ListItem(
    headlineContent = { Text(title) },
    supportingContent = { Text(sub) },
    trailingContent = { if (ok) Icon(Icons.Rounded.CheckCircle, "Done", tint = MaterialTheme.colorScheme.primary) else TextButton(fix) { Text("Allow") } },
    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
)
