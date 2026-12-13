package io.github.yeetingwaterbottle.stylo2.haptics

import android.app.Service
import android.content.Intent
import android.os.Binder
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.util.Log

class PenFeedbackService : Service() {
    companion object {
        const val NOTEBOOK = "click.erikaalk.notegoose"
    }

    private val main = Handler.createAsync(Looper.getMainLooper())
    private var active: Session? = null

    override fun onBind(intent: Intent): IBinder = Session().also { active = it }

    override fun onUnbind(intent: Intent): Boolean {
        active = null
        Haptics.finishWriting(this)
        return false
    }

    override fun onDestroy() {
        active = null
        Haptics.finishWriting(this)
        super.onDestroy()
    }

    private inner class Session : IPenFeedback.Stub() {
        @Volatile private var caller = -1

        private fun verifyCaller() {
            val uid = Binder.getCallingUid()
            if (uid == caller) return
            enforceCallingPermission("$packageName.PEN_FEEDBACK", NOTEBOOK)
            check(packageManager.getPackagesForUid(uid)?.singleOrNull() == NOTEBOOK)
            caller = uid
        }

        private fun availability(texture: Int): Int {
            val context = this@PenFeedbackService
            val access = PenHapticsService.access(context)
            if (access != IPenFeedback.READY) return access
            return Haptics.client(context).status(texture)
        }

        override fun status(texture: Int): Int {
            verifyCaller()
            require(texture in IPenFeedback.STOP..IPenFeedback.MARKER)
            return availability(texture)
        }

        override fun prepare(texture: Int): Int {
            val state = status(texture)
            val client = Haptics.client(this@PenFeedbackService)
            val device = client.approval(texture)
            main.post {
                if (active !== this@Session) return@post
                val context = this@PenFeedbackService
                if (texture == IPenFeedback.STOP) {
                    Haptics.finishWriting(context)
                } else if (state == IPenFeedback.READY && device != null && client.approval(texture) === device &&
                    PenHapticsService.access(context) == IPenFeedback.READY) {
                    Haptics.prepare(context, texture)
                }
            }
            return state
        }

        override fun contact(texture: Int) {
            val arrived = SystemClock.elapsedRealtimeNanos()
            verifyCaller()
            require(texture in IPenFeedback.STOP..IPenFeedback.MARKER)
            val context = this@PenFeedbackService
            if (texture == IPenFeedback.STOP) {
                main.post { if (active === this@Session) Haptics.lift(context) }
                return
            }
            // 选笔时已核对设备。只有新连接、系统开关变化或临时切换笔型才需重新查询。
            val client = Haptics.client(context)
            val prepared = client.approval(texture)
            val device = prepared ?: if (availability(texture) == IPenFeedback.READY) client.approval(texture) else null
            main.post {
                if (active !== this@Session) return@post
                if (device != null && client.approval(texture) === device &&
                    PenHapticsService.access(context) == IPenFeedback.READY) {
                    Haptics.contact(context, texture)
                    val micros = (SystemClock.elapsedRealtimeNanos() - arrived) / 1000
                    Log.d("Stylo2Haptics", "prepared=${prepared != null} dispatchUs=$micros")
                } else {
                    Haptics.finishWriting(context)
                }
            }
        }
    }
}
