package com.wds.storage

import com.wds.storage.ui.common.LocalBackdrop
import com.wds.storage.ui.common.LocalGlassState
import io.github.liquidglass.liquidGlassSource
import io.github.liquidglass.rememberLiquidGlassState
import com.wds.storage.ui.common.backdropSource
import kotlinx.coroutines.launch
import androidx.annotation.StringRes
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.navArgument
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.wds.storage.database.TransferState
import com.wds.storage.ui.chat.ChatScreen
import com.wds.storage.ui.common.GlassBackground
import com.wds.storage.ui.common.GlassConfig
import com.wds.storage.ui.common.paintGlassBackground
import com.wds.storage.ui.common.GlassMiniPlayer
import com.wds.storage.ui.common.GlassNavAction
import com.wds.storage.ui.common.GlassNavBar
import com.wds.storage.ui.common.GlassNavItem
import com.wds.storage.ui.common.LocalBottomBarPadding
import com.wds.storage.ui.common.LocalHazeState
import com.wds.storage.ui.common.appViewModel
import com.wds.storage.ui.common.formatSpeed
import com.wds.storage.ui.devices.DevicesScreen
import com.wds.storage.ui.files.FilesScreen
import com.wds.storage.ui.pair.PairScreen
import com.wds.storage.ui.remote.RemoteHostScreen
import com.wds.storage.ui.settings.DataScreen
import com.wds.storage.ui.settings.SettingsScreen
import com.wds.storage.ui.theme.WdsTheme
import com.wds.storage.ui.transfer.TransferScreen
import com.wds.storage.ui.transfer.TransferViewModel
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.haze

class MainActivity : ComponentActivity() {
    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(newBase)
        com.wds.storage.ui.theme.DisplayPrefs.overrideFor(newBase)?.let(::applyOverrideConfiguration)
    }

    /** Id máy cần mở chat (từ thông báo tin nhắn); WdsApp điều hướng rồi xoá về null. */
    private val openChat = mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        createdLayout = resources.configuration.let { it.orientation to it.screenLayout }
        if (savedInstanceState == null) openChat.value = intent?.getStringExtra(EXTRA_OPEN_CHAT)
        setContent { WdsTheme { WdsApp(openChat) } }
    }

    /** Khi phóng to, kích thước dp bị ghi đè cố định nên xoay/gập máy phải tạo lại màn hình. */
    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        val layout = newConfig.orientation to newConfig.screenLayout
        if (com.wds.storage.ui.theme.DisplayPrefs.zoomed && layout != createdLayout) recreate()
    }

    private var createdLayout: Pair<Int, Int>? = null

    override fun onStart() {
        super.onStart()
        Loc.syncSystem()
        // Opening the app is a good moment to look for a new release (at most every few minutes).
        val c = (application as WdsApplication).container
        c.appScope.launch { c.updates.checkIfDue(com.wds.storage.update.UpdateChecker.FOREGROUND_MIN_MS) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        intent.getStringExtra(EXTRA_OPEN_CHAT)?.let { openChat.value = it }
    }

    companion object {
        const val EXTRA_OPEN_CHAT = "open_chat"
    }
}

private enum class Dest(val route: String, @StringRes val labelRes: Int, val icon: ImageVector) {
    DEVICES("devices", R.string.devices, Icons.Filled.PhoneAndroid),
    FILES("files", R.string.files, Icons.Filled.Folder),
    TRANSFER("transfer", R.string.transfers, Icons.Filled.SwapVert),
    SETTINGS("settings", R.string.settings, Icons.Filled.Settings);

    val label: String get() = Loc.t(labelRes)
}

// Chiều cao các phần của lớp nổi phía dưới (khớp Glass.kt): tab bar 64dp + cách đáy 12dp; mini player 56dp + khe 8dp.
private val NAV_BLOCK = 54.dp + 12.dp
private val MINI_BLOCK = 56.dp + 8.dp

@Composable
private fun WdsApp(openChat: MutableState<String?>) {
    val nav = rememberNavController()
    val chatTarget = openChat.value
    LaunchedEffect(chatTarget) {
        if (chatTarget != null) {
            nav.navigate("chat/$chatTarget") { launchSingleTop = true }
            openChat.value = null
        }
    }
    val entry by nav.currentBackStackEntryAsState()
    val current = entry?.destination?.route
    val items = Dest.entries.filter { it != Dest.TRANSFER }.map { GlassNavItem(it.route, it.label, it.icon) }
    val isTab = Dest.entries.any { it.route == current }

    // Mini player: tiến trình truyền đang chạy (ẩn khi không có truyền, và ẩn ở chính tab Truyền cho đỡ lặp).
    val transferVm: TransferViewModel = appViewModel()
    val transfers by transferVm.transfers.collectAsStateWithLifecycle()
    val active = transfers.firstOrNull { it.state == TransferState.RUNNING }
        ?: transfers.firstOrNull { it.state == TransferState.QUEUED }
    val showMini = isTab && current != Dest.TRANSFER.route && active != null

    val navInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val bottomPad = when {
        !isTab -> navInset
        showMini -> navInset + NAV_BLOCK + MINI_BLOCK
        else -> navInset + NAV_BLOCK
    }
    val hazeState = remember { HazeState() }
    val backdrop = com.wds.storage.ui.common.rememberBackdrop()
    val glass = rememberLiquidGlassState()
    val glassPalette = com.wds.storage.ui.common.rememberGlassPalette()
    val paintBg: androidx.compose.ui.graphics.drawscope.DrawScope.() -> Unit = {
        paintGlassBackground(glassPalette)
    }

    fun go(route: String) {
        nav.navigate(route) {
            popUpTo(nav.graph.findStartDestination().id) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }

    GlassBackground {
        Box(Modifier.fillMaxSize()) {
            // Nội dung chạy xuyên dưới tab bar nổi: không đệm Scaffold, mỗi danh sách tự đệm cuối bằng LocalBottomBarPadding.
            Box(
                Modifier.fillMaxSize().then(if (!GlassConfig.LIQUID_BETA || (android.os.Build.VERSION.SDK_INT >= 33 && GlassConfig.LIVE_BLUR)) Modifier.haze(hazeState) else Modifier)
                    .then(if (GlassConfig.LIVE_BLUR) Modifier.backdropSource(backdrop) else Modifier)
                    .then(if (GlassConfig.LIQUID_BETA) Modifier.liquidGlassSource(glass, paintBg) else Modifier),
            ) {
                CompositionLocalProvider(LocalBottomBarPadding provides bottomPad) {
                    NavHost(nav, startDestination = Dest.DEVICES.route) {
                        composable(Dest.DEVICES.route) {
                            DevicesScreen(
                                onPair = { nav.navigate("pair") },
                                onFiles = { go(Dest.FILES.route) },
                                onTransfer = { go(Dest.TRANSFER.route) },
                                onSettings = { go(Dest.SETTINGS.route) },
                                onChat = { nav.navigate("chat/$it") { launchSingleTop = true } },
                            )
                        }
                        composable(
                            "chat/{deviceId}",
                            arguments = listOf(navArgument("deviceId") { type = NavType.StringType }),
                        ) { e ->
                            ChatScreen(e.arguments?.getString("deviceId").orEmpty(), onBack = { nav.popBackStack() })
                        }
                        composable("pair") { PairScreen(onBack = { nav.popBackStack() }) }
                        composable(Dest.FILES.route) { FilesScreen() }
                        composable(Dest.TRANSFER.route) { TransferScreen() }
                        composable(Dest.SETTINGS.route) {
                            SettingsScreen(
                                onOpenData = { nav.navigate("data") },
                                onOpenRemoteHost = { nav.navigate("remote-host") },
                            )
                        }
                        composable("remote-host") { RemoteHostScreen(onBack = { nav.popBackStack() }) }
                        composable("data") { DataScreen(onBack = { nav.popBackStack() }) }
                    }
                }
            }
            androidx.compose.animation.AnimatedVisibility(
                visible = isTab && !(current == Dest.FILES.route && com.wds.storage.ui.files.FilesChrome.hidden),
                modifier = Modifier.align(Alignment.BottomCenter),
                enter = if (com.wds.storage.ui.theme.DisplayPrefs.reduceMotion) androidx.compose.animation.fadeIn()
                    else androidx.compose.animation.slideInVertically { it } + androidx.compose.animation.fadeIn(),
                exit = androidx.compose.animation.slideOutVertically { it } + androidx.compose.animation.fadeOut(),
            ) {
                CompositionLocalProvider(LocalHazeState provides hazeState, LocalBackdrop provides backdrop, LocalGlassState provides glass) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (showMini && active != null) {
                            val total = active.totalBytes
                            val pct = if (total > 0) (active.transferredBytes * 100 / total).toInt().coerceIn(0, 100) else 0
                            GlassMiniPlayer(
                                title = active.displayName,
                                subtitle = "$pct% · ${formatSpeed(active.speedBps)}",
                                progress = if (total > 0) (active.transferredBytes.toFloat() / total).coerceIn(0f, 1f) else 0f,
                                onPause = { transferVm.pause(active.id) },
                                onClick = { go(Dest.TRANSFER.route) },
                            )
                        }
                        GlassNavBar(
                            items = items,
                            selectedRoute = current,
                            onSelect = { go(it) },
                            action = GlassNavAction(Icons.Filled.QrCodeScanner, Loc.t(R.string.pair)) { nav.navigate("pair") },
                        )
                    }
                }
            }
        }
    }
}
