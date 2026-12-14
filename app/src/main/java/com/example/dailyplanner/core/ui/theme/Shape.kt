package com.example.dailyplanner.core.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.ui.unit.dp

object PlannerShapesToken {
    val Card = RoundedCornerShape(16.dp)
    val Button = RoundedCornerShape(12.dp)
    val Chip = RoundedCornerShape(20.dp)
}

val PlannerShapes = Shapes(
    extraSmall = PlannerShapesToken.Button,
    small = PlannerShapesToken.Button,
    medium = PlannerShapesToken.Card,
    large = PlannerShapesToken.Card,
    extraLarge = PlannerShapesToken.Chip
)
