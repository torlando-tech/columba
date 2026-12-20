package network.columba.app.util

/**
 * Pure renderings of [SystemInfo]; live in `:ui` so the About card can format
 * without reaching into `:app`. `DeviceInfoUtil` (which builds the snapshot
 * from the app module's `BuildConfig`) stays in `:app`.
 */

fun formatForClipboard(info: SystemInfo): String =
    buildString {
        appendLine("Columba ${info.appVersion} (${info.appBuildCode})")
        appendLine("Build: ${info.gitCommitHash} (${info.buildDate})")
        appendLine("Android ${info.androidVersion} (API ${info.apiLevel})")
        appendLine("Device: ${info.deviceModel} by ${info.manufacturer}")
        if (info.identityHash != null) {
            appendLine("Identity: ${info.identityHash}")
        }
        if (info.reticulumVersion != null) {
            appendLine("Reticulum: ${info.reticulumVersion}")
        }
        if (info.lxmfVersion != null) {
            appendLine("LXMF: ${info.lxmfVersion}")
        }
        if (info.bleReticulumVersion != null) {
            appendLine("BLE-Reticulum: ${info.bleReticulumVersion}")
        }
    }.trim()

/**
 * Format system information as Markdown for GitHub bug reports.
 *
 * Note: Identity hash is truncated to 8 characters for privacy.
 */
fun formatForBugReport(info: SystemInfo): String =
    buildString {
        appendLine("### System Information")
        appendLine("- **Columba**: ${info.appVersion} (${info.appBuildCode})")
        appendLine("- **Build**: ${info.gitCommitHash} (${info.buildDate})")
        appendLine("- **Build Type**: ${info.buildType}")
        appendLine("- **Android**: ${info.androidVersion} (API ${info.apiLevel})")
        appendLine("- **Device**: ${info.deviceModel} by ${info.manufacturer}")
        val identityHash = info.identityHash
        if (identityHash != null) {
            // Truncate identity hash for privacy
            val truncatedHash =
                if (identityHash.length > 8) {
                    "${identityHash.take(8)}..."
                } else {
                    identityHash
                }
            appendLine("- **Identity**: $truncatedHash")
        }
        appendLine()
        appendLine("### Protocol Versions")
        if (info.reticulumVersion != null) {
            appendLine("- **Reticulum**: ${info.reticulumVersion}")
        }
        if (info.lxmfVersion != null) {
            appendLine("- **LXMF**: ${info.lxmfVersion}")
        }
        if (info.bleReticulumVersion != null) {
            appendLine("- **BLE-Reticulum**: ${info.bleReticulumVersion}")
        }
    }.trim()
