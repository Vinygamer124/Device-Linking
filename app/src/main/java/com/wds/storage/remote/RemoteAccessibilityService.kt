package com.wds.storage.remote

import com.wds.storage.R
import com.wds.storage.Loc
import android.accessibilityservice.AccessibilityService
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import androidx.core.app.NotificationCompat
import com.wds.storage.WdsApplication
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/**
 * Dịch lệnh từ máy điều khiển thành thao tác thật trên máy này. Người dùng phải tự bật trong
 * Cài đặt → Trợ năng (Android không cho app tự bật). Dùng cho: cử chỉ chạm đa ngón ([TouchInjector]), phím điều hướng
 * toàn cục, điền chữ vào ô đang nhập, và (chỉ khi chủ máy bật chế độ khung dây) đọc chữ + vị trí các phần tử để gửi
 * cho thiết bị được phép ([snapshotTree]); ô mật khẩu luôn bị che. Không lưu nhật ký nội dung.
 */
class RemoteAccessibilityService : AccessibilityService() {
    private val main = Handler(Looper.getMainLooper())
    private var injector: TouchInjector? = null
    private var overlay: LinearLayout? = null
    private var pulse: ObjectAnimator? = null
    private var overlayJob: Job? = null
    private var collapse: Runnable? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        injector = TouchInjector(this, main)
        instance = this
        _connected.value = true
        // Khi đang chia sẻ màn hình luôn có một cửa sổ nổi: 1x1 trong suốt lúc chưa ai xem (để hệ thống coi app còn "hiển thị"
        // và không bóp CPU/Wi-Fi khi người dùng sang app khác), và thành nhãn đỏ "Đang được xem: <tên>" khi có thiết bị kết nối.
        overlayJob?.cancel()
        overlayJob = CoroutineScope(SupervisorJob() + Dispatchers.Main).launch {
            val host = (application as WdsApplication).container.remoteHost
            var prevWho: String? = null
            combine(host.sharing, host.treeSharing, host.activeController) { sharing, tree, who -> Triple(sharing, tree, who) }
                .collect { (sharing, tree, who) ->
                    if (sharing || tree) renderOverlay(who, sharing) else hideOverlay()
                    // Chế độ khung dây không có dịch vụ ghi màn hình để báo nổi, nên báo ở đây (ghi màn hình thì dịch vụ đó báo).
                    if (tree && !sharing && who != null && who != prevWho) postTreeAlert(who)
                    if (who == null) cancelAlert()
                    prevWho = who
                }
        }
    }

    /**
     * Thẻ nổi góc trên bên phải khi có thiết bị đang xem: chấm đỏ nhấp nháy + dòng "Đang được xem" + tên thiết bị
     * (dòng phụ cho biết xem màn hình hay chỉ xem khung giao diện). Không bắt chạm, nên không chặn thao tác bên dưới.
     * Chưa ai xem: chỉ giữ cửa sổ 1x1 trong suốt (xem [onServiceConnected]).
     */
    private fun renderOverlay(viewer: String?, screenMode: Boolean) {
        try {
            val wm = getSystemService(WINDOW_SERVICE) as WindowManager
            val d = resources.displayMetrics.density
            fun dp(v: Float) = (v * d).toInt()
            val root = overlay ?: LinearLayout(this)
            pulse?.cancel()
            pulse = null
            collapse?.let { main.removeCallbacks(it) }
            collapse = null
            root.removeAllViews()
            if (viewer == null) {
                root.background = null
                root.setPadding(0, 0, 0, 0)
            } else {
                root.orientation = LinearLayout.HORIZONTAL
                root.gravity = Gravity.CENTER_VERTICAL
                root.setPadding(dp(10f), dp(6f), dp(14f), dp(6f))
                root.background = GradientDrawable().apply {
                    cornerRadius = dp(18f).toFloat()
                    setColor(0xE6141418.toInt())
                    setStroke(dp(1f), 0x66FF5252)
                }
                val dot = View(this).apply {
                    background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xFFFF4D4D.toInt()) }
                }
                root.addView(dot, LinearLayout.LayoutParams(dp(9f), dp(9f)).apply { marginEnd = dp(9f) })
                pulse = ObjectAnimator.ofFloat(dot, View.ALPHA, 1f, 0.25f).apply {
                    duration = 900
                    repeatMode = ValueAnimator.REVERSE
                    repeatCount = ValueAnimator.INFINITE
                    start()
                }
                val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                col.addView(TextView(this).apply {
                    text = if (screenMode) Loc.t(R.string.your_screen_is_being_viewed) else Loc.t(R.string.your_ui_wireframe_is_being_viewed)
                    setTextColor(0xB3FFFFFF.toInt())
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                    isSingleLine = true
                })
                col.addView(TextView(this).apply {
                    text = viewer
                    setTextColor(Color.WHITE)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    typeface = Typeface.DEFAULT_BOLD
                    isSingleLine = true
                    ellipsize = TextUtils.TruncateAt.END
                    maxWidth = dp(170f)
                })
                root.addView(col, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            }
            val size = if (viewer == null) 1 else ViewGroup.LayoutParams.WRAP_CONTENT
            val lp = WindowManager.LayoutParams(
                size, size,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT,
            ).apply {
                gravity = Gravity.TOP or Gravity.END
                x = dp(8f)
                y = if (viewer == null) 0 else dp(30f)
            }
            if (overlay == null) {
                wm.addView(root, lp)
                overlay = root
            } else {
                wm.updateViewLayout(root, lp)
            }
            if (viewer != null) {
                collapse = Runnable { collapseOverlay() }.also { main.postDelayed(it, CARD_MS) }
            }
        } catch (e: Exception) {
            Log.w("RemoteA11y", Loc.t(R.string.couldn_t_update_the_floating_window, e.javaClass.simpleName, e.message))
        }
    }

    /** Sau vài giây, thẻ co lại còn một chấm đỏ nhỏ trên thanh trạng thái: vẫn biết đang bị xem mà không che nội dung. */
    private fun collapseOverlay() {
        val root = overlay ?: return
        val lp = root.layoutParams as? WindowManager.LayoutParams ?: return
        val d = resources.displayMetrics.density
        if (root.childCount < 2) return
        root.removeViewAt(1)
        (root.getChildAt(0).layoutParams as LinearLayout.LayoutParams).marginEnd = 0
        root.background = null
        root.setPadding(0, 0, 0, 0)
        lp.x = (4 * d).toInt()
        lp.y = (4 * d).toInt()
        lp.flags = lp.flags or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        runCatching { (getSystemService(WINDOW_SERVICE) as WindowManager).updateViewLayout(root, lp) }
    }

    private fun postTreeAlert(controller: String) {
        try {
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(
                NotificationChannel(ALERT_CHANNEL_ID, Loc.t(R.string.a_device_is_viewing), NotificationManager.IMPORTANCE_HIGH).apply {
                    description = Loc.t(R.string.shows_a_heads_up_alert_and)
                    enableVibration(true)
                    vibrationPattern = longArrayOf(0, 300, 150, 300)
                    setShowBadge(false)
                }
            )
            val stop = PendingIntent.getService(
                this, 3, Intent(this, ScreenCaptureService::class.java).setAction(Rc.ACTION_STOP_TREE),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            nm.notify(
                ALERT_NOTIFICATION_ID,
                NotificationCompat.Builder(this, ALERT_CHANNEL_ID)
                    .setSmallIcon(android.R.drawable.ic_menu_view)
                    .setContentTitle(Loc.t(R.string.is_viewing_your_screen_s_ui, controller))
                    .setContentText(Loc.t(R.string.not_you_tap_stop_to_disconnect))
                    .setPriority(NotificationCompat.PRIORITY_HIGH)
                    .setCategory(NotificationCompat.CATEGORY_STATUS)
                    .setAutoCancel(true)
                    .setTimeoutAfter(CARD_MS)
                    .addAction(0, Loc.t(R.string.stop), stop)
                    .build(),
            )
        } catch (e: Exception) {
            Log.w("RemoteA11y", Loc.t(R.string.couldn_t_notify_about_the_connected, e.javaClass.simpleName, e.message))
        }
    }

    private fun cancelAlert() {
        runCatching { getSystemService(NotificationManager::class.java).cancel(ALERT_NOTIFICATION_ID) }
    }

    /**
     * Chụp cây giao diện của mọi cửa sổ đang thấy thành JSON gọn (xem [RcTree]); null nếu chưa đọc được.
     * Gọi từ luồng nền (mỗi nút là một lần gọi binder sang app kia). Ô mật khẩu bị che; có giới hạn số ô và số byte.
     */
    fun snapshotTree(): String? {
        return try {
            val (w, h) = realScreenSize(this)
            val out = JSONArray()
            val budget = intArrayOf(Rc.TREE_BYTES)
            var pkg = ""
            val wins = windows.filter { it.type != AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY }.sortedBy { it.layer }
            if (wins.isEmpty()) {
                val root = rootInActiveWindow ?: return null
                pkg = root.packageName?.toString().orEmpty()
                walk(root, out, budget, 0)
                recycleQuiet(root)
            } else {
                for (win in wins) {
                    val root = win.root ?: continue
                    if (win.isActive) pkg = root.packageName?.toString().orEmpty()
                    walk(root, out, budget, 0)
                    recycleQuiet(root)
                }
            }
            JSONObject().put("w", w).put("h", h).put("pkg", pkg).put("n", out).toString()
        } catch (e: Exception) {
            Log.w("RemoteA11y", Loc.t(R.string.couldn_t_read_the_ui_tree, e.javaClass.simpleName, e.message))
            null
        }
    }

    private fun walk(n: AccessibilityNodeInfo, out: JSONArray, budget: IntArray, depth: Int) {
        if (budget[0] <= 0 || depth > 40 || out.length() >= Rc.TREE_MAX_NODES) return
        if (!n.isVisibleToUser) return
        val r = Rect()
        n.getBoundsInScreen(r)
        val raw: CharSequence? = if (n.isPassword) {
            if (n.text.isNullOrEmpty()) "" else "••••"
        } else {
            n.text ?: n.contentDescription ?: n.hintText
        }
        val text = raw?.toString()?.replace('\n', ' ')?.trim()?.take(80).orEmpty()
        var flags = 0
        if (n.isClickable) flags = flags or RcNode.CLICKABLE
        if (n.isEditable) flags = flags or RcNode.EDITABLE
        if (n.isFocused) flags = flags or RcNode.FOCUSED
        if (n.isScrollable) flags = flags or RcNode.SCROLLABLE
        if (n.isCheckable && n.isChecked) flags = flags or RcNode.CHECKED
        if (!n.isEnabled) flags = flags or RcNode.DISABLED
        val count = n.childCount
        val interactive = flags and (RcNode.CLICKABLE or RcNode.EDITABLE or RcNode.SCROLLABLE) != 0
        val visible = r.width() > 0 && r.height() > 0
        val worthDrawing = text.isNotEmpty() || interactive || (count == 0 && r.width() >= 24 && r.height() >= 24)
        if (visible && worthDrawing) {
            out.put(JSONArray().put(r.left).put(r.top).put(r.right).put(r.bottom).put(flags).put(text))
            budget[0] -= 48 + text.toByteArray(Charsets.UTF_8).size
        }
        for (i in 0 until count) {
            val c = n.getChild(i) ?: continue
            walk(c, out, budget, depth + 1)
            recycleQuiet(c)
        }
    }

    @Suppress("DEPRECATION")
    private fun recycleQuiet(n: AccessibilityNodeInfo) {
        runCatching { n.recycle() }
    }

    private fun hideOverlay() {
        collapse?.let { main.removeCallbacks(it) }
        collapse = null
        pulse?.cancel()
        pulse = null
        val v = overlay ?: return
        overlay = null
        runCatching { (getSystemService(WINDOW_SERVICE) as WindowManager).removeView(v) }
    }

    override fun onUnbind(intent: Intent?): Boolean {
        detach()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        detach()
        super.onDestroy()
    }

    private fun detach() {
        if (instance === this) instance = null
        _connected.value = false
        overlayJob?.cancel()
        overlayJob = null
        hideOverlay()
        main.post { injector?.reset() }
    }

    /** Báo "giao diện vừa đổi" cho chế độ khung dây; gộp nhiều sự kiện dồn dập thành một. */
    val treeChanged = kotlinx.coroutines.channels.Channel<Unit>(kotlinx.coroutines.channels.Channel.CONFLATED)

    /** Chỉ nhận thêm sự kiện đổi nội dung/cuộn/chữ khi có phiên khung dây, để bình thường không tốn pin. */
    fun watchTree(on: Boolean) {
        val info = serviceInfo ?: return
        val extra = AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED or AccessibilityEvent.TYPE_VIEW_SCROLLED or
            AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED or AccessibilityEvent.TYPE_WINDOWS_CHANGED
        info.eventTypes = if (on) info.eventTypes or extra else info.eventTypes and extra.inv()
        serviceInfo = info
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        treeChanged.trySend(Unit)
    }

    override fun onInterrupt() = Unit

    /** Gọi từ luồng bất kỳ; mọi xử lý thật chạy trên luồng chính, đúng thứ tự gọi. */
    fun touch(action: String, slot: Int, nx: Double, ny: Double, ts: Long) {
        if (nx.isNaN() || ny.isNaN()) return
        main.post { injector?.onTouch(action, slot, nx, ny, ts) }
    }

    fun cancelTouch() {
        main.post { injector?.cancelAll() }
    }

    fun key(name: String) {
        main.post {
            val action = when (name) {
                "back" -> GLOBAL_ACTION_BACK
                "home" -> GLOBAL_ACTION_HOME
                "recents" -> GLOBAL_ACTION_RECENTS
                "notifications" -> GLOBAL_ACTION_NOTIFICATIONS
                "quick" -> GLOBAL_ACTION_QUICK_SETTINGS
                else -> return@post
            }
            performGlobalAction(action)
        }
    }

    /** Tắt màn hình kiểu bình thường (khoá máy, như bấm nút nguồn) bằng trợ năng, không cần Shizuku. Android 9+. */
    fun lockScreen(): Boolean {
        if (android.os.Build.VERSION.SDK_INT < 28) return false
        main.post { performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN) }
        return true
    }

    /** Nối [text] vào ô đang nhập, sau khi xoá [backspace] ký tự cuối. */
    fun edit(text: String, backspace: Int) {
        val add = text.take(Rc.MAX_TEXT)
        val del = backspace.coerceIn(0, Rc.MAX_TEXT)
        main.post {
            val node = rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return@post
            val current = if (node.isShowingHintText) "" else node.text?.toString().orEmpty()
            val args = Bundle().apply {
                putCharSequence(
                    AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
                    current.dropLast(del) + add,
                )
            }
            node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        }
    }

    companion object {
        private const val ALERT_CHANNEL_ID = "wds_remote_viewer_alert"
        private const val ALERT_NOTIFICATION_ID = 1003
        private const val CARD_MS = 4_000L

        @Volatile var instance: RemoteAccessibilityService? = null
            private set

        /** Tắt được màn hình kiểu bình thường ngay bây giờ (dịch vụ trợ năng đang chạy, Android 9+). */
        fun canLockScreen(): Boolean = instance != null && android.os.Build.VERSION.SDK_INT >= 28
        private val _connected = MutableStateFlow(false)
        val connected: StateFlow<Boolean> = _connected
    }
}
