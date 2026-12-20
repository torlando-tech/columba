package network.columba.app.ui.model

import androidx.compose.runtime.Immutable
import network.columba.app.rns.api.model.InterfaceConfig

/** One parsed candidate interface in the "paste interface config" dialog. */
@Immutable
data class InterfaceImportItem(
    val config: InterfaceConfig,
    val originalName: String,
    val duplicate: Boolean,
    val warnings: List<String>,
    val selected: Boolean,
) {
    /** True when the parsed name had to change to stay unique. */
    val wasRenamed: Boolean get() = config.name != originalName
}

/**
 * State for the "paste interface config" dialog. Constructed by
 * `InterfaceImportViewModel` (:app) and rendered by `InterfaceConfigImportDialog`
 * (:ui); hoisted out of the ViewModel so the dialog does not depend on :app.
 */
@Immutable
data class InterfaceImportState(
    val isOpen: Boolean = false,
    val text: String = "",
    val items: List<InterfaceImportItem> = emptyList(),
    /** Fatal per-section parse errors (unsupported type, bad endpoint…). */
    val errors: List<String> = emptyList(),
    /** Non-fatal issues from parsed sections (ignored keys, defaults). */
    val warnings: List<String> = emptyList(),
    val isLoadingExisting: Boolean = false,
    val isImporting: Boolean = false,
    val importedCount: Int = 0,
    /** Toast-style result for the host screen to show once. */
    val resultMessage: String? = null,
    /** Set when the backend could not apply live; host shows Apply. */
    val needsManualApply: Boolean = false,
    /** Incremented after every successful import. */
    val importGeneration: Int = 0,
) {
    val selectedCount: Int get() = items.count { it.selected }
    val canImport: Boolean get() = selectedCount > 0 && !isImporting && !isLoadingExisting
}
