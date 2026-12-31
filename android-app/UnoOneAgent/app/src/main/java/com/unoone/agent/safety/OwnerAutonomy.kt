package com.unoone.agent.safety

import com.unoone.agent.accessibilitycontrol.SelfRecipient
import android.content.Context
import androidx.core.content.edit

/**
 * 2026-12-12 owner decision: this is a single-owner LOCAL tool. The owner explicitly chose a
 * stronger autonomy band for their own device:
 *
 *  - Full autonomy ON frees EVERY routine single-confirm action (reads, screen capture, opens,
 *    calendar insert, share, click/type, camera, skills) from its per-action confirmation;
 *  - Irreversible or money/edge actions stay gated no matter what: deletes/exports, system
 *    control, installs, payments, credentials (RiskLevel.STRONG_CONFIRM + BLOCK tiers);
 *  - Drafts and messages keep their review step because an unreviewed send is not autonomy —
 *    it is negligence; the SELF-destination digest lane carries its own once-approved rule.
 *
 * The switch is owner-set, durable, and visible in Settings → Safety & approvals.
 */
object OwnerAutonomy {
    private const val PREFS = "unoone_owner_autonomy"
    private const val KEY_FULL = "full_autonomy"
    private const val KEY_SELF_ENABLED = "self_updates_enabled"
    private const val KEY_DIGEST_GRANT = "digest_approval"
    private const val KEY_DUE_CONSENT = "due_whatsapp_consent"
    private const val KEY_SELF_NUMBER = "self_whatsapp_number"

    fun enabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_FULL, false)

    fun setEnabled(context: Context, value: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { putBoolean(KEY_FULL, value) }
    }

    // An old boolean (formerly true by default) is not proof of approval for a number.
    private const val KEY_APPROVED = "self_approved_recipient"

    fun selfNumber(context: Context): String = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        .getString(KEY_SELF_NUMBER, null).orEmpty()

    @Synchronized
    fun setSelfNumber(context: Context, value: String) {
        val number = SelfRecipient.normalize(value).orEmpty()
        val changed = number.isEmpty() || number != selfNumber(context)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit(commit = true) {
            putString(KEY_SELF_NUMBER, number)
            if (changed) remove(KEY_APPROVED).remove(KEY_DIGEST_GRANT).remove(KEY_DUE_CONSENT).putBoolean(KEY_SELF_ENABLED, false)
        }
    }

    fun selfUpdatesEnabled(context: Context): Boolean = selfSendArmed(context, selfNumber(context))

    @Synchronized
    fun setSelfUpdatesEnabled(context: Context, value: Boolean) {
        val recipient = SelfRecipient.normalize(selfNumber(context)).takeIf { value }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit(commit = true) {
            putString(KEY_APPROVED, recipient)
            putBoolean(KEY_SELF_ENABLED, recipient != null)
            if (recipient == null) remove(KEY_DIGEST_GRANT).remove(KEY_DUE_CONSENT)
        }
    }

    // Bind a deferred summary to the approval in force at its first attempt.
    // Migrate existing opt-ins lazily. A disable/re-enable never revives a pending draft.
    @Synchronized
    internal fun digestGrant(context: Context): String? {
        if (!selfUpdatesEnabled(context)) return null
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs.getString(KEY_DIGEST_GRANT, null)?.let { return it }
        val token = java.util.UUID.randomUUID().toString()
        return token.takeIf { prefs.edit().putString(KEY_DIGEST_GRANT, it).commit() }
    }

    // Separate opt-in. Existing approval for two daily summaries never enables
    // individual reminders. Turning it off invalidates even a queued copy.
    @Synchronized
    fun dueConsent(context: Context): String? = if (selfUpdatesEnabled(context))
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_DUE_CONSENT, null)
        else null

    @Synchronized
    fun setDueUpdates(context: Context, enabled: Boolean) {
        val grant = enabled && selfUpdatesEnabled(context)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit(commit = true) {
            if (grant) putString(KEY_DUE_CONSENT, java.util.UUID.randomUUID().toString())
            else remove(KEY_DUE_CONSENT)
        }
    }

    @Synchronized
    fun selfSendArmed(context: Context, normalizedNumber: String): Boolean {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return SelfRecipient.approved(normalizedNumber, selfNumber(context),
            prefs.getString(KEY_APPROVED, null), prefs.getBoolean(KEY_SELF_ENABLED, false))
    }

    /**
     * True when the owner's autonomy band removes the ask for this risk level. Never trims
     * [com.unoone.agent.core.model.RiskLevel.STRONG_CONFIRM] (irreversible/edge actions) or BLOCK.
     */
    fun trims(context: Context, riskLevel: com.unoone.agent.core.model.RiskLevel): Boolean =
        enabled(context) && riskLevel == com.unoone.agent.core.model.RiskLevel.CONFIRM
}
