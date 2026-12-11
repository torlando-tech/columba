package network.columba.app.ui.model

/** Header pill (spec §5.1): the open target's title + unread, tap opens the sheet. */
data class ThreadPillUi(
    val isMain: Boolean = true,
    /** Null for Main or a freshly started thread; the pill shows the resource default. */
    val title: String? = null,
    val unreadCount: Int = 0,
)
