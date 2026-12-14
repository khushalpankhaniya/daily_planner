/*
 * WHY: Presents the first-launch 3-page onboarding carousel introducing Daily Planner.
 * HOW: Uses a HorizontalPager with brand-matched vector artwork, animated dot-to-pill
 * indicators, BackHandler page stepping, edge-to-edge insets, and reduced-motion support.
 */
package com.example.dailyplanner.feature.welcome

import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.dailyplanner.R
import com.example.dailyplanner.core.ui.theme.PlannerShapesToken
import com.example.dailyplanner.core.ui.theme.Spacing
import kotlinx.coroutines.launch

/**
 * Why: Describes the immutable content of a single onboarding page.
 * How: Binds string and drawable resource IDs so all user-visible text stays localized.
 */
private data class WelcomePageContent(
    @DrawableRes val iconRes: Int,
    @StringRes val titleRes: Int,
    @StringRes val bodyRes: Int,
    @StringRes val contentDescriptionRes: Int
)

private val welcomePages = listOf(
    WelcomePageContent(
        iconRes = R.drawable.ic_launcher_foreground,
        titleRes = R.string.welcome_title_1,
        bodyRes = R.string.welcome_body_1,
        contentDescriptionRes = R.string.welcome_cd_1
    ),
    WelcomePageContent(
        iconRes = R.drawable.ic_welcome_write,
        titleRes = R.string.welcome_title_2,
        bodyRes = R.string.welcome_body_2,
        contentDescriptionRes = R.string.welcome_cd_2
    ),
    WelcomePageContent(
        iconRes = R.drawable.ic_welcome_reminder,
        titleRes = R.string.welcome_title_3,
        bodyRes = R.string.welcome_body_3,
        contentDescriptionRes = R.string.welcome_cd_3
    )
)

/**
 * Why: Renders the 3-page welcome experience shown only on first launch or when re-opened
 * from Home's menu.
 * How: Hosts a HorizontalPager with Skip, Next/Get started, animated page indicator,
 * BackHandler navigation, and reduced-motion-aware entrance animations.
 */
@Composable
fun WelcomeScreen(
    onFinish: () -> Unit,
    modifier: Modifier = Modifier
) {
    val pagerState = rememberPagerState(pageCount = { welcomePages.size })
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val context = LocalContext.current

    // Respect Android's "Remove animations" accessibility setting.
    val animationsDisabled = remember(context) {
        runCatching {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f
            ) == 0f
        }.getOrDefault(false)
    }

    // Trigger a subtle haptic tick whenever the user moves to a new page after initial render.
    var hasRenderedInitialPage by remember { mutableStateOf(false) }
    LaunchedEffect(pagerState.currentPage) {
        if (hasRenderedInitialPage) {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        } else {
            hasRenderedInitialPage = true
        }
    }

    // Back on pages 2 and 3 steps back one page instead of closing the activity.
    BackHandler(enabled = pagerState.currentPage > 0) {
        scope.launch {
            val target = (pagerState.currentPage - 1).coerceAtLeast(0)
            if (animationsDisabled) {
                pagerState.scrollToPage(target)
            } else {
                pagerState.animateScrollToPage(target)
            }
        }
    }

    val isLastPage = pagerState.currentPage == welcomePages.lastIndex

    Surface(
        modifier = modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = Spacing.lg, vertical = Spacing.md)
        ) {
            // Top bar with right-aligned Skip button (>= 48dp touch target).
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(
                    onClick = onFinish,
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text(
                        text = stringResource(R.string.welcome_skip),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            HorizontalPager(
                state = pagerState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) { pageIndex ->
                WelcomePageItem(
                    page = welcomePages[pageIndex],
                    isActive = pagerState.currentPage == pageIndex,
                    animationsDisabled = animationsDisabled,
                    modifier = Modifier.fillMaxSize()
                )
            }

            Spacer(modifier = Modifier.height(Spacing.md))

            WelcomePageIndicator(
                pageCount = welcomePages.size,
                currentPage = pagerState.currentPage,
                animationsDisabled = animationsDisabled,
                modifier = Modifier.align(Alignment.CenterHorizontally)
            )

            Spacer(modifier = Modifier.height(Spacing.lg))

            Button(
                onClick = {
                    if (isLastPage) {
                        onFinish()
                    } else {
                        scope.launch {
                            val next = (pagerState.currentPage + 1).coerceAtMost(welcomePages.lastIndex)
                            if (animationsDisabled) {
                                pagerState.scrollToPage(next)
                            } else {
                                pagerState.animateScrollToPage(next)
                            }
                        }
                    }
                },
                shape = PlannerShapesToken.Button,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp)
            ) {
                Text(
                    text = stringResource(
                        if (isLastPage) R.string.welcome_get_started else R.string.welcome_next
                    ),
                    style = MaterialTheme.typography.labelLarge
                )
            }
        }
    }
}

/**
 * Why: Renders a single welcome page with centered brand illustration, title, and body text.
 * How: Scrolls vertically if needed at 200% font scale and animates a 300ms fade + 12dp upward
 * slide when becoming active (unless animations are disabled).
 */
@Composable
private fun WelcomePageItem(
    page: WelcomePageContent,
    isActive: Boolean,
    animationsDisabled: Boolean,
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current
    val slideDistancePx = remember(density) { with(density) { 12.dp.toPx() } }
    val alphaAnim = remember { Animatable(if (animationsDisabled) 1f else 0f) }
    val offsetAnim = remember { Animatable(if (animationsDisabled) 0f else slideDistancePx) }

    LaunchedEffect(isActive, animationsDisabled) {
        if (animationsDisabled) {
            alphaAnim.snapTo(1f)
            offsetAnim.snapTo(0f)
        } else if (isActive) {
            alphaAnim.snapTo(0f)
            offsetAnim.snapTo(slideDistancePx)
            launch {
                alphaAnim.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(durationMillis = 300, easing = FastOutSlowInEasing)
                )
            }
            launch {
                offsetAnim.animateTo(
                    targetValue = 0f,
                    animationSpec = tween(durationMillis = 300, easing = FastOutSlowInEasing)
                )
            }
        }
    }

    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(horizontal = Spacing.sm)
            .graphicsLayer {
                alpha = alphaAnim.value
                translationY = offsetAnim.value
            },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(
            modifier = Modifier
                .size(168.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center
        ) {
            Image(
                painter = painterResource(id = page.iconRes),
                contentDescription = stringResource(id = page.contentDescriptionRes),
                modifier = Modifier.size(120.dp)
            )
        }

        Spacer(modifier = Modifier.height(Spacing.xl))

        Text(
            text = stringResource(id = page.titleRes),
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.onBackground,
            textAlign = TextAlign.Center
        )

        Spacer(modifier = Modifier.height(Spacing.md))

        Text(
            text = stringResource(id = page.bodyRes),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
    }
}

/**
 * Why: Shows the user's current position across the 3 welcome pages.
 * How: Expands the active dot into a pill and announces "Page X of 3" for screen readers.
 */
@Composable
private fun WelcomePageIndicator(
    pageCount: Int,
    currentPage: Int,
    animationsDisabled: Boolean,
    modifier: Modifier = Modifier
) {
    val indicatorCd = stringResource(R.string.welcome_page_indicator_cd, currentPage + 1, pageCount)

    Row(
        modifier = modifier.semantics { contentDescription = indicatorCd },
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
        verticalAlignment = Alignment.CenterVertically
    ) {
        repeat(pageCount) { index ->
            val selected = index == currentPage
            val width by animateDpAsState(
                targetValue = if (selected) 24.dp else 8.dp,
                animationSpec = tween(durationMillis = if (animationsDisabled) 0 else 250),
                label = "indicatorWidth"
            )
            val color by animateColorAsState(
                targetValue = if (selected) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.outline
                },
                animationSpec = tween(durationMillis = if (animationsDisabled) 0 else 250),
                label = "indicatorColor"
            )

            Box(
                modifier = Modifier
                    .height(8.dp)
                    .width(width)
                    .clip(CircleShape)
                    .background(color)
            )
        }
    }
}
