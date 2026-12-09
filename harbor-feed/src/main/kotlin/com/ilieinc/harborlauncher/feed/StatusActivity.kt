package com.ilieinc.harborlauncher.feed

import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Process
import android.util.TypedValue
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * Harbor Feed's status screen, opened from Harbor's feed settings. Shows whether the Google app is there, lets the
 * user test whether the Google app accepts Harbor Feed as a feed client, and lists Harbor Feed's recent log.
 */
class StatusActivity : Activity() {

    private lateinit var checks: TextView
    private lateinit var log: TextView
    private val main = Handler(Looper.getMainLooper())
    private var test: ServiceConnection? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = getString(R.string.harbor_feed_app_name)
        val pad = dp(20)
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }
        checks = TextView(this).apply { setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f) }
        log = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        }
        column.addView(checks, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        column.addView(
            Button(this).apply {
                setText(R.string.harbor_feed_test)
                setOnClickListener { runTest() }
            },
            LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = dp(12) },
        )
        column.addView(
            Button(this).apply {
                setText(R.string.harbor_feed_clear_log)
                setOnClickListener {
                    FeedLog.clear(this@StatusActivity)
                    refresh()
                }
            },
            LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT),
        )
        column.addView(
            TextView(this).apply {
                setText(R.string.harbor_feed_log_title)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                setPadding(0, dp(16), 0, dp(4))
            },
        )
        column.addView(log, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        setContentView(ScrollView(this).apply { addView(column) })
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    override fun onDestroy() {
        endTest()
        super.onDestroy()
    }

    private fun refresh() {
        val google = try {
            packageManager.getPackageInfo(GOOGLE_APP, 0).let { "${it.versionName}" + if (it.applicationInfo?.enabled == false) ", disabled" else "" }
        } catch (_: PackageManager.NameNotFoundException) {
            null
        }
        val service = packageManager.resolveService(googleIntent(), 0)
        checks.text = buildString {
            appendLine(getString(R.string.harbor_feed_google_app, google ?: getString(R.string.harbor_feed_missing)))
            appendLine(getString(if (service != null) R.string.harbor_feed_service_found else R.string.harbor_feed_service_missing))
            append(getString(R.string.harbor_feed_debuggable, (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0).toString()))
        }
        val lines = FeedLog.read(this)
        log.text = if (lines.isEmpty()) getString(R.string.harbor_feed_log_empty) else lines.asReversed().joinToString("\n")
    }

    /** Binds to the Google app's overlay service the same way the relay does, and reports what happens. */
    private fun runTest() {
        endTest()
        FeedLog.add(this, "Test: connecting to the Google app")
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, service: IBinder) {
                FeedLog.add(this@StatusActivity, "Test: Google app connected (${service.interfaceDescriptor})")
                finishTest()
            }

            override fun onServiceDisconnected(name: ComponentName) = Unit

            override fun onNullBinding(name: ComponentName) {
                FeedLog.add(this@StatusActivity, "Test: Google app refused (no overlay returned)")
                finishTest()
            }

            override fun onBindingDied(name: ComponentName) {
                FeedLog.add(this@StatusActivity, "Test: Google app connection died")
                finishTest()
            }
        }
        val bound = try {
            bindService(googleIntent(), connection, BIND_AUTO_CREATE)
        } catch (e: SecurityException) {
            FeedLog.add(this, "Test: not allowed to bind", e)
            false
        }
        if (bound) {
            test = connection
            main.postDelayed({
                if (test === connection) {
                    FeedLog.add(this, "Test: no answer from the Google app after 5 s")
                    finishTest()
                }
            }, 5_000)
        } else {
            FeedLog.add(this, "Test: the Google app's feed service could not be bound")
        }
        refresh()
    }

    private fun finishTest() = main.post {
        endTest()
        refresh()
    }

    private fun endTest() {
        test?.let { runCatching { unbindService(it) } }
        test = null
    }

    private fun googleIntent() = Intent(OVERLAY_ACTION)
        .setPackage(GOOGLE_APP)
        .setData(
            Uri.parse("app://$packageName:${Process.myUid()}").buildUpon()
                .appendQueryParameter("v", "7")
                .appendQueryParameter("cv", "9")
                .build(),
        )

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private companion object {
        const val GOOGLE_APP = "com.google.android.googlequicksearchbox"
        const val OVERLAY_ACTION = "com.android.launcher3.WINDOW_OVERLAY"
    }
}
