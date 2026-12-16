@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)

package com.metrolist.shared.ui.mobile

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.metrolist.shared.metroflow.PlaceholderArtwork
import com.metrolist.shared.metroflow.PlaceholderCatalog
import com.metrolist.shared.metroflow.PlaceholderPlugin
import com.metrolist.shared.metroflow.PlaceholderPluginState
import com.metrolist.shared.plugins.mfp.MFP_HOME_PREFIX
import com.metrolist.shared.plugins.mfp.MfpPluginInfo
import com.metrolist.shared.plugins.mfp.MfpPlugins
import com.metrolist.shared.plugins.mfp.MfpState
import com.metrolist.shared.plugins.mfp.mfpHomePlugin
import com.metrolist.shared.ui.icons.MetrolistIcons
import dev.metrofuse.api.HomeItem
import dev.metrofuse.api.HomeShelf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

// Placeholder versions of the upstream MetroFuse desktop features (plugin manager, Home source
// switcher) for the original interface. They use PlaceholderCatalog's sample plugins, the same
// ones MetroFlow shows, until the real plugin runtime exists on iOS. Strings are not localized yet.

private const val BUILT_IN_HOME_TITLE = "YouTube Music (built-in)"
private const val UNAVAILABLE_ON_IOS = "Not available on iOS yet. This is a placeholder."

private data class MarketplaceListing(
    val name: String,
    val author: String,
    val description: String,
)

private val sampleMarketplace =
    listOf(
        MarketplaceListing("JioSaavn", "MetroFuse contributors", "Catalog and full-song audio provider."),
        MarketplaceListing("Deezer", "MetroFuse contributors", "Catalog, search and library provider."),
        MarketplaceListing("LRCLIB Lyrics", "MetroFuse contributors", "Synced lyrics from the LRCLIB database."),
        MarketplaceListing("Last.fm Scrobbler", "MetroFuse contributors", "Scrobbles what you play to Last.fm."),
    )

/** Plugin manager for the original interface, laid out like the upstream desktop Plugins page. */
@Composable
internal fun MobilePluginsScreen(
    onBack: () -> Unit,
    onMessage: (String) -> Unit,
    onUseMetroFlow: () -> Unit,
    onShowHome: () -> Unit,
    onPickPluginFile: suspend () -> ByteArray?,
    bottomInset: Dp,
    modifier: Modifier = Modifier,
) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val enabled by PlaceholderPluginState.enabled.collectAsState()
    val imported by MfpPlugins.plugins.collectAsState()
    val scope = rememberCoroutineScope()
    val actions =
        ImportedPluginActions(
            import = {
                scope.launch {
                    try {
                        val bytes = onPickPluginFile() ?: return@launch
                        onMessage("Imported ${MfpPlugins.import(bytes)}. Turn it on to start it.")
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        onMessage("Couldn't import the plugin: ${error.message ?: "unknown error"}")
                    }
                }
            },
            setEnabled = { id, on -> scope.launch { MfpPlugins.setEnabled(id, on) } },
            useAsHome = { id ->
                PlaceholderPluginState.selectOriginalHomeSource(MFP_HOME_PREFIX + id)
                onShowHome()
            },
            remove = { id -> scope.launch { MfpPlugins.remove(id) } },
        )
    Column(modifier) {
        TopAppBar(
            title = { Text("Plugins") },
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(MetrolistIcons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                }
            },
        )
        PrimaryTabRow(selectedTabIndex = tab) {
            listOf("Installed", "Marketplace", "Advanced").forEachIndexed { index, title ->
                Tab(selected = tab == index, onClick = { tab = index }, text = { Text(title) })
            }
        }
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = bottomInset + 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when (tab) {
                0 -> installedTab(enabled, imported, actions, onMessage, onShowHome)
                1 -> marketplaceTab(onMessage)
                else -> advancedTab(onUseMetroFlow)
            }
        }
    }
}

private class ImportedPluginActions(
    val import: () -> Unit,
    val setEnabled: (String, Boolean) -> Unit,
    val useAsHome: (String) -> Unit,
    val remove: (String) -> Unit,
)

private fun LazyListScope.installedTab(
    enabled: Set<String>,
    imported: List<MfpPluginInfo>,
    actions: ImportedPluginActions,
    onMessage: (String) -> Unit,
    onShowHome: () -> Unit,
) {
    item(key = "add") {
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
            shape = RoundedCornerShape(24.dp),
        ) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(MetrolistIcons.Outlined.Extension, contentDescription = null)
                    Text("Add a plugin", style = MaterialTheme.typography.titleLarge)
                }
                Text(
                    "Import a new .mfp plugin or update one you already have. Experimental on iOS: plugins can " +
                        "provide Home, but playback, sign-in and plugin screens don't work yet.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                FilledTonalButton(onClick = actions.import) {
                    Icon(MetrolistIcons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Import or update plugin")
                }
            }
        }
    }
    if (imported.isNotEmpty()) {
        item(key = "imported_header") {
            Column(Modifier.padding(top = 8.dp)) {
                Text("Your plugins (experimental)", style = MaterialTheme.typography.titleMedium)
                Text(
                    "${imported.count { it.state == MfpState.ACTIVE }} active · ${imported.size} installed",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        items(imported, key = { "mfp:" + it.id }) { plugin -> ImportedPluginCard(plugin, actions) }
    }
    item(key = "header") {
        Column(Modifier.padding(top = 8.dp)) {
            Text("Sample plugins (placeholder)", style = MaterialTheme.typography.titleMedium)
            Text(
                "${enabled.size} active · ${PlaceholderCatalog.plugins.size} installed",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    items(PlaceholderCatalog.plugins, key = { it.id }) { plugin ->
        InstalledPluginCard(
            plugin = plugin,
            active = plugin.id in enabled,
            onActiveChange = { PlaceholderPluginState.setEnabled(plugin.id, it) },
            onUseAsHome = {
                PlaceholderPluginState.setEnabled(plugin.id, true)
                PlaceholderPluginState.selectOriginalHomeSource(plugin.id)
                onShowHome()
            },
            onUnavailable = { onMessage(UNAVAILABLE_ON_IOS) },
        )
    }
    item(key = "note") {
        Text(
            "Plugins run third-party code. Install plugins only from authors you trust. " +
                "Sample plugins are placeholders that show generated data.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ImportedPluginCard(
    plugin: MfpPluginInfo,
    actions: ImportedPluginActions,
) {
    var menuOpen by remember { mutableStateOf(false) }
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                PluginIcon()
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text(plugin.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        listOf(plugin.author, plugin.version).filter(String::isNotBlank).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Box {
                    IconButton(onClick = { menuOpen = true }) {
                        Icon(MetrolistIcons.Default.MoreVert, contentDescription = "More options for ${plugin.name}")
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        DropdownMenuItem(
                            text = { Text("Use as Home source") },
                            enabled = plugin.providesHome,
                            onClick = {
                                menuOpen = false
                                actions.useAsHome(plugin.id)
                            },
                        )
                        DropdownMenuItem(text = { Text("Remove") }, onClick = {
                            menuOpen = false
                            actions.remove(plugin.id)
                        })
                    }
                }
            }
            if (plugin.description.isNotBlank()) Text(plugin.description, style = MaterialTheme.typography.bodyMedium)
            plugin.warnings.forEach { warning ->
                Text(warning, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            plugin.error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    val state =
                        when (plugin.state) {
                            MfpState.ACTIVE -> "Active"
                            MfpState.STARTING -> "Starting…"
                            MfpState.FAILED -> "Failed"
                            MfpState.DISABLED -> "Disabled"
                        }
                    Text(state, style = MaterialTheme.typography.labelLarge)
                    Text(
                        if (plugin.providesHome) "JavaScript · provides Home" else "JavaScript",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = plugin.state == MfpState.ACTIVE || plugin.state == MfpState.STARTING,
                    enabled = plugin.state != MfpState.STARTING,
                    onCheckedChange = { actions.setEnabled(plugin.id, it) },
                )
            }
        }
    }
}

@Composable
private fun InstalledPluginCard(
    plugin: PlaceholderPlugin,
    active: Boolean,
    onActiveChange: (Boolean) -> Unit,
    onUseAsHome: () -> Unit,
    onUnavailable: () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                PluginIcon()
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text(plugin.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        "${plugin.author} · placeholder",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Box {
                    IconButton(onClick = { menuOpen = true }) {
                        Icon(MetrolistIcons.Default.MoreVert, contentDescription = "More options for ${plugin.name}")
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        DropdownMenuItem(text = { Text("Use as Home source") }, onClick = {
                            menuOpen = false
                            onUseAsHome()
                        })
                        DropdownMenuItem(text = { Text("Settings") }, onClick = {
                            menuOpen = false
                            onUnavailable()
                        })
                        DropdownMenuItem(text = { Text("Uninstall") }, onClick = {
                            menuOpen = false
                            onUnavailable()
                        })
                    }
                }
            }
            Text(plugin.description, style = MaterialTheme.typography.bodyMedium)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(if (active) "Active" else "Disabled", style = MaterialTheme.typography.labelLarge)
                    Text("Placeholder", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(checked = active, onCheckedChange = onActiveChange)
            }
        }
    }
}

@Composable
private fun PluginIcon() {
    Box(
        Modifier
            .size(48.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.secondaryContainer),
        contentAlignment = Alignment.Center,
    ) {
        Icon(MetrolistIcons.Outlined.Extension, contentDescription = null, tint = MaterialTheme.colorScheme.onSecondaryContainer)
    }
}

private fun LazyListScope.marketplaceTab(onMessage: (String) -> Unit) {
    item(key = "intro") {
        Text(
            "Sample listings. The plugin marketplace isn't available on iOS yet.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    items(sampleMarketplace, key = { it.name }) { listing ->
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
            Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                PluginIcon()
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text(listing.name, style = MaterialTheme.typography.titleMedium)
                    Text(listing.author, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(listing.description, style = MaterialTheme.typography.bodySmall)
                }
                OutlinedButton(onClick = { onMessage(UNAVAILABLE_ON_IOS) }) { Text("Install") }
            }
        }
    }
}

private fun LazyListScope.advancedTab(onUseMetroFlow: () -> Unit) {
    item(key = "interface") {
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
            Column(Modifier.padding(vertical = 8.dp)) {
                Text("Interface", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                InterfaceOption("MetroFlow", "The MetroFlow interface (placeholder data for now).", selected = false, onClick = onUseMetroFlow)
                InterfaceOption("Original", "This interface, with the built-in YouTube Music player.", selected = true, onClick = {})
            }
        }
    }
    item(key = "runtime") {
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Plugin runtime", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Plugins can't run on iOS yet. Installed plugins, the marketplace and Home sources from plugins " +
                        "use generated sample data until they do.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun InterfaceOption(
    title: String,
    description: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null, modifier = Modifier.padding(8.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Name of the original interface's current Home source, e.g. "Spotify (placeholder)". */
@Composable
internal fun rememberHomeSourceTitle(): String {
    val source by PlaceholderPluginState.originalHomeSource.collectAsState()
    val enabled by PlaceholderPluginState.enabled.collectAsState()
    val imported by MfpPlugins.plugins.collectAsState()
    mfpHomePlugin(source, imported)?.let { return "${it.homeTitle} (plugin)" }
    return PlaceholderPluginState.originalHomePlugin(source, enabled)?.let { "${it.homeTitle} (placeholder)" } ?: BUILT_IN_HOME_TITLE
}

/** Chip at the top of Home that shows and changes the Home source, like the upstream switcher. */
@Composable
internal fun HomeSourceSwitcher(modifier: Modifier = Modifier) {
    var choosing by remember { mutableStateOf(false) }
    AssistChip(
        onClick = { choosing = true },
        label = { Text("Home: ${rememberHomeSourceTitle()}") },
        trailingIcon = { Icon(MetrolistIcons.Outlined.KeyboardArrowDown, contentDescription = null, modifier = Modifier.size(18.dp)) },
        modifier = modifier,
    )
    if (choosing) HomeSourceDialog(onDismiss = { choosing = false })
}

/** List of Home sources: the built-in YouTube Music Home and every enabled placeholder plugin. */
@Composable
internal fun HomeSourceDialog(onDismiss: () -> Unit) {
    val source by PlaceholderPluginState.originalHomeSource.collectAsState()
    val enabled by PlaceholderPluginState.enabled.collectAsState()
    val imported by MfpPlugins.plugins.collectAsState()
    val currentId =
        mfpHomePlugin(source, imported)?.let { MFP_HOME_PREFIX + it.id }
            ?: PlaceholderPluginState.originalHomePlugin(source, enabled)?.id.orEmpty()
    val choices =
        listOf("" to BUILT_IN_HOME_TITLE) +
            imported.filter { it.providesHome }.map { MFP_HOME_PREFIX + it.id to "${it.homeTitle} (plugin)" } +
            PlaceholderCatalog.plugins.filter { it.id in enabled }.map { it.id to "${it.homeTitle} (placeholder)" }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Home source") },
        text = {
            Column {
                choices.forEach { (id, title) ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable(role = Role.RadioButton) {
                                PlaceholderPluginState.selectOriginalHomeSource(id)
                                onDismiss()
                            }.padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = currentId == id, onClick = null, modifier = Modifier.padding(end = 12.dp))
                        Text(title, style = MaterialTheme.typography.bodyLarge)
                    }
                }
                Text(
                    "Turn plugins on or off in Plugins.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 12.dp),
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

/** Home for a placeholder plugin source: its generated shelves, which can't be played yet. */
@Composable
internal fun PlaceholderHomeContent(
    plugin: PlaceholderPlugin,
    onMessage: (String) -> Unit,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
) {
    val preview = "Sample item from the ${plugin.homeTitle} placeholder. Playing it isn't available yet."
    LazyColumn(modifier, contentPadding = contentPadding) {
        item(key = "source") { HomeSourceSwitcher(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) }
        plugin.home.forEachIndexed { index, shelf ->
            item(key = "shelf_$index") { PlaceholderShelf(shelf) { onMessage(preview) } }
        }
    }
}

@Composable
private fun PlaceholderShelf(
    shelf: HomeShelf,
    onItemClick: () -> Unit,
) {
    Column(Modifier.padding(vertical = 8.dp)) {
        Text(
            shelf.title,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(shelf.items) { item -> PlaceholderTile(item, onItemClick) }
        }
    }
}

@Composable
private fun PlaceholderTile(
    item: HomeItem,
    onClick: () -> Unit,
) {
    val (title, subtitle) =
        item.track?.let { it.title to it.artist }
            ?: item.album?.let { it.title to it.artist }
            ?: item.artist?.let { it.name to "Artist" }
            ?: item.playlist?.let { it.title to it.author }
            ?: return
    val artwork = item.track?.artwork ?: item.album?.artwork ?: item.artist?.artwork ?: item.playlist?.artwork ?: ""
    Column(Modifier.width(140.dp).clickable(onClick = onClick)) {
        PlaceholderArtwork(
            url = artwork,
            description = title,
            modifier =
                Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
                    .clip(if (item.artist != null) RoundedCornerShape(50) else RoundedCornerShape(8.dp)),
        )
        Spacer(Modifier.height(6.dp))
        Text(title, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(
            subtitle,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** "Home ⌄" top bar title that opens the Home source list, like the upstream app. */
@Composable
internal fun HomeSourceTitle(
    text: String,
    onClick: () -> Unit,
) {
    Row(
        Modifier.clickable(role = Role.DropdownList, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, style = MaterialTheme.typography.titleLargeEmphasized)
        Icon(
            MetrolistIcons.Outlined.KeyboardArrowDown,
            contentDescription = "Change Home source",
            modifier = Modifier.padding(start = 4.dp).size(24.dp),
        )
    }
}

/** Current Home source under the "Home" title; tapping it also opens the source list. */
@Composable
internal fun HomeSourceSubtitle(onClick: () -> Unit) {
    Text(rememberHomeSourceTitle(), modifier = Modifier.clickable(role = Role.DropdownList, onClick = onClick))
}

/** Home from an imported `.mfp` plugin: its own shelves, loaded through the plugin's `home` callback. */
@Composable
internal fun MfpHomeContent(
    plugin: MfpPluginInfo,
    language: String,
    country: String,
    onMessage: (String) -> Unit,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
) {
    var shelves by remember(plugin.id) { mutableStateOf<List<HomeShelf>?>(null) }
    var error by remember(plugin.id) { mutableStateOf<String?>(null) }
    var attempt by remember(plugin.id) { mutableIntStateOf(0) }
    LaunchedEffect(plugin.id, language, country, attempt) {
        error = null
        try {
            shelves = MfpPlugins.home(plugin.id, language, country)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            error = failure.message ?: "The plugin's Home failed to load"
        }
    }
    val unavailable = "Playing items from ${plugin.homeTitle} isn't available on iOS yet."
    LazyColumn(modifier, contentPadding = contentPadding) {
        item(key = "source") { HomeSourceSwitcher(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) }
        val loaded = shelves
        when {
            error != null ->
                item(key = "error") {
                    Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(error.orEmpty(), color = MaterialTheme.colorScheme.error)
                        TextButton(onClick = { attempt++ }) { Text("Try again") }
                    }
                }
            loaded == null ->
                item(key = "loading") {
                    Text("Loading ${plugin.homeTitle}…", modifier = Modifier.padding(24.dp))
                }
            loaded.isEmpty() ->
                item(key = "empty") { Text("${plugin.homeTitle} returned no Home shelves.", modifier = Modifier.padding(24.dp)) }
            else ->
                loaded.forEachIndexed { index, shelf ->
                    item(key = "shelf_$index") { PlaceholderShelf(shelf) { onMessage(unavailable) } }
                }
        }
    }
}
