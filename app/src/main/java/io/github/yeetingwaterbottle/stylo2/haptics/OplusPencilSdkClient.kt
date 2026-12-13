package io.github.yeetingwaterbottle.stylo2.haptics

import android.bluetooth.BluetoothProfile
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Parcel
import com.oplus.ipemanager.sdk.ISDKAidlCallback
import com.oplus.ipemanager.sdk.ISdkAidlInterface
import com.oplus.ipemanager.sdk.IpeFeature
import com.oplus.ocs.ipemanager.sdk.Vibration
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

class StylusVibrationClient(private val appContext: Context) {
    enum class State { DISCONNECTED, CONNECTING, CONNECTED_SDK, CONNECTED_WRONG_IFACE, ERROR }

    sealed class SdkError {
        object PermissionDenied : SdkError()
        object ServiceUnavailable : SdkError()
        data class WrongInterface(val found: String?) : SdkError()
    }

    data class Connection(val state: State, val error: SdkError? = null)
    private val state = MutableStateFlow(Connection(State.DISCONNECTED))
    val connection = state.asStateFlow()

    private val main = Handler.createAsync(Looper.getMainLooper())
    @Volatile private var link: PencilLink? = null
    private val sdk get() = link?.api

    // 每次重新配对或改变系统开关都会替换对象，过期查询只能写回旧对象。
    internal class Capabilities {
        @Volatile var writing = false
        @Volatile var marker = false

        fun supports(texture: Int): Boolean =
            writing && (texture != IPenFeedback.MARKER || marker)
    }

    private inner class PencilLink(val api: ISdkAidlInterface) : ISDKAidlCallback.Stub() {
        @Volatile var pen = Capabilities()
            private set

        private fun invalidate(available: Boolean) {
            val replacement = Capabilities()
            pen = replacement
            main.post {
                if (link === this@PencilLink && pen === replacement) Haptics.penChanged(appContext, available)
            }
        }

        override fun onConnectionChanged(state: Int) = invalidate(state == BluetoothProfile.STATE_CONNECTED)
        override fun onVibrationSwitchStateChange(on: Boolean) = invalidate(on)
        override fun onFunctionFeedbackStateChange(on: Boolean) = Unit
        override fun onDemoModeEnableChange(on: Boolean) = Unit
    }

    internal fun approval(texture: Int): Capabilities? {
        val current = link ?: return null
        return current.pen.takeIf { it.supports(texture) && current.api.asBinder().isBinderAlive }
    }

    private var bound = false
    private val conn = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            val desc = binder.interfaceDescriptor
            if (desc != ISdkAidlInterface.DESCRIPTOR) {
                link = null
                state.value = Connection(State.CONNECTED_WRONG_IFACE, SdkError.WrongInterface(desc))
                return
            }
            val current = PencilLink(ISdkAidlInterface.Stub.asInterface(binder))
            link = current
            current.api.setISdkAidlCallback(current)
            state.value = Connection(State.CONNECTED_SDK)
        }

        override fun onServiceDisconnected(name: ComponentName) {
            link = null
            state.value = Connection(State.DISCONNECTED)
        }

        override fun onBindingDied(name: ComponentName) {
            onServiceDisconnected(name)
            unbind()
            bind()
        }

        override fun onNullBinding(name: ComponentName) {
            unbind()
            state.value = Connection(State.ERROR, SdkError.ServiceUnavailable)
        }
    }

    fun bind() {
        if (bound) return
        if (appContext.checkSelfPermission("com.oplus.permission.safe.IOT") != PackageManager.PERMISSION_GRANTED) {
            state.value = Connection(State.ERROR, SdkError.PermissionDenied)
            return
        }
        state.value = Connection(State.CONNECTING)
        val intent = Intent("com.oplus.ipemanager.ACTION.PENCIL_SDK").setPackage("com.oplus.ipemanager")
        bound = appContext.bindService(intent, conn, Context.BIND_AUTO_CREATE)
        if (!bound) {
            appContext.unbindService(conn)
            state.value = Connection(State.ERROR, SdkError.ServiceUnavailable)
        }
    }

    fun unbind() {
        if (!bound) return
        if (Haptics.isRunning) stopVibration()
        link?.let { if (it.api.asBinder().isBinderAlive) it.api.unsetISdkAidlCallback(it) }
        appContext.unbindService(conn)
        bound = false
        link = null
        state.value = Connection(State.DISCONNECTED)
    }

    fun status(texture: Int): Int {
        if (state.value.error is SdkError.PermissionDenied) return IPenFeedback.PERMISSION_MISSING
        val current = link ?: return IPenFeedback.SERVICE_OFF
        val device = current.pen
        val api = current.api
        val state = when {
            !api.asBinder().isBinderAlive -> IPenFeedback.SERVICE_OFF
            api.pencilConnectState != BluetoothProfile.STATE_CONNECTED -> IPenFeedback.DISCONNECTED
            IpeFeature.FEEDBACK_VIBRATION !in api.supportFeatures -> IPenFeedback.UNSUPPORTED
            !api.vibrationSwitchState -> IPenFeedback.DISABLED
            else -> IPenFeedback.READY
        }
        device.writing = state == IPenFeedback.READY
        if (!device.writing) device.marker = false
        if (state != IPenFeedback.READY) return state
        if (texture == IPenFeedback.MARKER) {
            device.marker = api.supportsMarker()
            if (!device.marker) return IPenFeedback.UNSUPPORTED
        }
        return if (link === current && current.pen === device) IPenFeedback.READY else IPenFeedback.DISCONNECTED
    }

    // 手写笔服务 SDK 2.1 的 isNewFeatureSupported 位于原有十二个 AIDL 方法之后。
    private fun ISdkAidlInterface.supportsMarker(): Boolean {
        if (suportSdkVersion < 20100) return false
        val query = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            query.writeInterfaceToken(ISdkAidlInterface.DESCRIPTOR)
            query.writeString("marker_pen_vibration")
            if (!asBinder().transact(IBinder.FIRST_CALL_TRANSACTION + 12, query, reply, 0)) return false
            reply.readException()
            return reply.readBoolean()
        } finally {
            reply.recycle()
            query.recycle()
        }
    }

    fun setVibrationType(type: Vibration) {
        require(type != Vibration.FUNCTION_VIBRATION)
        sdk?.setVibrationType(type.ordinal)
    }

    fun setTexture(texture: Int) {
        require(texture in IPenFeedback.PENCIL..IPenFeedback.MARKER)
        checkNotNull(sdk).setVibrationType(texture - IPenFeedback.PENCIL)
    }

    fun startVibration(): Boolean {
        val api = sdk ?: return false
        api.startFeedBackVibration()
        return true
    }

    fun stopVibration(): Boolean {
        val api = sdk ?: return false
        api.stopFeedBackVibration()
        return true
    }
}
