/**
 * Displays a full-card preview and description for a selected template before creating a planner copy.
 * Renders thumbnails using the template's resolved aspect ratio and triggers versioned JSON download on use.
 */
package com.example.dailyplanner.feature.preview

import android.util.Log
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BrokenImage
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import com.example.dailyplanner.R
import com.example.dailyplanner.core.ui.components.DetailTopBar
import com.example.dailyplanner.core.ui.components.EmptyState
import com.example.dailyplanner.core.ui.components.PrimaryButton
import com.example.dailyplanner.core.ui.theme.PlannerShapesToken
import com.example.dailyplanner.core.ui.theme.PlannerTheme
import com.example.dailyplanner.core.ui.theme.Spacing
import com.example.dailyplanner.feature.templates.data.RemoteTemplate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
fun TemplatePreviewScreen(
    template: RemoteTemplate?,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    onUseTemplate: suspend (String) -> Result<String> = { Result.success("") },
    onTemplateReady: (String) -> Unit = {}
) {
    val scope = rememberCoroutineScope()
    var isDownloading by remember { mutableStateOf(false) }
    var downloadError by remember { mutableStateOf<String?>(null) }

    Column(modifier = modifier.fillMaxSize()) {
        DetailTopBar(
            title = stringResource(R.string.title_template_preview),
            onBack = onBack
        )

        if (template == null) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                EmptyState(
                    title = stringResource(R.string.templates_empty_title),
                    message = stringResource(R.string.templates_empty_message)
                )
            }
        } else {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(Spacing.lg),
                verticalArrangement = Arrangement.spacedBy(Spacing.lg)
            ) {
                PortraitPreviewImage(
                    name = template.name,
                    thumbnailUrl = template.versionedThumbnailUrl,
                    aspectRatio = template.aspectRatio
                )

                Surface(
                    shape = PlannerShapesToken.Chip,
                    color = MaterialTheme.colorScheme.primaryContainer
                ) {
                    Text(
                        text = stringResource(
                            R.string.template_preview_category_label,
                            template.displayCategory
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(
                            horizontal = Spacing.md,
                            vertical = Spacing.xs
                        )
                    )
                }

                Text(
                    text = template.name,
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onBackground
                )

                val description = template.description
                if (!description.isNullOrBlank()) {
                    Text(
                        text = description,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                downloadError?.let { error ->
                    Text(
                        text = error,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }

            val friendlyOpenError = stringResource(R.string.editor_error_template_open)
            PreviewStickyFooter(
                isDownloading = isDownloading,
                onUseTemplate = {
                    if (!isDownloading) {
                        scope.launch {
                            isDownloading = true
                            downloadError = null
                            try {
                                val result = onUseTemplate(template.id)
                                result.onSuccess {
                                    onTemplateReady(template.id)
                                }.onFailure { err ->
                                    Log.e("Templates", "Failed to download template ${template.id}", err)
                                    downloadError = friendlyOpenError
                                }
                            } catch (e: CancellationException) {
                                throw e
                            } finally {
                                isDownloading = false
                            }
                        }
                    }
                }
            )
        }
    }
}

@Composable
private fun PortraitPreviewImage(
    name: String,
    thumbnailUrl: String?,
    aspectRatio: Float
) {
    LaunchedEffect(thumbnailUrl) {
        if (!thumbnailUrl.isNullOrBlank()) {
            Log.d("Templates", "Final image URL used (preview): $thumbnailUrl")
        }
    }

    var imageState by remember(thumbnailUrl) {
        mutableStateOf<AsyncImagePainter.State>(AsyncImagePainter.State.Empty)
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = PlannerShapesToken.Card,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(aspectRatio.coerceIn(0.4f, 2.5f))
                .background(MaterialTheme.colorScheme.background),
            contentAlignment = Alignment.Center
        ) {
            if (!thumbnailUrl.isNullOrBlank()) {
                AsyncImage(
                    model = thumbnailUrl,
                    contentDescription = name,
                    contentScale = ContentScale.Crop,
                    onState = { imageState = it },
                    modifier = Modifier.fillMaxSize()
                )
            }

            when {
                thumbnailUrl.isNullOrBlank() || imageState is AsyncImagePainter.State.Loading -> {
                    Icon(
                        imageVector = Icons.Outlined.Image,
                        contentDescription = stringResource(R.string.cd_template_preview),
                        tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.65f),
                        modifier = Modifier.size(48.dp)
                    )
                }

                imageState is AsyncImagePainter.State.Error -> {
                    Icon(
                        imageVector = Icons.Outlined.BrokenImage,
                        contentDescription = stringResource(R.string.cd_template_preview),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(48.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun PreviewStickyFooter(
    isDownloading: Boolean,
    onUseTemplate: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surface
    ) {
        Column(modifier = Modifier.navigationBarsPadding()) {
            HorizontalDivider(
                thickness = 1.dp,
                color = MaterialTheme.colorScheme.outline
            )
            PrimaryButton(
                text = if (isDownloading) {
                    stringResource(R.string.action_downloading_template)
                } else {
                    stringResource(R.string.action_use_template)
                },
                isLoading = isDownloading,
                onClick = onUseTemplate,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(Spacing.lg)
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun TemplatePreviewScreenPreview() {
    PlannerTheme {
        TemplatePreviewScreen(
            template = RemoteTemplate(
                id = "tpl_daily_01",
                name = "Daily Planner",
                category = "daily",
                description = "Hourly schedule with notes and to-do"
            ),
            onBack = {}
        )
    }
}
