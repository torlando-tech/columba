package network.columba.app.util

import android.content.Context
import android.os.Build
import network.columba.app.BuildConfig
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone


object DeviceInfoUtil {
    @Suppress("UnusedParameter") // Context reserved for future use
    fun getSystemInfo(
        context: Context,
        identityHash: String?,
        reticulumVersion: String?,
        lxmfVersion: String?,
        bleReticulumVersion: String?,
        lxstVersion: String? = null,
    ): SystemInfo {
        // Format in UTC so the rendered string stays consistent across device time zones —
        // otherwise the same BuildConfig.BUILD_TIMESTAMP renders differently per locale and
        // breaks the reproducible-build story at the UI layer. The `zzz` pattern derives the
        // suffix from the timeZone below, so format and configuration can't drift.
        val buildDate =
            SimpleDateFormat("yyyy-MM-dd HH:mm zzz", Locale.US)
                .apply { timeZone = TimeZone.getTimeZone("UTC") }
                .format(Date(BuildConfig.BUILD_TIMESTAMP))

        return SystemInfo(
            appVersion = BuildConfig.VERSION_NAME,
            appBuildCode = BuildConfig.VERSION_CODE,
            buildType = BuildConfig.BUILD_TYPE,
            gitCommitHash = BuildConfig.GIT_COMMIT_HASH,
            buildDate = buildDate,
            androidVersion = Build.VERSION.RELEASE,
            apiLevel = Build.VERSION.SDK_INT,
            deviceModel = Build.MODEL,
            manufacturer = Build.MANUFACTURER,
            identityHash = identityHash,
            reticulumVersion = reticulumVersion,
            lxmfVersion = lxmfVersion,
            bleReticulumVersion = bleReticulumVersion,
            lxstVersion = lxstVersion,
        )
    }
}
