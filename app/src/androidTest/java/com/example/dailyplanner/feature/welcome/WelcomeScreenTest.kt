/*
 * WHY: Verifies the 3-page WelcomeScreen navigation, Skip, Next, Get started, and Back behavior on-device.
 * HOW: Uses Jetpack Compose UI test rules against WelcomeScreen wrapped in PlannerTheme.
 */
package com.example.dailyplanner.feature.welcome

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.espresso.Espresso
import com.example.dailyplanner.R
import com.example.dailyplanner.core.ui.theme.PlannerTheme
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Instrumented Compose UI tests for [WelcomeScreen].
 * Why: confirms all 3 onboarding pages render in order and Skip/Next/Get started/Back behave as specified.
 */
class WelcomeScreenTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun welcomeScreen_stepsThroughAllThreePages_nextAndGetStarted() {
        var finished = false
        val activity = composeRule.activity
        composeRule.setContent {
            PlannerTheme {
                WelcomeScreen(onFinish = { finished = true })
            }
        }

        composeRule.onNodeWithText(activity.getString(R.string.welcome_title_1)).assertIsDisplayed()
        composeRule.onNodeWithText(activity.getString(R.string.welcome_next)).performClick()

        composeRule.onNodeWithText(activity.getString(R.string.welcome_title_2)).assertIsDisplayed()
        composeRule.onNodeWithText(activity.getString(R.string.welcome_next)).performClick()

        composeRule.onNodeWithText(activity.getString(R.string.welcome_title_3)).assertIsDisplayed()
        composeRule.onNodeWithText(activity.getString(R.string.welcome_get_started)).performClick()

        composeRule.runOnIdle {
            assertTrue(finished)
        }
    }

    @Test
    fun welcomeScreen_skipButton_finishesImmediately() {
        var finished = false
        val activity = composeRule.activity
        composeRule.setContent {
            PlannerTheme {
                WelcomeScreen(onFinish = { finished = true })
            }
        }

        composeRule.onNodeWithText(activity.getString(R.string.welcome_skip)).performClick()

        composeRule.runOnIdle {
            assertTrue(finished)
        }
    }

    @Test
    fun welcomeScreen_backOnPageTwo_returnsToPageOne() {
        var finished = false
        val activity = composeRule.activity
        composeRule.setContent {
            PlannerTheme {
                WelcomeScreen(onFinish = { finished = true })
            }
        }

        composeRule.onNodeWithText(activity.getString(R.string.welcome_next)).performClick()
        composeRule.onNodeWithText(activity.getString(R.string.welcome_title_2)).assertIsDisplayed()

        Espresso.pressBack()
        composeRule.waitForIdle()

        composeRule.onNodeWithText(activity.getString(R.string.welcome_title_1)).assertIsDisplayed()
        composeRule.runOnIdle {
            assertFalse(finished)
        }
    }
}
