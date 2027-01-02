package io.github.vincpad.farouk.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import io.github.vincpad.farouk.domain.LocalNetwork

@Composable
fun FaroukRoot(
    openTask: String? = null,
    onTaskOpened: () -> Unit = {},
    app: AppViewModel = hiltViewModel(),
) {
    val loggedIn by app.loggedIn.collectAsStateWithLifecycle()
    when (loggedIn) {
        null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        false -> LoginScreen(app)
        true -> {
            // Permission revoked since the login: ask again, then sync.
            val context = LocalContext.current
            val server by app.serverUrl.collectAsStateWithLifecycle()
            val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { app.syncNow() }
            LaunchedEffect(server) {
                if (server.isNotEmpty() && needsLocalNetworkPermission(context, server)) ask.launch(LocalNetwork.PERMISSION)
            }
            val nav = rememberNavController()
            // A notification or the widget asked for a task.
            LaunchedEffect(openTask) {
                if (openTask != null) {
                    nav.navigate("task/$openTask") { launchSingleTop = true }
                    onTaskOpened()
                }
            }
            NavHost(
                nav,
                startDestination = "home",
                // No animations anywhere (user's choice): screens switch at once.
                enterTransition = { EnterTransition.None },
                exitTransition = { ExitTransition.None },
                popEnterTransition = { EnterTransition.None },
                popExitTransition = { ExitTransition.None },
            ) {
                composable("home") {
                    HomeScreen(
                        onOpenTask = { nav.navigate("task/$it") },
                        onOpenProject = { nav.navigate("project/$it") },
                        onOpenDone = { nav.navigate("done") },
                        onOpenTrash = { nav.navigate("trash") },
                        onLogout = app::logout,
                    )
                }
                composable("project/{id}") { entry ->
                    ProjectScreen(
                        projectId = entry.arguments?.getString("id").orEmpty(),
                        onOpenTask = { nav.navigate("task/$it") },
                        onBack = { nav.popBackStack() },
                    )
                }
                composable("done") { DoneScreen(onOpenTask = { nav.navigate("task/$it") }, onBack = { nav.popBackStack() }) }
                composable("trash") { TrashScreen(onBack = { nav.popBackStack() }) }
                composable("task/{id}") { TaskDetailScreen(onBack = { nav.popBackStack() }) }
            }
        }
    }
}
