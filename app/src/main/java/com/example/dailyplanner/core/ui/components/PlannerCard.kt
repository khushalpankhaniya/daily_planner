/**
 * Reusable card summarizing a saved user planner with thumbnail, completion bar, reminder indicator, and actions.
 * Allows an independent tap callback on the reminder bell indicator to view planner-linked reminders directly.
 */
package com.example.dailyplanner.core.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BrokenImage
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.example.dailyplanner.R
import com.example.dailyplanner.core.ui.theme.PlannerShapesToken
import com.example.dailyplanner.core.ui.theme.PlannerTheme
import com.example.dailyplanner.core.ui.theme.Spacing

@Composable
fun PlannerCard(
    title: String,
    templateName: String,
    dateText: String,
    modifier: Modifier = Modifier,
    progress: Float? = null,
    hasReminder: Boolean = false,
    thumbnailUrl: String? = null,
    onClick: () -> Unit = {},
    onReminderClick: (() -> Unit)? = null,
    trailingContent: (@Composable () -> Unit)? = null
) {
    val placeholderPainter = ColorPainter(MaterialTheme.colorScheme.primaryContainer)
    val errorPainter = rememberVectorPainter(Icons.Outlined.BrokenImage)

    Card(
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        shape = PlannerShapesToken.Card,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Row(
            modifier = Modifier.padding(Spacing.md),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.md)
        ) {
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center
            ) {
                if (thumbnailUrl.isNullOrBlank()) {
                    Icon(
                        imageVector = Icons.Outlined.Description,
                        contentDescription = stringResource(R.string.cd_planner_thumbnail),
                        tint = MaterialTheme.colorScheme.primary
                    )
                } else {
                    AsyncImage(
                        model = thumbnailUrl,
                        contentDescription = title,
                        contentScale = ContentScale.Crop,
                        placeholder = placeholderPainter,
                        error = errorPainter,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(Spacing.xs)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )

                    if (hasReminder) {
                        val indicatorModifier = Modifier
                            .padding(start = Spacing.xs)
                            .clip(RoundedCornerShape(8.dp))
                            .let { base ->
                                if (onReminderClick != null) {
                                    base.clickable(onClick = onReminderClick)
                                } else {
                                    base
                                }
                            }
                            .padding(Spacing.xs)
                        Box(
                            modifier = indicatorModifier,
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.NotificationsActive,
                                contentDescription = stringResource(R.string.cd_reminder_badge),
                                tint = MaterialTheme.colorScheme.tertiary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }

                Text(
                    text = "$templateName • $dateText",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                if (progress != null) {
                    LinearProgressIndicator(
                        progress = { progress.coerceIn(0f, 1f) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = Spacing.xs)
                            .height(6.dp),
                        color = MaterialTheme.colorScheme.primary,
                        trackColor = MaterialTheme.colorScheme.primaryContainer,
                        strokeCap = StrokeCap.Round
                    )
                }
            }

            if (trailingContent != null) {
                trailingContent()
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun PlannerCardPreview() {
    PlannerTheme {
        PlannerCard(
            title = "Monday Plan",
            templateName = "Daily Planner",
            dateText = "Dec 12, 2026",
            progress = 0.65f,
            hasReminder = true,
            modifier = Modifier.padding(Spacing.lg)
        )
    }
}
