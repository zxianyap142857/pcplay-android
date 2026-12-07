package io.github.zxianyap142857.pcplay.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.github.zxianyap142857.pcplay.core.MovieQuality

/**
 * Picks how big movies play. With [defaultQuality] set (a single game), the
 * first choice is "Use default", which is passed back as null.
 */
@Composable
fun MovieQualityDialog(
    title: String,
    selected: MovieQuality?,
    defaultQuality: MovieQuality?,
    onPick: (MovieQuality?) -> Unit,
    onCancel: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(title) },
        text = {
            Column(Modifier.selectableGroup()) {
                if (defaultQuality != null) {
                    QualityRow(
                        label = "Use default (${defaultQuality.label})",
                        detail = "Follows the default in Engine add-ons.",
                        checked = selected == null,
                        onClick = { onPick(null) },
                    )
                }
                MovieQuality.entries.forEach { q ->
                    QualityRow(q.label, q.detail, checked = selected == q, onClick = { onPick(q) })
                }
                Text(
                    "Applies to KiriKiri games from their next start.",
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        },
        confirmButton = { TextButton(onClick = onCancel) { Text("Close") } },
    )
}

@Composable
private fun QualityRow(label: String, detail: String, checked: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .selectable(selected = checked, onClick = onClick, role = Role.RadioButton)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = checked, onClick = null)
        Column(Modifier.padding(start = 12.dp)) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            Text(detail, style = MaterialTheme.typography.bodySmall)
        }
    }
}
