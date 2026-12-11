package network.columba.app.viewmodel

import androidx.annotation.StringRes
import network.columba.app.ui.R

/**
 * Why a manual announce failed; the UI resolves the reason to a string
 * resource. [AnnounceError.detail] (raw exception text) takes precedence
 * when present.
 */
enum class AnnounceErrorReason {
    UNKNOWN,
    TRIGGER_FAILED,
}

@StringRes
fun AnnounceErrorReason.messageResource(): Int =
    when (this) {
        AnnounceErrorReason.UNKNOWN -> R.string.error_unknown
        AnnounceErrorReason.TRIGGER_FAILED -> R.string.announce_error_trigger_failed
    }

/** Manual announce failure surfaced to the UI (AnnounceStream + Settings). */
data class AnnounceError(
    val reason: AnnounceErrorReason,
    val detail: String? = null,
)
