package io.github.yeetingwaterbottle.stylo2.haptics

import android.content.Context
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

// 设置、前台检测和笔记服务共享同一个系统连接。所有震感命令在主线程提交。
object Haptics {

    private const val TAG = "Stylo2Haptics"

    @Volatile
    private var client: StylusVibrationClient? = null

    private val active = MutableStateFlow(false)
    val feedbackActive = active.asStateFlow()
    private var running: Boolean
        get() = active.value
        set(value) { active.value = value }
    private var writing = false
    private var prepared = IPenFeedback.STOP
    private var restorePreset = false
    private var stopOnReconnect = false

    fun client(context: Context): StylusVibrationClient =
        client ?: synchronized(this) {
            client ?: StylusVibrationClient(context.applicationContext).also { client = it }
        }

    val isRunning: Boolean get() = running

    fun bind(context: Context) = client(context).bind()

    fun onDisconnected() {
        if (writing) stopOnReconnect = true
        running = false
        writing = false
        prepared = IPenFeedback.STOP
    }

    fun penChanged(context: Context, available: Boolean) {
        lift(context)
        // 平板会记住笔型。重连后重新选笔，离开墨鹅时仍需恢复其他应用的预设。
        prepared = IPenFeedback.STOP
        if (available && (running || restorePreset) && PenHapticsService.access(context) != IPenFeedback.READY) {
            applyPreset(context)
        }
    }

    fun applyForeground(context: Context, pkg: String?): Boolean {
        val prefs = Prefs(context)
        if (!prefs.autoMode) return false
        if (pkg == PenFeedbackService.NOTEBOOK && prefs.isWhitelisted(pkg)) {
            return if (writing) false else setRunning(context, false)
        }
        val enable = prefs.preset != null && prefs.isWhitelisted(pkg)
        lift(context)
        // 手写笔断开时，系统会忽略设置笔型的请求。进入允许的应用时重新发送预设。
        if (restorePreset || (enable && !running)) applyPreset(context)
        return setRunning(context, enable)
    }

    fun prepare(context: Context, texture: Int) {
        if (texture == IPenFeedback.STOP) {
            finishWriting(context)
            return
        }
        if (writing || texture == prepared) return
        val client = client(context)
        if (client.connection.value.state != StylusVibrationClient.State.CONNECTED_SDK) return
        if (running) setRunning(context, false)
        client.setTexture(texture)
        prepared = texture
        restorePreset = true
    }

    fun contact(context: Context, texture: Int) {
        val client = client(context)
        if (client.connection.value.state != StylusVibrationClient.State.CONNECTED_SDK) return
        if (writing) lift(context)
        prepare(context, texture)
        writing = setRunning(context, true)
        if (writing) Log.d(TAG, "texture=$texture")
    }

    // 抬笔只关闭反馈，同一支笔下次接触屏幕时可以直接启动。
    fun lift(context: Context) {
        if (!writing) return
        writing = false
        setRunning(context, false)
    }

    fun finishWriting(context: Context) {
        lift(context)
        if (restorePreset) applyPreset(context)
    }

    private fun applyPreset(context: Context) {
        prepared = IPenFeedback.STOP
        Prefs(context).preset?.let(client(context)::setVibrationType)
        restorePreset = false
    }

    fun setRunning(context: Context, on: Boolean): Boolean {
        if (on == running) return false
        val c = client(context)
        val ok = if (on) c.startVibration() else c.stopVibration()
        if (ok) {
            running = on
            Log.d(TAG, "haptics -> ${if (on) "ON" else "OFF"}")
        } else {
            Log.w(TAG, "haptics ${if (on) "start" else "stop"} failed (not connected?)")
        }
        return ok
    }

    fun onConnected(context: Context, foreground: String?) {
        val prefs = Prefs(context)
        if (stopOnReconnect) stopOnReconnect = !client(context).stopVibration()
        if (!prefs.autoMode) {
            applyPreset(context)
            return
        }
        lift(context)
        setRunning(context, false)
        restorePreset = true
        applyForeground(context, foreground)
    }
}
