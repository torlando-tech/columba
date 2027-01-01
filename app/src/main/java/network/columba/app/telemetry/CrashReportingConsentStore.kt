package network.columba.app.telemetry

import android.content.Context
import android.content.SharedPreferences
import java.io.IOException

/** Durable authorization and cleanup journal shared by the consent coordinator and reporter. */
internal class CrashReportingConsentStore(
    context: Context,
) {
    // Preserve the existing consent key and file; local manual crash reports also use this file.
    private val prefs = context.getSharedPreferences("crash_data", Context.MODE_PRIVATE)

    val granted: Boolean get() = prefs.getBoolean("crash_reporting_consent", false)
    val cachePurgeRequired: Boolean get() = prefs.getBoolean(KEY_CACHE_PURGE_REQUIRED, false)

    fun writeConsent(granted: Boolean) {
        val editor = prefs.edit().putBoolean("crash_reporting_consent", granted)
        // One atomic commit: a later grant must not erase an interrupted revocation's journal.
        if (!granted) editor.recordPurge()
        if (!editor.commit()) throw IOException("Unable to persist crash reporting consent")
    }

    fun requireCachePurge() {
        if (!prefs.edit().recordPurge().commit()) {
            throw IOException("Unable to persist crash reporting cleanup requirement")
        }
    }

    private fun SharedPreferences.Editor.recordPurge() =
        putBoolean(KEY_CACHE_PURGE_REQUIRED, true)
            .remove(KEY_REPORTING_SINCE)
            .remove(KEY_REPORTING_BUILD)

    // A missing boundary (including an upgrade from older clients) must never authorize
    // earlier exits. A new build cannot safely symbolicate the previous build's stack.
    fun reportingSince(
        build: String,
        now: Long,
    ): Long {
        val start = prefs.getLong(KEY_REPORTING_SINCE, 0)
        if (prefs.getString(KEY_REPORTING_BUILD, null) == build && start in 1..now) return start
        val editor = prefs.edit().putLong(KEY_REPORTING_SINCE, now).putString(KEY_REPORTING_BUILD, build)
        check(editor.commit()) {
            "Unable to persist crash reporting start"
        }
        return now
    }

    fun markCachePurged() {
        if (!prefs.edit().putBoolean(KEY_CACHE_PURGE_REQUIRED, false).commit()) {
            throw IOException("Unable to persist completed crash reporting cleanup")
        }
    }

    companion object {
        private const val KEY_REPORTING_SINCE = "crash_reporting_since"
        private const val KEY_REPORTING_BUILD = "crash_reporting_build"
        private const val KEY_CACHE_PURGE_REQUIRED = "crash_reporting_cache_purge_required"
    }
}
