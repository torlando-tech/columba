package network.columba.app.viewmodel

import network.columba.app.micron.MicronDocument

/**
 * State types of the NomadNet browser, split out of
 * [NomadNetBrowserViewModel] so the UI module can render them without the
 * ViewModel (which stays :app-resident with its Hilt/RNS wiring).
 */
sealed class BrowserState {
    data object Initial : BrowserState()

    data class Loading(
        val statusMessage: UiMessage,
    ) : BrowserState()

    data class PageLoaded(
        val document: MicronDocument,
        val path: String,
        val nodeHash: String,
        val fieldTokens: List<String> = emptyList(),
        /**
         * Request data (JSON) the node answered with if this page was
         * fetched by submitting a form; null for a plain GET. Saved
         * with a bookmark or a launcher shortcut so the page can be
         * reproduced instead of re-fetched with empty form values.
         */
        val requestData: String? = null,
    ) : BrowserState()

    data class Error(
        val message: UiMessage,
    ) : BrowserState()
}

sealed class NavigationEvent {
    data class OpenConversation(
        val destinationHash: String,
    ) : NavigationEvent()

    data class OpenUrl(
        val url: String,
    ) : NavigationEvent()
}

enum class RenderingMode {
    MONOSPACE_SCROLL,
    MONOSPACE_ZOOM,
    PROPORTIONAL_WRAP,
    ;

    companion object {
        /** Maps a persisted enum name back to a RenderingMode, defaulting when absent/unknown. */
        fun fromName(name: String?): RenderingMode = entries.firstOrNull { it.name == name } ?: MONOSPACE_SCROLL
    }
}

data class DownloadState(
    val isActive: Boolean = false,
    val progress: Float = 0f,
    val fileName: String = "",
    val filePath: String? = null,
    val fileSize: Long = 0L,
    val error: UiMessage? = null,
)
