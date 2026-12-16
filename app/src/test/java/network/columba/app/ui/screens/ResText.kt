package network.columba.app.ui.screens

import android.app.Application
import androidx.test.core.app.ApplicationProvider

/**
 * Shared :app-side test helper: resolves a string resource so tests name string
 * resources instead of copying prose. The :ui test tree has its own copy in
 * NewCallHashEntryScreenHarness.
 */
internal fun resText(id: Int): String =
    ApplicationProvider.getApplicationContext<Application>().getString(id)
