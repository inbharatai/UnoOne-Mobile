package com.unoone.agent.life

import android.content.Context
import com.unoone.agent.safety.OwnerAutonomy

/**
 * WorkManager can restart a worker after a process death, including during a send.
 * Persist only the current slot, its approval and its launch boundary. No phone
 * number, message, reminder or calendar information is kept here.
 */
internal object DigestWindow {
    const val DURATION = 2 * 60 * 60 * 1000L
    private const val PREFS = "unoone_digest_window"
    private fun prefs(app: Context) = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun open(at: Long, now: Long) = at > 0 && now >= at && now - at < DURATION

    fun retryable(state: DigestReadiness, at: Long, now: Long) = open(at, now) &&
        (state == DigestReadiness.LOCKED || state == DigestReadiness.DISCONNECTED)

    @Synchronized
    fun begin(app: Context, at: Long, stop: Long): String? {
        val grant = OwnerAutonomy.digestGrant(app) ?: return null
        val p = prefs(app)
        val last = p.getLong("slot", 0L)
        if (at < last) return null
        if (at == last) return grant.takeIf {
            !p.getBoolean("launched", false) && current(app, at, grant, stop)
        }
        return grant.takeIf {
            p.edit().clear().putLong("slot", at).putString("approval", grant)
                .putLong("stop", stop).commit()
        }
    }

    @Synchronized
    fun current(app: Context, at: Long, grant: String, stop: Long): Boolean {
        val p = prefs(app)
        return p.getLong("slot", 0L) == at && p.getLong("stop", -1L) == stop &&
            p.getString("approval", null) == grant && OwnerAutonomy.digestGrant(app) == grant
    }

    // Reserved under SelfSendLane's foreground mutex, before any WhatsApp intent.
    @Synchronized
    fun claim(app: Context, at: Long, grant: String, stop: Long): Boolean {
        val p = prefs(app)
        return current(app, at, grant, stop) && !p.getBoolean("launched", false) &&
            p.edit().putBoolean("launched", true).commit()
    }
}
