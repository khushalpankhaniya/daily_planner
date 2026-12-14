package com.example.dailyplanner.core.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.example.dailyplanner.core.ui.theme.PlannerShapesToken
import com.example.dailyplanner.core.ui.theme.PlannerTheme
import com.example.dailyplanner.core.ui.theme.Spacing

@Composable
fun LoadingSkeletonGrid(
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(Spacing.lg)
    ) {
        SkeletonTemplateCard(aspectRatio = 0.75f)
        SkeletonTemplateCard(aspectRatio = 1.4f)
    }
}

@Composable
private fun SkeletonTemplateCard(
    aspectRatio: Float,
    modifier: Modifier = Modifier
) {
    val placeholderColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.6f)
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = PlannerShapesToken.Card,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(aspectRatio)
                    .background(placeholderColor)
            )
            Column(
                modifier = Modifier.padding(Spacing.lg),
                verticalArrangement = Arrangement.spacedBy(Spacing.sm)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(0.55f)
                        .height(18.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(placeholderColor)
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth(0.28f)
                        .height(14.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(placeholderColor)
                )
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun LoadingSkeletonGridPreview() {
    PlannerTheme {
        LoadingSkeletonGrid(modifier = Modifier.padding(Spacing.lg))
    }
}
