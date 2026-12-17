package network.columba.app.viewmodel

/**
 * How the APK is being shared — over an existing WiFi network
 * or via a local-only hotspot created by this device.
 */
enum class SharingMode {
    /** Both devices are on the same existing WiFi network. */
    WIFI,

    /** This device created a local-only hotspot for sharing. */
    HOTSPOT,
}

/**
 * State for the APK sharing screen.
 */
data class ApkSharingState(
    /** Whether the local HTTP server is running */
    val isServerRunning: Boolean = false,
    /** The download URL shown in the QR code */
    val downloadUrl: String? = null,
    /** The device's local IP address */
    val localIp: String? = null,
    /** Error message if something went wrong */
    val errorMessage: UiMessage? = null,
    /** The APK file size in bytes for display */
    val apkSizeBytes: Long = 0,
    /** How sharing is happening (WiFi or hotspot) */
    val sharingMode: SharingMode? = null,
    /** Hotspot SSID (only set in HOTSPOT mode) */
    val hotspotSsid: String? = null,
    /** Hotspot password (only set in HOTSPOT mode) */
    val hotspotPassword: String? = null,
    /** Whether we need to request permissions before starting hotspot */
    val needsHotspotPermission: Boolean = false,
    /** Whether the hotspot is currently starting up */
    val isHotspotStarting: Boolean = false,
)
