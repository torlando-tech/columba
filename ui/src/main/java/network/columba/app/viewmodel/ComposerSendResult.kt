package network.columba.app.viewmodel

data class ComposerSendResult(
    val destinationHash: String,
    val submittedText: String,
    val clearComposer: Boolean,
    /** Hex id of the thread the send targeted (null = Main / threads off). */
    val threadId: String? = null,
)
