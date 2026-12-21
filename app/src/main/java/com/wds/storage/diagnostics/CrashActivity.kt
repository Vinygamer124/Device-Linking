package com.wds.storage.diagnostics

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.wds.storage.Loc
import com.wds.storage.R

/** Màn hình nhật ký lỗi. Chạy ở tiến trình ":crash" và chỉ dùng View thường để không crash theo app. */
class CrashActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = (16 * resources.displayMetrics.density).toInt()
        val log = CrashLog.read(this)

        fun button(text: Int, onClick: () -> Unit) = Button(this).apply {
            this.text = Loc.t(text)
            setOnClickListener { onClick() }
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            fitsSystemWindows = true
            setPadding(pad, pad, pad, pad)
        }
        root.addView(TextView(this).apply { text = Loc.t(R.string.crash_message); textSize = 16f })
        root.addView(button(R.string.crash_copy) {
            getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("crash", log))
            Toast.makeText(this, Loc.t(R.string.crash_copied), Toast.LENGTH_SHORT).show()
        })
        root.addView(button(R.string.close) { CrashLog.clear(this); finish() })
        root.addView(
            ScrollView(this).apply {
                addView(TextView(this@CrashActivity).apply {
                    text = log
                    textSize = 12f
                    typeface = android.graphics.Typeface.MONOSPACE
                    setTextIsSelectable(true)
                    textDirection = View.TEXT_DIRECTION_LTR
                })
            },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f),
        )
        setContentView(root)
    }
}
