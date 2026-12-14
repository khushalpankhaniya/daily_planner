/**
 * Displays draft/saving/saved/error persistence state inside a compact bordered pill.
 * Uses neutral surface styling for dirty drafts ("Unsaved changes"), spinner during Saving, and primary tint when committed.
 */
package com.example.dailyplanner.core.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.example.dailyplanner.R
import com.example.dailyplanner.core.ui.theme.PlannerShapesToken
import com.example.dailyplanner.core.ui.theme.PlannerTheme
import com.example.dailyplanner.core.ui.theme.PlannerThemeTokens
import com.example.dailyplanner.core.ui.theme.Spacing

/**
 * Persistence status displayed in the editor top bar.
 */
enum class SaveState {
    Unsaved,
    Saving,
    Saved,
    Error
}

/**
 * Displays draft/saving/saved/error state inside a compact bordered pill.
 */
@Composable
fun SavedChip(
    state: SaveState,
    modifier: Modifier = Modifier,
    compact: Boolean = false
) {
    val contentColor = when (state) {
        SaveState.Unsaved -> MaterialTheme.colorScheme.onSurfaceVariant
        SaveState.Saving -> MaterialTheme.colorScheme.onSurfaceVariant
        SaveState.Saved -> PlannerThemeTokens.extendedColors.success
        SaveState.Error -> MaterialTheme.colorScheme.error
    }

    val containerColor = when (state) {
        SaveState.Unsaved -> MaterialTheme.colorScheme.surface
        SaveState.Saving -> MaterialTheme.colorScheme.surface
        SaveState.Saved -> MaterialTheme.colorScheme.primaryContainer
        SaveState.Error -> MaterialTheme.colorScheme.error.copy(alpha = 0.1f)
    }

    val label = when (state) {
        SaveState.Unsaved -> stringResource(R.string.state_unsaved_changes)
        SaveState.Saving -> stringResource(R.string.state_saving)
        SaveState.Saved -> stringResource(R.string.state_saved)
        SaveState.Error -> stringResource(R.string.state_save_error)
    }

    Surface(
        modifier = modifier.semantics { contentDescription = label },
        shape = PlannerShapesToken.Chip,
        color = containerColor,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Row(
            modifier = Modifier.padding(
                horizontal = if (compact) Spacing.sm else Spacing.md,
                vertical = Spacing.xs
            ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs)
        ) {
            when (state) {
                SaveState.Unsaved -> Icon(
                    imageVector = Icons.Outlined.EditNote,
                    contentDescription = null,
                    tint = contentColor,
                    modifier = Modifier.size(14.dp)
                )

                SaveState.Saving -> CircularProgressIndicator(
                    modifier = Modifier.size(14.dp),
                    strokeWidth = 2.dp,
                    color = contentColor
                )

                SaveState.Saved -> Icon(
                    imageVector = Icons.Outlined.CheckCircle,
                    contentDescription = null,
                    tint = contentColor,
                    modifier = Modifier.size(14.dp)
                )

                SaveState.Error -> Icon(
                    imageVector = Icons.Outlined.ErrorOutline,
                    contentDescription = null,
                    tint = contentColor,
                    modifier = Modifier.size(14.dp)
                )
            }

            if (!compact) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodySmall,
                    color = contentColor,
                    maxLines = 1
                )
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun SavedChipPreview() {
    PlannerTheme {
        Row(
            modifier = Modifier.padding(Spacing.lg),
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
        ) {
            SavedChip(state = SaveState.Unsaved)
            SavedChip(state = SaveState.Saving)
            SavedChip(state = SaveState.Saved)
            SavedChip(state = SaveState.Error)
        }
    }
}
