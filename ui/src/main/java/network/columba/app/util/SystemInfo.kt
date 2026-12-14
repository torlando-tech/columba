package network.columba.app.util

/**
 * Snapshot of device/build/protocol metadata rendered by the About card and
 * woven into bug reports. Built by `DeviceInfoUtil` in `:app` (it reads the
 * app module's `BuildConfig`); pure data lives here so the UI can render it.
 */
data class SystemInfo(
    val appVersion: String,
    val appBuildCode: Int,
    val buildType: String,
    val gitCommitHash: String,
    val buildDate: String,
    val androidVersion: String,
    val apiLevel: Int,
    val deviceModel: String,
    val manufacturer: String,
    val identityHash: String?,
    val reticulumVersion: String?,
    val lxmfVersion: String?,
    val bleReticulumVersion: String?,
    val lxstVersion: String? = null,
)
