package network.columba.app.test

import android.content.Intent
import network.columba.app.viewmodel.ApkSharingState

/**
 * Hoisted seam for [network.columba.app.ui.screens.ApkSharingScreen]: the screen takes
 * state + callbacks, so the old ViewModel mock becomes a recorder with the same stub
 * surface (state, required hotspot permissions, share intent).
 */
class ApkSharingSeam(
    val state: ApkSharingState = ApkSharingState(),
) {
    var permissions: List<String> = emptyList()
    var shareIntentToReturn: Intent? = null
    var startHotspotCalls = 0
    var permissionGrantedCalls = 0
    var permissionQueries = 0

    fun requiredPermissions(): List<String> {
        permissionQueries++
        return permissions
    }

    fun startHotspot() {
        startHotspotCalls++
    }

    fun permissionGranted() {
        permissionGrantedCalls++
    }

    fun createIntent(): Intent? = shareIntentToReturn
}
