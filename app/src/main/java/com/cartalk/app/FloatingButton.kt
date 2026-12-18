package com.cartalk.app

import android.annotation.SuppressLint
import android.app.ActivityOptions
import android.app.PendingIntent
import android.content.Context
import android.graphics.PixelFormat
import android.os.Build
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
 * Tap it to answer, drag it anywhere, or tap the x to hide it. It hides itself after two minutes.
 */
object FloatingButton {
    private const val VISIBLE_MS = 2 * 60_000L

    private var view: View? = null
    private var params: WindowManager.LayoutParams? = null
    private var msgId = -1
    private var conversationKey: String? = null
    private val main = Handler(Looper.getMainLooper())
    private val autoHide = Runnable { hide() }

    fun canShow(ctx: Context) = Settings.canDrawOverlays(ctx)

    fun show(ctx: Context, id: Int, m: IncomingMessage) {
        val app = ctx.applicationContext
        if (!canShow(app)) return
        main.post {
            if (ReplyActivity.visible) return@post
            msgId = id
            conversationKey = m.conversationKey
            val v = view ?: create(app) ?: return@post
            v.findViewById<TextView>(R.id.bubbleLabel).text = m.sender
            v.findViewById<View>(R.id.bubble).contentDescription = "Reply to ${m.sender} by voice"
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

    /** Opens the reply panel. The bubble must still be on screen at this moment: that is what allows the start. */
    private fun openReply(app: Context) {
        val pi = PendingIntent.getActivity(
            app, 7, ReplyActivity.intent(app, msgId, conversationKey),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val options = if (Build.VERSION.SDK_INT >= 34) {
            ActivityOptions.makeBasic()
                .setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
                .toBundle()
        } else null
        try {
            pi.send(app, 0, null, null, null, null, options)
        } catch (e: PendingIntent.CanceledException) {
            app.startActivity(ReplyActivity.intent(app, msgId, conversationKey))
        }
        hide()
    }

    private fun screenSize(wm: WindowManager): Pair<Int, Int> =
        if (Build.VERSION.SDK_INT >= 30) {
            val b = wm.currentWindowMetrics.bounds
            b.width() to b.height()
        } else {
            @Suppress("DEPRECATION")
            val d = android.util.DisplayMetrics().also { wm.defaultDisplay.getRealMetrics(it) }
            d.widthPixels to d.heightPixels
        }

    @SuppressLint("ClickableViewAccessibility", "InflateParams")
    private fun create(app: Context): View? {
        val wm = app.getSystemService(WindowManager::class.java)
        val themed = ContextThemeWrapper(app, R.style.Theme_CarTalk)
        val v = LayoutInflater.from(themed).inflate(R.layout.overlay_button, null)
        v.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        val (sw, sh) = screenSize(wm)
        val maxX = (sw - v.measuredWidth).coerceAtLeast(0)
        val maxY = (sh - v.measuredHeight).coerceAtLeast(0)
        val (fx, fy) = Prefs.bubblePos(app)
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = (fx.coerceIn(0f, 1f) * maxX).toInt()
            y = (fy.coerceIn(0f, 1f) * maxY).toInt()
        }

        v.findViewById<View>(R.id.bubbleClose).setOnClickListener { hide() }
        val bubble = v.findViewById<View>(R.id.bubble)
        // TalkBack and keyboard users: a plain click also opens the panel.
        bubble.setOnClickListener { openReply(app) }
        bubble.setOnTouchListener(object : View.OnTouchListener {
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
                        if (abs(dx) > 20 || abs(dy) > 20) moved = true
                        if (moved) {
                            val (w, h) = screenSize(wm)
                            lp.x = (startX + dx.toInt()).coerceIn(0, (w - v.width).coerceAtLeast(0))
                            lp.y = (startY + dy.toInt()).coerceIn(0, (h - v.height).coerceAtLeast(0))
                            wm.updateViewLayout(v, lp)
                        }
                    }
                    MotionEvent.ACTION_UP -> {
                        view.alpha = 1f
                        if (moved) {
                            val (w, h) = screenSize(wm)
                            val mx = (w - v.width).coerceAtLeast(1)
                            val my = (h - v.height).coerceAtLeast(1)
                            Prefs.setBubblePos(app, lp.x.toFloat() / mx, lp.y.toFloat() / my)
                        } else {
                            view.performClick()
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
