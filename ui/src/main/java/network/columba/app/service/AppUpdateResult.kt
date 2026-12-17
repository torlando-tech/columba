package network.columba.app.service

import network.columba.app.viewmodel.UiMessage

sealed class AppUpdateResult {
    data object Idle : AppUpdateResult()

    data object Checking : AppUpdateResult()

    data class UpToDate(
        val currentVersion: String,
    ) : AppUpdateResult()

    data class UpdateAvailable(
        val currentVersion: String,
        val tagName: String,
        val htmlUrl: String,
        val isPrerelease: Boolean,
    ) : AppUpdateResult()

    data class Error(
        val message: UiMessage,
    ) : AppUpdateResult()
}

