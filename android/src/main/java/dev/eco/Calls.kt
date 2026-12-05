package dev.eco

import android.os.Handler
import android.os.Looper
import android.telecom.Call
import android.telecom.CallAudioState
import android.telecom.InCallService
import android.telecom.VideoProfile

/**
 * Live call control from the Mac with any dialer (the dialer keeps its own screen). Telecom binds this only while
 * adb has granted MANAGE_ONGOING_CALLS (install.sh); without it [act] returns false and Notifs falls back to the
 * dialer's notification answer/decline intents.
 */
class Calls : InCallService() {
    companion object {
        @Volatile private var live: Calls? = null
        /** Answered from the Mac: push in-call state there until the call ends. */
        @Volatile var watching = false
        private val main = Handler(Looper.getMainLooper())
        private val all get() = live?.calls.orEmpty().filter { it.details.state != Call.STATE_DISCONNECTED }
        private fun ringing() = all.lastOrNull { it.details.state == Call.STATE_RINGING }
        private fun current() = ringing() ?: all.lastOrNull { it.details.state in setOf(Call.STATE_ACTIVE, Call.STATE_HOLDING, Call.STATE_DIALING, Call.STATE_CONNECTING) } ?: all.lastOrNull()
        private fun Call.can(c: Int) = details.can(c)

        fun act(a: String, key: String = ""): Boolean {
            val s = live ?: return false
            val c = current() ?: return false
            when (a) {
                "answer" -> { val r = ringing() ?: return false; watching = true; r.answer(VideoProfile.STATE_AUDIO_ONLY) }
                "decline", "end" -> if (c.details.state == Call.STATE_RINGING) c.reject(false, null) else c.disconnect()
                "hold" -> if (c.details.state == Call.STATE_HOLDING) c.unhold() else if (c.can(Call.Details.CAPABILITY_HOLD)) c.hold() else return false
                "mute" -> s.setMuted(s.callAudioState?.isMuted != true)
                "speaker" -> s.setAudioRoute(if (s.callAudioState?.route == CallAudioState.ROUTE_SPEAKER) CallAudioState.ROUTE_WIRED_OR_EARPIECE else CallAudioState.ROUTE_SPEAKER)
                "dtmf" -> { c.playDtmfTone(key.firstOrNull() ?: return false); main.postDelayed({ runCatching { c.stopDtmfTone() } }, 160) }
                else -> return false
            }
            return true
        }

        private fun push() {
            if (!watching) return
            val c = current()
            if (c == null) { watching = false; Eco.send(msg("callend")); return }
            val st = when (c.details.state) { Call.STATE_ACTIVE -> "active"; Call.STATE_HOLDING -> "held"; Call.STATE_RINGING -> return; else -> "connecting" }
            val a = live?.callAudioState
            Eco.send(msg("incall", "state" to st, "since" to c.details.connectTimeMillis, "muted" to (a?.isMuted == true),
                "speaker" to (a?.route == CallAudioState.ROUTE_SPEAKER), "hold" to (c.can(Call.Details.CAPABILITY_HOLD) || st == "held")))
        }
    }

    private val cb = object : Call.Callback() {
        override fun onStateChanged(call: Call, state: Int) = push()
        override fun onDetailsChanged(call: Call, details: Call.Details) = push()
    }

    override fun onCallAdded(call: Call) { live = this; call.registerCallback(cb); push() }
    override fun onCallRemoved(call: Call) { call.unregisterCallback(cb); push() }
    override fun onCallAudioStateChanged(state: CallAudioState?) = push()
    override fun onDestroy() { if (live === this) { live = null; if (watching) { watching = false; Eco.send(msg("callend")) } }; super.onDestroy() }
}
