package network.columba.app.viewmodel

/**
 * Optimistic edit applied to a loaded announce row. The frozen stream does not reload on
 * database writes, so user actions (favorite, delete) are reflected locally until the next
 * paging generation re-reads the database.
 */
data class AnnounceRowEdit(
    val isFavorite: Boolean? = null,
    val isDeleted: Boolean = false,
)
