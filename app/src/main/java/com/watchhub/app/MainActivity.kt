package com.watchhub.app

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Home
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import com.watchhub.app.ui.TrendsScreen
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.health.connect.client.PermissionController
import com.watchhub.app.data.HealthRepository
import com.watchhub.app.data.SnapshotStore
import com.watchhub.app.sync.Refresher
import com.watchhub.app.sync.SyncWorker
import com.watchhub.app.ui.Dashboard
import com.watchhub.app.ui.Palette
import com.watchhub.app.ui.WatchHubTheme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            WatchHubTheme {
                Box(Modifier.fillMaxSize().background(Palette.Bg).safeDrawingPadding()) {
                    AppScreen()
                }
            }
        }
    }
}

private enum class Stage { Checking, Unavailable, NeedsPermission, Ready }

@Composable
private fun AppScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val repo = remember { HealthRepository(context) }

    var stage by remember { mutableStateOf(Stage.Checking) }
    var snapshot by remember { mutableStateOf(SnapshotStore.load(context)) }
    var refreshing by remember { mutableStateOf(false) }
    var watchOnly by remember { mutableStateOf(SnapshotStore.watchOnly(context)) }
    var backgroundAllowed by remember { mutableStateOf(true) }
    var tab by rememberSaveable { mutableIntStateOf(0) }

    fun refresh() {
        scope.launch {
            refreshing = true
            Refresher.refresh(context)?.let { snapshot = it }
            backgroundAllowed = runCatching { repo.hasAllPermissions() }.getOrDefault(false)
            refreshing = false
        }
    }

    suspend fun checkPermissions() {
        val granted = runCatching { repo.grantedPermissions() }.getOrDefault(emptySet())
        backgroundAllowed = granted.containsAll(HealthRepository.ALL_PERMISSIONS)
        stage = if (granted.any { it in HealthRepository.READ_PERMISSIONS }) Stage.Ready else Stage.NeedsPermission
        if (stage == Stage.Ready) {
            SyncWorker.schedule(context)
            refresh()
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        PermissionController.createRequestPermissionResultContract()
    ) { scope.launch { checkPermissions() } }

    LaunchedEffect(Unit) {
        if (!HealthRepository.isAvailable(context)) {
            stage = Stage.Unavailable
        } else {
            checkPermissions()
        }
    }

    when (stage) {
        Stage.Checking -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(color = Palette.Heart)
        }

        Stage.Unavailable -> Message(
            title = "Health Connect isn't available",
            body = "Watch Hub reads your watch data from Health Connect. Install or update it, then reopen this app.",
            button = "Get Health Connect",
        ) {
            context.startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=com.google.android.apps.healthdata"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }

        Stage.NeedsPermission -> Message(
            title = "Connect your watch data",
            body = "Your CMF Watch Pro 2 syncs to Nothing X, which saves the data in Health Connect. " +
                "Allow Watch Hub to read it — steps, heart rate, sleep, SpO2, calories and more. " +
                "Also allow background access so widgets stay up to date.",
            button = "Allow access",
        ) { permissionLauncher.launch(HealthRepository.ALL_PERMISSIONS) }

        Stage.Ready -> Column(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f)) {
                if (tab == 0) {
                    Dashboard(
                        snapshot = snapshot,
                        refreshing = refreshing,
                        watchOnly = watchOnly,
                        backgroundAllowed = backgroundAllowed,
                        onRefresh = ::refresh,
                        onWatchOnlyChange = {
                            watchOnly = it
                            SnapshotStore.setWatchOnly(context, it)
                            refresh()
                        },
                        onGoalChange = {
                            SnapshotStore.setStepsGoal(context, it)
                            snapshot = snapshot.copy(stepsGoal = it)
                            refresh()
                        },
                        onFixPermissions = { permissionLauncher.launch(HealthRepository.ALL_PERMISSIONS) },
                    )
                } else {
                    TrendsScreen(watchOnly = watchOnly, goal = snapshot.stepsGoal, reloadKey = snapshot.fetchedAt)
                }
            }
            NavigationBar(containerColor = Palette.Card, windowInsets = WindowInsets(0)) {
                val itemColors = NavigationBarItemDefaults.colors(
                    selectedIconColor = Palette.Bg,
                    indicatorColor = Palette.Text,
                    selectedTextColor = Palette.Text,
                    unselectedIconColor = Palette.Muted,
                    unselectedTextColor = Palette.Muted,
                )
                NavigationBarItem(
                    selected = tab == 0, onClick = { tab = 0 },
                    icon = { Icon(Icons.Filled.Home, contentDescription = null) },
                    label = { Text("Today") }, colors = itemColors,
                )
                NavigationBarItem(
                    selected = tab == 1, onClick = { tab = 1 },
                    icon = { Icon(Icons.Filled.DateRange, contentDescription = null) },
                    label = { Text("Trends") }, colors = itemColors,
                )
            }
        }
    }
}

@Composable
private fun Message(title: String, body: String, button: String, onClick: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(title, color = Palette.Text, fontSize = 24.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
        Spacer(Modifier.height(12.dp))
        Text(body, color = Palette.Muted, fontSize = 15.sp, textAlign = TextAlign.Center)
        Spacer(Modifier.height(28.dp))
        Button(onClick = onClick, colors = ButtonDefaults.buttonColors(containerColor = Palette.Heart)) {
            Text(button)
        }
    }
}
