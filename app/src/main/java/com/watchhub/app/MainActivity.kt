package com.watchhub.app

import androidx.compose.animation.togetherWith
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.watchhub.app.ui.glassBackdrop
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
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import com.watchhub.app.ui.TrendsScreen
import com.watchhub.app.ui.AddStepsDialog
import com.watchhub.app.data.ManualSteps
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.watchhub.app.ble.WatchLink

class MainActivity : ComponentActivity() {
    /** Counts "Sync watch" requests from the app shortcut (or any intent with [ACTION_SYNC_WATCH]). */
    private val syncRequests = mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        com.watchhub.app.ble.Workouts.init(this)
        enableEdgeToEdge()
        if (savedInstanceState == null && intent?.action == ACTION_SYNC_WATCH) syncRequests.intValue++
        setContent {
            WatchHubTheme {
                Box(Modifier.fillMaxSize().glassBackdrop().safeDrawingPadding()) {
                    AppScreen(syncRequests.intValue)
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == ACTION_SYNC_WATCH) syncRequests.intValue++
    }

    companion object {
        const val ACTION_SYNC_WATCH = "com.watchhub.app.action.SYNC_WATCH"
    }
}

/** How long Nothing X stays open so it can sync the watch. */
private const val WATCH_SYNC_MS = 6_000L

private enum class Stage { Checking, Unavailable, NeedsPermission, Ready }

@Composable
private fun AppScreen(syncRequests: Int) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val repo = remember { HealthRepository(context) }

    var stage by remember { mutableStateOf(Stage.Checking) }
    var snapshot by remember { mutableStateOf(SnapshotStore.load(context)) }
    var refreshing by remember { mutableStateOf(false) }
    var watchOnly by remember { mutableStateOf(SnapshotStore.watchOnly(context)) }
    var backgroundAllowed by remember { mutableStateOf(true) }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var healthView by rememberSaveable { mutableIntStateOf(0) }
    var reselected by remember { mutableIntStateOf(0) } // counts taps on the tab already open
    var detail by rememberSaveable { mutableStateOf<String?>(null) }

    var syncing by remember { mutableStateOf(false) }
    var showAddSteps by remember { mutableStateOf(false) }

    suspend fun reload() {
        refreshing = true
        Refresher.refresh(context)?.let { snapshot = it }
        backgroundAllowed = runCatching { repo.hasAllPermissions() }.getOrDefault(false)
        refreshing = false
    }

    fun refresh() {
        scope.launch { reload() }
    }

    /**
     * Nothing X has no public "sync now" command, but opening it makes it sync the watch and write
     * to Health Connect within a few seconds. So: open Nothing X, then come back to Watch Hub.
     */
    fun syncWatch() {
        // Direct connection (Watch Hub paired with the watch): sync over Bluetooth, no Nothing X.
        val direct = com.watchhub.app.ble.WatchSync(context)
        val btAllowed = android.os.Build.VERSION.SDK_INT < 31 || androidx.core.content.ContextCompat.checkSelfPermission(
            context, android.Manifest.permission.BLUETOOTH_CONNECT,
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        if (direct.hasAnyKey() && btAllowed) {
            syncing = true
            scope.launch {
                if (com.watchhub.app.ble.WatchLink.isEnabled(context)) {
                    com.watchhub.app.ble.WatchLink.syncNow(context)
                    delay(8_000)
                } else {
                    runCatching { direct.run { } }
                }
                reload()
                delay(3_000)
                reload()
                syncing = false
            }
            return
        }
        val launch = context.packageManager.getLaunchIntentForPackage(HealthRepository.WATCH_PACKAGE)
        if (launch == null) {
            refresh()
            return
        }
        syncing = true
        context.startActivity(launch)
        scope.launch {
            delay(WATCH_SYNC_MS)
            // Bring Watch Hub back. Android allows this because the app started an activity seconds ago;
            // if it is ever blocked, the user just switches back and ON_RESUME below finishes the job.
            runCatching {
                context.startActivity(
                    Intent(context, MainActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                )
            }
        }
    }

    // "Sync watch" from the app shortcut: run once per request, as soon as permissions are known.
    var handledSyncRequests by rememberSaveable { mutableIntStateOf(0) }
    LaunchedEffect(syncRequests, stage) {
        if (stage == Stage.Ready && syncRequests > handledSyncRequests) {
            handledSyncRequests = syncRequests
            syncWatch()
        }
    }

    // ON_START also covers returning from the background. Do not open Nothing X
    // automatically or override the user's choice to disable the persistent link.
    if (stage == Stage.Ready) {
        LifecycleStartEffect(Unit) {
            val allowed = android.os.Build.VERSION.SDK_INT < 31 ||
                androidx.core.content.ContextCompat.checkSelfPermission(
                    context, android.Manifest.permission.BLUETOOTH_CONNECT,
                ) == android.content.pm.PackageManager.PERMISSION_GRANTED
            if (allowed && WatchLink.isEnabled(context) && !syncing && syncRequests <= handledSyncRequests) {
                WatchLink.syncNow(context)
            }
            onStopOrDispose { }
        }
        val link by WatchLink.status.collectAsStateWithLifecycle()
        LaunchedEffect(link.lastSync) {
            if (link.lastSync != null) snapshot = SnapshotStore.load(context)
        }
    }

    // Reload whenever Watch Hub comes back to the screen. After a sync, reload a few more times
    // because Nothing X can still be writing for several seconds.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (stage != Stage.Ready) return@LifecycleEventEffect
        if (syncing) {
            scope.launch {
                reload()
                delay(4_000)
                reload()
                delay(6_000)
                reload()
                syncing = false
            }
        } else {
            refresh()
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

    // Adding steps needs write access, asked for only when the user first adds steps.
    val writeLauncher = rememberLauncherForActivityResult(
        PermissionController.createRequestPermissionResultContract()
    ) { granted -> if (ManualSteps.WRITE_PERMISSION in granted) showAddSteps = true }

    fun addSteps() {
        scope.launch {
            if (runCatching { ManualSteps(context).canWrite() }.getOrDefault(false)) showAddSteps = true
            else writeLauncher.launch(setOf(ManualSteps.WRITE_PERMISSION))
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
            if (showAddSteps) {
                AddStepsDialog(onDismiss = { showAddSteps = false }, onChanged = ::refresh)
            }
            val tabs = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
            androidx.compose.animation.AnimatedContent(
                targetState = tab,
                transitionSpec = {
                    val dir = if (targetState > initialState) 1 else -1
                    val move = androidx.compose.animation.core.spring<androidx.compose.ui.unit.IntOffset>(dampingRatio = 0.9f, stiffness = 420f)
                    (androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(220, delayMillis = 40)) +
                        androidx.compose.animation.slideInHorizontally(move) { dir * it / 7 })
                        .togetherWith(
                            androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(120)) +
                                androidx.compose.animation.slideOutHorizontally(move) { -dir * it / 7 },
                        )
                },
                modifier = Modifier.weight(1f),
                label = "tabs",
            ) { shown -> tabs.SaveableStateProvider(shown) {
                if (shown == 0) {
                    com.watchhub.app.ui.DeviceHome(syncing = syncing, onSync = ::syncWatch, onOpenWorkouts = { tab = 2 }, reselected = reselected)
                } else if (shown == 1) {
                    com.watchhub.app.ui.MorphHost(detail, onBack = { detail = null }) { page ->
                    val back = { detail = null }
                    // The week card opens a day's steps ("steps:<date>"), so it has a key of its own.
                    if (page != null) com.watchhub.app.ui.MorphPage(if (page.startsWith("steps:")) "week" else page) {
                    if (page == "sleep") com.watchhub.app.ui.SleepScreen(watchOnly, back)
                    else if (page == "heart") com.watchhub.app.ui.HeartDetail(watchOnly, back)
                    else if (page == "spo2") com.watchhub.app.ui.OxygenDetail(watchOnly, back)
                    else if (page == "vo2") com.watchhub.app.ui.Vo2Detail(watchOnly, back)
                    else com.watchhub.app.ui.StepsDetail(
                        watchOnly, snapshot.stepsGoal,
                        runCatching { java.time.LocalDate.parse(page.substringAfter(":")) }.getOrDefault(java.time.LocalDate.now()), back,
                    )
                    }
                    else Column(Modifier.fillMaxSize()) {
                        com.watchhub.app.ui.Segmented(listOf("Today", "Trends"), healthView) { healthView = it }
                        androidx.compose.animation.Crossfade(healthView, Modifier.weight(1f), animationSpec = androidx.compose.animation.core.tween(240), label = "health") { view ->
                            if (view == 0) Dashboard(
                                snapshot = snapshot,
                                refreshing = refreshing,
                                watchOnly = watchOnly,
                                backgroundAllowed = backgroundAllowed,
                                onRefresh = ::refresh,
                                syncing = syncing,
                                onSyncWatch = ::syncWatch,
                                onAddSteps = ::addSteps,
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
                                onOpen = { detail = it },
                            ) else TrendsScreen(watchOnly = watchOnly, goal = snapshot.stepsGoal, reloadKey = snapshot.fetchedAt)
                        }
                    }
                    }
                } else {
                    com.watchhub.app.ui.WorkoutsScreen(reselected = reselected)
                }
            } }
            com.watchhub.app.ui.BottomBar(
                items = listOf("Device" to Icons.Filled.Home, "Health" to Icons.Filled.Favorite, "Workouts" to Icons.Filled.PlayArrow),
                selected = tab,
            ) { if (it == tab) { detail = null; reselected++ }; tab = it }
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
