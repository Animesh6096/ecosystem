package dev.eco

import android.Manifest.permission.READ_CONTACTS
import android.app.Activity
import android.app.Notification
import android.app.Person
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.provider.ContactsContract.PhoneLookup
import java.io.ByteArrayOutputStream
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Intent
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.widget.Toast

/** Mirrors notifications, relays incoming calls (via the dialer's own call notification) and media sessions. */
class Notifs : NotificationListenerService() {
    private var call: StatusBarNotification? = null
    private var muted = false
    private var media: MediaController? = null
    private val mediaCb = object : MediaController.Callback() {
        override fun onMetadataChanged(m: MediaMetadata?) = pushMedia()
        override fun onPlaybackStateChanged(s: PlaybackState?) = pushMedia()
    }

    override fun onListenerConnected() {
        Eco.notifs = this
        val msm = getSystemService(MediaSessionManager::class.java)
        val me = ComponentName(this, Notifs::class.java)
        msm.addOnActiveSessionsChangedListener({ watch(it) }, me)
        watch(msm.getActiveSessions(me))
        // Answered on the phone (cellular or VoIP like Messenger) → audio mode goes in-call → close the Mac banner.
        getSystemService(AudioManager::class.java).addOnModeChangedListener(mainExecutor) { if (call != null && inCall()) endCall() }
    }

    private fun inCall() = getSystemService(AudioManager::class.java).mode.let { it == AudioManager.MODE_IN_CALL || it == AudioManager.MODE_IN_COMMUNICATION }
    override fun onListenerDisconnected() { Eco.notifs = null }

    override fun onNotificationRemoved(s: StatusBarNotification) {
        if (s.key == call?.key) endCall()
        Eco.send(msg("unnotif", "key" to s.key))
    }

    override fun onNotificationPosted(s: StatusBarNotification) {
        val n = s.notification
        val title = n.extras.getCharSequence(Notification.EXTRA_TITLE)
        if (n.category == Notification.CATEGORY_CALL) { // ringing calls carry an answer intent; it disappears once answered
            if (n.extras.containsKey(Notification.EXTRA_ANSWER_INTENT) && !inCall()) { if (call?.key != s.key) caller(n, title); call = s }
            else if (s.key == call?.key) endCall()
            return
        }
        if (s.isOngoing || s.packageName == packageName || n.flags and Notification.FLAG_GROUP_SUMMARY != 0 || title == null) return
        val seen = prefs.getStringSet("seen", setOf())!!
        if (s.packageName !in seen) prefs.edit().putStringSet("seen", seen + s.packageName).apply() // feeds the "Notifications on Mac" list
        if (s.packageName in prefs.getStringSet("muted", setOf())!!) return
        Eco.send(msg("notif", "key" to s.key, "pkg" to s.packageName, "title" to "$title", "text" to "${n.extras.getCharSequence(Notification.EXTRA_TEXT) ?: ""}",
            "app" to "${packageManager.getApplicationLabel(packageManager.getApplicationInfo(s.packageName, 0))}",
            "reply" to (n.actions?.any { it.remoteInputs != null } == true)))
    }

    fun reply(key: String, text: String) {
        val a = activeNotifications.find { it.key == key }?.notification?.actions?.find { it.remoteInputs != null } ?: return
        val i = Intent().also { RemoteInput.addResultsToIntent(a.remoteInputs, it, Bundle().apply { a.remoteInputs.forEach { r -> putCharSequence(r.resultKey, text) } }) }
        a.actionIntent.send(this, 0, i)
    }

    fun callAction(act: String) {
        val x = call?.notification?.extras ?: return
        when (act) {
            "answer" -> x.getParcelable(Notification.EXTRA_ANSWER_INTENT, PendingIntent::class.java)?.send()
            "decline" -> x.getParcelable(Notification.EXTRA_DECLINE_INTENT, PendingIntent::class.java)?.send()
            "silence" -> runCatching { audio(AudioManager.ADJUST_MUTE); muted = true }
        }
    }

    /** Name + 120px JPEG photo: from the call notification's Person, else the contact found by number. */
    private fun caller(n: Notification, title: CharSequence?) {
        val p = n.extras.getParcelable(Notification.EXTRA_CALL_PERSON, Person::class.java)
        val c = p?.uri?.takeIf { it.startsWith("tel:") && checkSelfPermission(READ_CONTACTS) == PERMISSION_GRANTED }?.let { tel ->
            runCatching { contentResolver.query(Uri.withAppendedPath(PhoneLookup.CONTENT_FILTER_URI, Uri.encode(tel.drop(4))), arrayOf(PhoneLookup.DISPLAY_NAME, PhoneLookup.PHOTO_THUMBNAIL_URI), null, null, null)
                ?.use { if (it.moveToFirst()) it.getString(0) to it.getString(1) else null } }.getOrNull()
        }
        val d = p?.icon?.loadDrawable(this) ?: c?.second?.let { Drawable.createFromStream(contentResolver.openInputStream(Uri.parse(it)), null) }
        val photo = d?.let { Bitmap.createBitmap(120, 120, Bitmap.Config.ARGB_8888).also { b -> it.setBounds(0, 0, 120, 120); it.draw(Canvas(b)) } }
            ?.let { ByteArrayOutputStream().also { o -> it.compress(Bitmap.CompressFormat.JPEG, 85, o) }.toByteArray().b64() } ?: ""
        Eco.send(msg("call", "name" to "${c?.first ?: p?.name ?: title ?: "Unknown caller"}", "photo" to photo))
    }

    private fun endCall() {
        call = null; Eco.send(msg("callend"))
        if (muted) runCatching { audio(AudioManager.ADJUST_UNMUTE); muted = false }
    }

    private fun audio(dir: Int) = getSystemService(AudioManager::class.java).adjustStreamVolume(AudioManager.STREAM_RING, dir, 0)

    private fun watch(list: List<MediaController>?) {
        media?.unregisterCallback(mediaCb)
        media = list?.firstOrNull()?.also { it.registerCallback(mediaCb) }
        pushMedia()
    }

    fun pushMedia() {
        val md = media?.metadata
        Eco.send(msg("media", "title" to (md?.getString(MediaMetadata.METADATA_KEY_TITLE) ?: ""), "artist" to (md?.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: ""),
            "playing" to (media?.playbackState?.state == PlaybackState.STATE_PLAYING)))
    }

    fun control(cmd: String) = media?.transportControls?.run { when (cmd) { "play" -> play(); "pause" -> pause(); "next" -> skipToNext(); "prev" -> skipToPrevious() } }
}

/** Invisible activity: sends shared links/text/files, or (action CLIP) the clipboard once it has window focus. */
class Share : Activity() {
    companion object { const val CLIP = "dev.eco.CLIP" }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        if (intent.action == CLIP) return
        val uris = intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java) ?: listOfNotNull(intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java))
        uris.forEach { runCatching { Eco.sendFile(name(it), contentResolver.openInputStream(it)!!) } } // open now, while we hold the URI grant
        val text = intent.getStringExtra(Intent.EXTRA_TEXT)?.trim().takeIf { uris.isEmpty() }
        val link = text?.takeIf { it.matches(Regex("https?://\\S+")) }
        if (link != null) Eco.send(msg("open", "url" to link)) else text?.let(::clip)
        done(when { link != null -> "Opening on Mac"; uris.isEmpty() -> "Sent to Mac"; else -> "Sending ${uris.size} file(s) to Mac" })
    }

    override fun onWindowFocusChanged(focus: Boolean) {
        if (!focus || intent.action != CLIP) return
        getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.coerceToText(this)?.let { clip("$it") }
        done("Clipboard sent to Mac")
    }

    private fun clip(s: String) = Eco.send(msg("clip", "text" to s))
    private fun done(ok: String) {
        if (!intent.getBooleanExtra("auto", false)) Toast.makeText(this, if (Eco.link == null) "Mac not connected" else ok, Toast.LENGTH_SHORT).show()
        finish()
    }
    private fun name(u: Uri) = contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
        ?.use { if (it.moveToFirst()) it.getString(0) else null } ?: u.lastPathSegment ?: "file"
}
