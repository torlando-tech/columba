package network.columba.app.navigation

/**
 * Decision helper for idempotent conversation navigation.
 *
 * Prevents duplicate entries on the NavController back stack when a notification
 * or deep link targets the conversation that is already visible on screen.
 * Without this check, clicking a notification for the current conversation pushes
 * a second identical destination, so one Back press reveals the same conversation
 * again instead of returning to the prior screen.
 *
 * See: [ConversationNavigationTest] for regression evidence.
 */
object ConversationNavigation {
    private const val MESSAGING_ROUTE_PREFIX = "messaging/{destinationHash}/{peerName}"

    /** `threadId` navigation argument meaning "start a fresh thread (case 1)". */
    const val NEW_THREAD_ARG = "new"

    enum class Action {
        NAVIGATE,
        REUSE_CURRENT,
        SKIP,
    }

    fun routeFor(
        encodedDestinationHash: String,
        encodedPeerName: String,
        fromNotification: Boolean,
        notificationEventId: Long,
        threadId: String? = null,
        // URL-encoded title of the thread to open (null/empty = none), so the
        // messaging screen can name the target from its very first frame.
        encodedThreadTitle: String? = null,
    ): String {
        val notificationParameters = if (fromNotification) {
            "?fromNotification=true&notificationEventId=$notificationEventId"
        } else {
            ""
        }
        val threadParameter = if (threadId.isNullOrEmpty()) "" else {
            if (notificationParameters.isEmpty()) "?threadId=$threadId" else "&threadId=$threadId"
        }
        val threadTitleParameter = when {
            encodedThreadTitle.isNullOrEmpty() -> ""
            threadParameter.isEmpty() -> "?threadTitle=$encodedThreadTitle"
            else -> "&threadTitle=$encodedThreadTitle"
        }
        return "messaging/$encodedDestinationHash/$encodedPeerName" +
            "$notificationParameters$threadParameter$threadTitleParameter"
    }

    fun actionFor(
        currentRoute: String?,
        currentDestinationHash: String?,
        targetDestinationHash: String,
        fromNotification: Boolean,
    ): Action {
        // Every messaging destination route starts with this path; the query
        // arguments (fromNotification, notificationEventId, threadId,
        // threadTitle) vary, so match the stable prefix rather than enumerating
        // every combination.
        val isOnMessagingScreen = currentRoute?.startsWith(MESSAGING_ROUTE_PREFIX) == true
        val isSameConversation = isOnMessagingScreen &&
            currentDestinationHash == targetDestinationHash

        return when {
            !isSameConversation -> Action.NAVIGATE
            fromNotification -> Action.REUSE_CURRENT
            else -> Action.SKIP
        }
    }

    /**
     * Returns `true` if navigation to [targetDestinationHash] should proceed.
     *
     * Returns `false` when the user is already viewing the same conversation, so the
     * caller can skip the `navController.navigate(...)` call and avoid a duplicate
     * back-stack entry.
     *
     * @param currentRoute The route string of the current back-stack entry (from
     *   `navController.currentBackStackEntry?.destination?.route`), or `null`.
     * @param currentDestinationHash The `destinationHash` argument of the current
     *   back-stack entry, or `null` if not on a messaging screen.
     * @param targetDestinationHash The destination hash the user is trying to navigate to.
     */
    fun shouldNavigateToConversation(
        currentRoute: String?,
        currentDestinationHash: String?,
        targetDestinationHash: String,
    ): Boolean = actionFor(
        currentRoute = currentRoute,
        currentDestinationHash = currentDestinationHash,
        targetDestinationHash = targetDestinationHash,
        fromNotification = false,
    ) == Action.NAVIGATE
}
