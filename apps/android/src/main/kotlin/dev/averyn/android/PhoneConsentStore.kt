package dev.averyn.android

import android.content.Context
import dev.averyn.client.PhoneConsents

/** The scopes a person can allow on this phone, in the order of the page. The stress class is not one (ADR-0042). */
internal val PHONE_SCOPES = listOf("signal_quality", "rr_recording", "hrv_analysis", "raw_signals")

/** The fields a withdrawal still has to blank in the activity that was being recorded when it was made. */
internal data class PendingMask(
    val activityId: String,
    val scopes: Set<String>,
)

/** [PhoneConsents] on the disk of the phone. They survive a sign-out: what the phone records is its owner's choice. */
internal class PhoneConsentStore(
    context: Context,
) {
    private val prefs = context.getSharedPreferences("averyn_phone_consents", Context.MODE_PRIVATE)

    fun read() =
        PhoneConsents(
            granted = set("granted"),
            confirmed = set("confirmed"),
            toRevoke = set("to_revoke"),
            account = prefs.getString("account", null),
        )

    /** Committed before anything is erased: after a kill the consent must not come back. */
    fun write(consents: PhoneConsents) {
        prefs
            .edit()
            .putStringSet("granted", consents.granted)
            .putStringSet("confirmed", consents.confirmed)
            .putStringSet("to_revoke", consents.toRevoke)
            .putString("account", consents.account)
            .commit()
    }

    var pendingMask: PendingMask?
        get() = prefs.getString("mask_activity", null)?.let { PendingMask(it, set("mask_scopes")) }
        set(value) {
            prefs
                .edit()
                .putString("mask_activity", value?.activityId)
                .putStringSet("mask_scopes", value?.scopes)
                .commit()
        }

    // A copy: the set the preferences return must not be kept or changed.
    private fun set(key: String): Set<String> = prefs.getStringSet(key, null).orEmpty().toSet()
}
