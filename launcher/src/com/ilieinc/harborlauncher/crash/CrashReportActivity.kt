package com.ilieinc.harborlauncher.crash

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.util.TypedValue
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.android.launcher3.R

/**
 * Shows the error of a crash that just happened, with Copy and Share, so it can be sent to the developer
 * without Crashlytics, notifications or adb.
 *
 * It runs in its own `:crash` process, which [com.ilieinc.harborlauncher.HarborApp] leaves bare: the crashed
 * launcher process is gone by the time this shows, and none of Harbor's startup (sync, Firebase, the
 * launcher model) runs here, so the screen itself cannot hit the same crash. Plain views, no Compose.
 */
class CrashReportActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val report = intent.getStringExtra(EXTRA_REPORT).orEmpty()
        val pad = dp(16)

        val title = TextView(this).apply {
            setText(R.string.crash_screen_title)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
            setPadding(0, 0, 0, dp(8))
        }
        val body = TextView(this).apply {
            // Crashlytics already saved this crash in the launcher process and sends it when Harbor starts again.
            val sent = CrashReporting.isAvailable && CrashReporting.isEnabled(this@CrashReportActivity)
            setText(if (sent) R.string.crash_screen_body_reported else R.string.crash_screen_body)
            setPadding(0, 0, 0, dp(12))
        }
        val copy = Button(this).apply {
            setText(R.string.crash_screen_copy)
            setOnClickListener {
                getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Harbor crash", report))
                Toast.makeText(this@CrashReportActivity, R.string.crash_loop_copied, Toast.LENGTH_SHORT).show()
            }
        }
        val share = Button(this).apply {
            setText(R.string.crash_screen_share)
            setOnClickListener {
                val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, report)
                runCatching { startActivity(Intent.createChooser(send, null)) }
            }
        }
        val close = Button(this).apply {
            setText(R.string.crash_screen_close)
            setOnClickListener { finishAndRemoveTask() }
        }
        val buttons = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(copy)
            addView(share)
            addView(close)
        }
        val details = TextView(this).apply {
            text = report
            typeface = Typeface.MONOSPACE
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTextIsSelectable(true)
            setPadding(0, dp(12), 0, 0)
        }
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
            addView(title)
            addView(body)
            addView(buttons)
            addView(details)
        }
        setContentView(
            ScrollView(this).apply {
                fitsSystemWindows = true
                addView(column, MATCH_PARENT, WRAP_CONTENT)
            },
        )
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    companion object {
        const val PROCESS_SUFFIX = ":crash"
        private const val EXTRA_REPORT = "report"

        fun intent(context: Context, report: String): Intent = Intent(context, CrashReportActivity::class.java)
            .putExtra(EXTRA_REPORT, report)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
    }
}
