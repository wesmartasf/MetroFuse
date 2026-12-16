package dev.metrofuse.sdk

import androidx.compose.material3.AlertDialog
import androidx.compose.runtime.Composable

/** Dialog entry point for plugin UI; on iOS it is the Material 3 alert dialog. */
@Composable
fun PluginAlertDialog(
    onDismissRequest: () -> Unit,
    title: @Composable () -> Unit,
    text: @Composable () -> Unit,
    confirmButton: @Composable () -> Unit,
    dismissButton: @Composable () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismissRequest,
        title = title,
        text = text,
        confirmButton = confirmButton,
        dismissButton = dismissButton,
    )
}
