package com.cartalk.app

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import kotlin.math.abs

/**
 * A big round mic button that floats over Google Maps (or any app) after a message is read.
 * Tap it to answer, drag it anywhere, or tap the small x to hide it. It hides itself after a while.
 */
object FloatingButton {
    private const val VISIBLE_MS = 2 * 60_000L

    private var view: View? = null
    private var params: WindowManager.LayoutParams? = null
    private var msgId = -1
    private val main = Handler(Looper.getMainLooper())
    private val autoHide = Runnable { hide() }

    fun canShow(ctx: Context) = Settings.canDrawOverlays(ctx)

    fun show(ctx: Context, id: Int, sender: String) {
        val app = ctx.applicationContext
        if (!canShow(app)) return
        main.post {
            msgId = id
            val v = view ?: create(app) ?: return@post
            v.findViewById<TextView>(R.id.bubbleLabel).text = "Reply to $sender"
            main.removeCallbacks(autoHide)
            main.postDelayed(autoHide, VISIBLE_MS)
        }
    }

    fun hide() {
        main.post {
            main.removeCallbacks(autoHide)
            val v = view ?: return@post
            try {
                v.context.getSystemService(WindowManager::class.java).removeView(v)
            } catch (_: IllegalArgumentException) {
            }
            view = null
        }
    }

    @SuppressLint("ClickableViewAccessibility", "InflateParams")
    private fun create(app: Context): View? {
        val wm = app.getSystemService(WindowManager::class.java)
        val themed = ContextThemeWrapper(app, R.style.Theme_CarTalk)
        val v = LayoutInflater.from(themed).inflate(R.layout.overlay_button, null)
        val (x, y) = Prefs.bubblePos(app)
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            this.x = x
            this.y = y
        }

        v.findViewById<View>(R.id.bubbleClose).setOnClickListener { hide() }
        v.findViewById<View>(R.id.bubble).setOnTouchListener(object : View.OnTouchListener {
            var startX = 0; var startY = 0; var touchX = 0f; var touchY = 0f; var moved = false
            override fun onTouch(view: View, e: MotionEvent): Boolean {
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        startX = lp.x; startY = lp.y; touchX = e.rawX; touchY = e.rawY; moved = false
                        view.alpha = 0.7f
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = e.rawX - touchX
                        val dy = e.rawY - touchY
                        if (abs(dx) > 15 || abs(dy) > 15) moved = true
                        if (moved) {
                            lp.x = startX + dx.toInt()
                            lp.y = startY + dy.toInt()
                            wm.updateViewLayout(v, lp)
                        }
                    }
                    MotionEvent.ACTION_UP -> {
                        view.alpha = 1f
                        if (moved) {
                            Prefs.setBubblePos(app, lp.x, lp.y)
                        } else {
                            hide()
                            app.startActivity(ReplyActivity.intent(app, msgId))
                        }
                    }
                    MotionEvent.ACTION_CANCEL -> view.alpha = 1f
                }
                return true
            }
        })

        return try {
            wm.addView(v, lp)
            view = v
            params = lp
            v
        } catch (e: Exception) {
            null
        }
    }
}
