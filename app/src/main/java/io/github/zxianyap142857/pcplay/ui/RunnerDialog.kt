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
import io.github.zxianyap142857.pcplay.core.GameRunner

/**
 * Chooses which add-on runs one game: the engine's own add-on, or the
 * Windows add-on for games whose data is locked by their own Windows code.
 */
@Composable
fun RunnerDialog(
    selected: GameRunner,
    onPick: (GameRunner) -> Unit,
    onCancel: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("Play with") },
        text = {
            Column(Modifier.selectableGroup()) {
                GameRunner.entries.forEach { r ->
                    Row(
                        Modifier.fillMaxWidth()
                            .selectable(selected = selected == r, onClick = { onPick(r) }, role = Role.RadioButton)
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = selected == r, onClick = null)
                        Column(Modifier.padding(start = 12.dp)) {
                            Text(r.label, style = MaterialTheme.typography.bodyLarge)
                            Text(r.detail, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                Text(
                    "Choose the Windows add-on when the engine add-on says the game's data is locked " +
                        "(for example a .tpm plugin or a developer key). The game then unlocks its own data, as on a PC.",
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        },
        confirmButton = { TextButton(onClick = onCancel) { Text("Close") } },
    )
}
