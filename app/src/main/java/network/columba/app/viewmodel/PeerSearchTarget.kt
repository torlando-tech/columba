package network.columba.app.viewmodel

import network.columba.app.util.LxstDestination

/**
 * The aspect-dependent facts of the peer-search pipeline shared by "New message" and
 * "New call": which announce aspect a 32-char hex resolves against, which aspects take
 * part in name type-ahead, and how an identity hash derives this flow's destination.
 *
 * @param resolutionAspect the aspect hash resolution matches against — first the raw
 *   destination hash, then the identity hash of the destination derived from it.
 * @param nameSearchAspects the aspects included in name type-ahead (SQL IN list).
 * @param deriveDestinationFromIdentity derives this flow's destination hash from a
 *   normalized (32-char hex, lowercase) identity hash.
 */
data class PeerSearchTarget(
    val resolutionAspect: String,
    val nameSearchAspects: List<String>,
    val deriveDestinationFromIdentity: (String) -> String,
) {
    companion object {
        const val LXMF_DELIVERY_ASPECT = "lxmf.delivery"
        const val LXST_TELEPHONY_ASPECT = "lxst.telephony"

        /** Messaging flow: resolve lxmf delivery announces and derive their destinations. */
        val LXMF_DELIVERY =
            PeerSearchTarget(
                resolutionAspect = LXMF_DELIVERY_ASPECT,
                nameSearchAspects = listOf(LXMF_DELIVERY_ASPECT),
                deriveDestinationFromIdentity = LxstDestination::deliveryDestinationHashFromNormalizedIdentity,
            )

        /**
         * Call flow: resolve LXST telephony announces and derive their destinations.
         * Name type-ahead spans both aspects — many LXST announces carry no display
         * name, so the call side groups matches per identity instead (see
         * NewCallViewModel).
         */
        val LXST_TELEPHONY =
            PeerSearchTarget(
                resolutionAspect = LXST_TELEPHONY_ASPECT,
                nameSearchAspects = listOf(LXMF_DELIVERY_ASPECT, LXST_TELEPHONY_ASPECT),
                deriveDestinationFromIdentity = LxstDestination::telephonyDestinationHashFromNormalizedIdentity,
            )
    }
}
