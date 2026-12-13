package io.github.yeetingwaterbottle.stylo2.haptics

import android.bluetooth.BluetoothProfile
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import android.os.Parcel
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

    @Volatile private var sdk: ISdkAidlInterface? = null
    private var bound = false
    private val conn = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            val desc = binder.interfaceDescriptor
            if (desc != ISdkAidlInterface.DESCRIPTOR) {
                sdk = null
                state.value = Connection(State.CONNECTED_WRONG_IFACE, SdkError.WrongInterface(desc))
                return
            }
            sdk = ISdkAidlInterface.Stub.asInterface(binder)
            state.value = Connection(State.CONNECTED_SDK)
        }

        override fun onServiceDisconnected(name: ComponentName) {
            sdk = null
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
        appContext.unbindService(conn)
        bound = false
        sdk = null
        state.value = Connection(State.DISCONNECTED)
    }

    fun status(texture: Int): Int {
        if (state.value.error is SdkError.PermissionDenied) return IPenFeedback.PERMISSION_MISSING
        val api = sdk ?: return IPenFeedback.SERVICE_OFF
        return when {
            !api.asBinder().isBinderAlive -> IPenFeedback.SERVICE_OFF
            api.pencilConnectState != BluetoothProfile.STATE_CONNECTED -> IPenFeedback.DISCONNECTED
            IpeFeature.FEEDBACK_VIBRATION !in api.supportFeatures -> IPenFeedback.UNSUPPORTED
            !api.vibrationSwitchState -> IPenFeedback.DISABLED
            texture == IPenFeedback.MARKER && !api.supportsMarker() -> IPenFeedback.UNSUPPORTED
            else -> IPenFeedback.READY
        }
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
