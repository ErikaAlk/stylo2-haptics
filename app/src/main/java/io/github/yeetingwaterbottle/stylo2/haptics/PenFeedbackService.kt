package io.github.yeetingwaterbottle.stylo2.haptics

import android.app.Service
import android.content.Intent
import android.os.Binder
import android.os.Handler
import android.os.IBinder
import android.os.Looper

class PenFeedbackService : Service() {
    companion object {
        const val NOTEBOOK = "click.erikaalk.notegoose"
    }

    private val main = Handler(Looper.getMainLooper())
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
        private fun verifyCaller() {
            enforceCallingPermission("$packageName.PEN_FEEDBACK", NOTEBOOK)
            check(packageManager.getPackagesForUid(Binder.getCallingUid())?.singleOrNull() == NOTEBOOK)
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
            main.post {
                if (active !== this@Session) return@post
                val context = this@PenFeedbackService
                if (state == IPenFeedback.READY && PenHapticsService.access(context) == IPenFeedback.READY) {
                    Haptics.prepare(context, texture)
                } else if (texture == IPenFeedback.STOP) {
                    Haptics.finishWriting(context)
                }
            }
            return state
        }

        override fun contact(texture: Int) {
            verifyCaller()
            require(texture in IPenFeedback.STOP..IPenFeedback.MARKER)
            // 在 Binder 线程查询设备，再在主线程复核前台与绑定，按落笔顺序执行。
            val start = texture != IPenFeedback.STOP && availability(texture) == IPenFeedback.READY
            main.post {
                if (active !== this@Session) return@post
                val context = this@PenFeedbackService
                if (start && PenHapticsService.access(context) == IPenFeedback.READY) {
                    Haptics.contact(context, texture)
                } else if (texture == IPenFeedback.STOP) {
                    Haptics.lift(context)
                } else {
                    Haptics.finishWriting(context)
                }
            }
        }
    }
}
