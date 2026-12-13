package io.github.yeetingwaterbottle.stylo2.haptics

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import click.erikaalk.coloroskit.CoText
import click.erikaalk.coloroskit.CoTheme
import click.erikaalk.coloroskit.coClearFocusOnTap
import click.erikaalk.coloroskit.components.*
import click.erikaalk.coloroskit.tokens.CoTokens
import com.oplus.ocs.ipemanager.sdk.Vibration

private val presets = linkedMapOf(Vibration.PENCIL to "铅笔", Vibration.ERASER to "橡皮",
    Vibration.BALLPEN to "圆珠笔", Vibration.PEN to "钢笔")

internal fun StylusVibrationClient.Connection.description(): String = when (state) {
    StylusVibrationClient.State.DISCONNECTED -> "未连接"
    StylusVibrationClient.State.CONNECTING -> "正在连接"
    StylusVibrationClient.State.CONNECTED_SDK -> "已连接"
    StylusVibrationClient.State.CONNECTED_WRONG_IFACE -> "系统手写笔服务版本不兼容"
    StylusVibrationClient.State.ERROR -> when (error) {
        StylusVibrationClient.SdkError.PermissionDenied -> "系统未授予手写笔服务权限"
        else -> "系统手写笔服务不可用"
    }
}

class MainActivity : ComponentActivity() {
    private val client by lazy { Haptics.client(this) }
    private val prefs by lazy { Prefs(this) }
    private var enabled by mutableStateOf(false)
    private var allowed by mutableStateOf(emptySet<String>())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        Haptics.bind(this)
        setContent { CoTheme { SettingsPage() } }
    }

    override fun onResume() {
        super.onResume()
        val manager = getSystemService(AccessibilityManager::class.java)
        enabled = manager.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
            .any { it.resolveInfo.serviceInfo.name == PenHapticsService::class.java.name &&
                it.resolveInfo.serviceInfo.packageName == packageName }
        allowed = prefs.whitelist
    }

    @Composable
    private fun SettingsPage() {
        val connection by client.connection.collectAsState()
        val running by Haptics.feedbackActive.collectAsState()
        var auto by remember { mutableStateOf(prefs.autoMode) }
        var preset by remember { mutableStateOf(prefs.preset) }
        val connected = connection.state == StylusVibrationClient.State.CONNECTED_SDK
        val pending = connection.state == StylusVibrationClient.State.CONNECTING
        val notebook = PenFeedbackService.NOTEBOOK
        LaunchedEffect(connection) {
            if (connected && !prefs.autoMode) prefs.preset?.let(client::setVibrationType)
        }
        Paper("手写笔震感") {
            item {
                CoCardGroup {
                    item("手写笔服务", summary = connection.description())
                    item("自动模式", summary = "仅在允许的应用内启用震感", trailing = CoTrailing.Switch(auto) { on ->
                        Haptics.finishWriting(this@MainActivity)
                        Haptics.setRunning(this@MainActivity, false)
                        prefs.autoMode = on
                        auto = on
                        if (on) PenHapticsService.reevaluate()
                    })
                    if (!auto) item("手动开启震感", enabled = connected && preset != null,
                        trailing = CoTrailing.Switch(running) { Haptics.setRunning(this@MainActivity, it) })
                }
            }
            if (auto) item {
                CoCardGroup {
                    item("前台检测", summary = if (enabled) "已开启" else "在无障碍设置中开启 Stylo2 Haptics",
                        trailing = CoTrailing.Arrow, onClick = { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) })
                    item("墨鹅笔记", summary = "随笔刷切换震感，抬笔时停止",
                        trailing = CoTrailing.Switch(notebook in allowed) { on ->
                            prefs.toggle(notebook, on)
                            allowed = prefs.whitelist
                            PenHapticsService.reevaluate()
                        })
                    item("允许震感的应用", trailing = CoTrailing.Status("${allowed.size} 个"),
                        onClick = { startActivity(Intent(this@MainActivity, AppPickerActivity::class.java)) })
                }
            }
            item {
                CoCardRow(CoCardPosition.Full) {
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        CoText(if (auto) "其他应用的震感" else "书写震感")
                        if (preset == null) CoText("请选择书写震感", style = CoTokens.Type.bodyS)
                        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            for ((value, label) in presets) {
                                CoChip(label, value == preset, {
                                    val restart = running && !auto
                                    if (restart) Haptics.setRunning(this@MainActivity, false)
                                    prefs.choosePreset(value)
                                    preset = value
                                    client.setVibrationType(value)
                                    if (restart) Haptics.setRunning(this@MainActivity, true)
                                    if (auto) PenHapticsService.reevaluate()
                                }, large = false)
                            }
                        }
                    }
                }
            }
            item {
                val disconnect = connected || connection.state == StylusVibrationClient.State.CONNECTED_WRONG_IFACE
                CoButton(if (disconnect) "断开手写笔服务" else "连接手写笔服务", {
                    if (disconnect) {
                        client.unbind()
                        Haptics.onDisconnected()
                    } else Haptics.bind(this@MainActivity)
                }, Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    type = if (disconnect) CoButtonType.Secondary else CoButtonType.Primary,
                    enabled = !pending, loading = pending)
            }
        }
    }
}

@Composable
internal fun Paper(title: String, back: (() -> Unit)? = null, content: LazyListScope.() -> Unit) {
    val state = rememberLazyListState()
    val top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    Box(Modifier.fillMaxSize().background(CoTokens.Color.bgGrouped.current).coClearFocusOnTap()) {
        LazyColumn(Modifier.widthIn(max = 740.dp).fillMaxSize().align(Alignment.TopCenter).imePadding(), state,
            contentPadding = PaddingValues(top = top + CoTokens.TopBar.largeTitleHeight + 16.dp, bottom = bottom + 32.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp), content = content)
        CoTopBar(title, Modifier.widthIn(max = 740.dp).align(Alignment.TopCenter),
            navigation = back?.let { CoBarAction("返回", it, icon = { color -> CoBackIcon(color) }) },
            scrolledPx = { if (state.firstVisibleItemIndex > 0) 1000f else state.firstVisibleItemScrollOffset.toFloat() },
            largeTitle = true, snap = state)
    }
}
