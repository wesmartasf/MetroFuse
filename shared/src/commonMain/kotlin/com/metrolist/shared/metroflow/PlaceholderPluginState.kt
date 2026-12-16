package com.metrolist.shared.metroflow

import com.metrolist.shared.plugins.mfp.MFP_HOME_PREFIX
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/**
 * Plugin state shared by both interfaces, so that switching between MetroFlow and the original
 * interface keeps the same plugins enabled. Like [PlaceholderCatalog], this is a stand-in until
 * the real plugin runtime exists on iOS; nothing here is persisted.
 */
internal object PlaceholderPluginState {
    /** IDs of the placeholder plugins that are switched on. */
    val enabled = MutableStateFlow(PlaceholderCatalog.plugins.map { it.id }.toSet())

    /**
     * Home source of the original interface: empty means its built-in YouTube Music Home,
     * otherwise the ID of a placeholder plugin whose sample Home is shown instead.
     */
    val originalHomeSource = MutableStateFlow("")

    fun setEnabled(
        id: String,
        on: Boolean,
    ) {
        if (PlaceholderCatalog.plugin(id) == null) return
        enabled.update { if (on) it + id else it - id }
        if (!on && originalHomeSource.value == id) originalHomeSource.value = ""
    }

    fun selectOriginalHomeSource(id: String) {
        // Imported .mfp plugins ("mfp:<id>") are checked where the Home is shown.
        originalHomeSource.value = id.takeIf { it in enabled.value || it.startsWith(MFP_HOME_PREFIX) }.orEmpty()
    }

    /** The placeholder plugin the original interface's Home shows, or null for the built-in Home. */
    fun originalHomePlugin(
        source: String,
        enabledIds: Set<String>,
    ): PlaceholderPlugin? = PlaceholderCatalog.plugin(source)?.takeIf { it.id in enabledIds }
}
