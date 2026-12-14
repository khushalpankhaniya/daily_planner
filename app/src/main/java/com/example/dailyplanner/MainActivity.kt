/**
 * Single-activity host installing the AndroidX SplashScreen, configuring edge-to-edge bars, and routing root UI.
 * Keeps the splash screen visible until [StartupViewModel.ready] becomes true (at most 1.5 seconds).
 */
package com.example.dailyplanner

import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.dailyplanner.core.startup.StartupViewModel
import com.example.dailyplanner.core.ui.navigation.NotificationNavigationRequest
import com.example.dailyplanner.core.ui.navigation.PlannerAppShell
import com.example.dailyplanner.core.ui.theme.PlannerTheme
import com.example.dailyplanner.core.ui.theme.Surface
import com.example.dailyplanner.feature.reminders.notification.NotificationHelper
import com.example.dailyplanner.feature.welcome.WelcomeScreen
import dagger.hilt.android.AndroidEntryPoint

/**
 * Main launcher activity hosting Jetpack Compose UI and handling notification deep-link intents.
 * Why: installs [installSplashScreen] before `super.onCreate` and attaches the 250ms API 31+ exit fade.
 */
@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    private val startupViewModel: StartupViewModel by viewModels()
    private var pendingNotificationRequest by mutableStateOf<NotificationNavigationRequest?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        val splashScreen = installSplashScreen()
        super.onCreate(savedInstanceState)

        splashScreen.setKeepOnScreenCondition { !startupViewModel.ready.value }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            splashScreen.setOnExitAnimationListener { splashScreenViewProvider ->
                val iconView = runCatching { splashScreenViewProvider.iconView }.getOrNull()
                if (iconView != null) {
                    iconView.animate()
                        .alpha(0f)
                        .setDuration(250L)
                        .withEndAction { splashScreenViewProvider.remove() }
                        .start()
                } else {
                    splashScreenViewProvider.remove()
                }
            }
        }

        handleNotificationIntent(intent)

        val systemBarColor = Surface.toArgb()
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(
                systemBarColor,
                systemBarColor
            ),
            navigationBarStyle = SystemBarStyle.light(
                systemBarColor,
                systemBarColor
            )
        )
        setContent {
            PlannerTheme {
                AppRoot(
                    startupViewModel = startupViewModel,
                    notificationRequest = pendingNotificationRequest,
                    onNotificationRequestHandled = { pendingNotificationRequest = null }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleNotificationIntent(intent)
    }

    private fun handleNotificationIntent(intent: Intent?) {
        val reminderId = intent?.getStringExtra(NotificationHelper.EXTRA_REMINDER_ID) ?: return
        val plannerId = intent.getStringExtra(NotificationHelper.EXTRA_PLANNER_ID)
        pendingNotificationRequest = NotificationNavigationRequest(
            requestKey = System.nanoTime(),
            plannerId = plannerId,
            reminderId = reminderId
        )
        intent.removeExtra(NotificationHelper.EXTRA_REMINDER_ID)
        intent.removeExtra(NotificationHelper.EXTRA_PLANNER_ID)
    }
}

/**
 * Why: Routes the root UI between the first-launch welcome carousel and the main app shell.
 * How: Waits for [StartupViewModel.seenWelcome] to resolve while the splash screen holds,
 * bypasses welcome immediately on notification deep links, and exposes "Show welcome again".
 */
@Composable
private fun AppRoot(
    startupViewModel: StartupViewModel,
    notificationRequest: NotificationNavigationRequest?,
    onNotificationRequestHandled: () -> Unit
) {
    val seenWelcome by startupViewModel.seenWelcome.collectAsStateWithLifecycle()

    LaunchedEffect(notificationRequest) {
        if (notificationRequest != null) {
            startupViewModel.markWelcomeSeen()
        }
    }

    when {
        notificationRequest != null || seenWelcome == true -> {
            PlannerAppShell(
                notificationRequest = notificationRequest,
                onNotificationRequestHandled = onNotificationRequestHandled,
                onShowWelcomeAgain = startupViewModel::resetWelcomeForDemo
            )
        }
        seenWelcome == false -> {
            WelcomeScreen(
                onFinish = startupViewModel::markWelcomeSeen
            )
        }
        else -> {
            Box(modifier = Modifier.fillMaxSize())
        }
    }
}

