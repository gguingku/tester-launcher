package com.jace.testerlauncher

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.LinearLayout
import android.widget.TextView

/**
 * 접근성 서비스: 다른 앱 화면을 대신 눌러 주고, 누를 위치를 기록한다.
 * 화면 내용은 읽지 않는다 (canRetrieveWindowContent = false).
 */
class TapService : AccessibilityService() {
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var wm: WindowManager

    // 기록 상태
    private var recPkg: String? = null
    private val recTaps = ArrayList<Store.Tap>()
    private var lastTime = 0L
    private var capture: View? = null
    private var captureLp: WindowManager.LayoutParams? = null
    private var bar: View? = null
    private var barText: TextView? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        wm = getSystemService(WindowManager::class.java)
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    override fun onUnbind(intent: Intent?): Boolean {
        cancelRecording()
        instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        removeViews()
        instance = null
        super.onDestroy()
    }

    /** 화면 좌표(px)를 한 번 누른다 */
    fun tap(x: Float, y: Float, done: (() -> Unit)? = null) {
        val path = Path().apply { moveTo(x, y) }
        val g = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 60))
            .build()
        val ok = dispatchGesture(g, object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) { done?.invoke() }
            override fun onCancelled(gestureDescription: GestureDescription?) { done?.invoke() }
        }, null)
        if (!ok) done?.invoke()
    }

    // ---------- 기록 ----------

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    fun startRecording(pkg: String, label: String) {
        removeViews()
        recPkg = pkg
        recTaps.clear()
        lastTime = SystemClock.uptimeMillis()

        val cap = View(this).apply {
            setBackgroundColor(Color.argb(28, 26, 115, 232))
            setOnTouchListener { _, e ->
                if (e.actionMasked == MotionEvent.ACTION_UP) onRecordTap(e.rawX, e.rawY)
                true
            }
        }
        val clp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        )
        if (Build.VERSION.SDK_INT >= 28) {
            clp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }

        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(10), dp(10), dp(8))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#F0202124"))
                cornerRadius = dp(16).toFloat()
            }
        }
        val t = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 13f
        }
        box.addView(t)
        val btns = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
        }
        btns.addView(barButton("되돌리기") { undoLast() })
        btns.addView(barButton("취소") { cancelRecording(); backToApp(null, 0) })
        btns.addView(barButton("완료") { finishRecording() })
        box.addView(btns)
        val blp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = dp(36)
        }

        try {
            wm.addView(cap, clp)
            capture = cap
            captureLp = clp
            wm.addView(box, blp)
            bar = box
            barText = t
        } catch (_: Exception) {
            removeViews()
            return
        }
        recLabel = label
        updateBar()
    }

    private var recLabel = ""

    private fun barButton(text: String, onClick: () -> Unit) = TextView(this).apply {
        this.text = text
        setTextColor(Color.parseColor("#8AB4F8"))
        textSize = 14f
        setPadding(dp(14), dp(8), dp(6), dp(4))
        setOnClickListener { onClick() }
    }

    private fun updateBar() {
        val elapsed = (SystemClock.uptimeMillis() - lastTime) / 1000
        barText?.text = "● 기록 중 · $recLabel\n" +
            (if (recTaps.isEmpty()) "시작 화면이 뜨면 눌러야 할 곳을 차례로 누르세요"
            else "${recTaps.size}번 눌렀어요 · 마지막 후 ${elapsed}초")
        if (capture != null) {
            handler.removeCallbacks(barTick)
            handler.postDelayed(barTick, 1000)
        }
    }

    private val barTick = Runnable { updateBar() }

    private fun onRecordTap(x: Float, y: Float) {
        val now = SystemClock.uptimeMillis()
        val (sw, sh) = screenSize(this)
        recTaps.add(Store.Tap(x / sw, y / sh, now - lastTime))
        lastTime = now
        updateBar()
        // 누른 것을 실제 앱에도 전달: 기록 창을 잠깐 통과시키고 대신 누른다
        val c = capture ?: return
        val lp = captureLp ?: return
        lp.flags = lp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        try { wm.updateViewLayout(c, lp) } catch (_: Exception) {}
        tap(x, y) {
            handler.postDelayed({
                val c2 = capture ?: return@postDelayed
                lp.flags = lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
                try { wm.updateViewLayout(c2, lp) } catch (_: Exception) {}
            }, 150)
        }
    }

    private fun undoLast() {
        if (recTaps.isNotEmpty()) recTaps.removeAt(recTaps.size - 1)
        updateBar()
    }

    private fun finishRecording() {
        val pkg = recPkg ?: return
        val store = Store(this)
        store.setTaps(pkg, ArrayList(recTaps))
        store.setTapsOn(pkg, recTaps.isNotEmpty())
        val n = recTaps.size
        removeViews()
        recPkg = null
        backToApp(pkg, n)
    }

    private fun cancelRecording() {
        removeViews()
        recPkg = null
    }

    private fun backToApp(pkg: String?, count: Int) {
        try {
            val i = Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            if (pkg != null) {
                i.putExtra(MainActivity.EXTRA_RECORDED_PKG, pkg)
                i.putExtra(MainActivity.EXTRA_RECORDED_COUNT, count)
            }
            startActivity(i)
        } catch (_: Exception) {
        }
    }

    private fun removeViews() {
        handler.removeCallbacks(barTick)
        capture?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        bar?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        capture = null
        captureLp = null
        bar = null
        barText = null
    }

    companion object {
        @Volatile
        var instance: TapService? = null

        /** 실제 화면 크기(px) */
        fun screenSize(ctx: Context): Pair<Float, Float> {
            val wm = ctx.getSystemService(WindowManager::class.java)
            return if (Build.VERSION.SDK_INT >= 30) {
                val b = wm.maximumWindowMetrics.bounds
                Pair(b.width().toFloat(), b.height().toFloat())
            } else {
                val m = DisplayMetrics()
                @Suppress("DEPRECATION")
                wm.defaultDisplay.getRealMetrics(m)
                Pair(m.widthPixels.toFloat(), m.heightPixels.toFloat())
            }
        }
    }
}
