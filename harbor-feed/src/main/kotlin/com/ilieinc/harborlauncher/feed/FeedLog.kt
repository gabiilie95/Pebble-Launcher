package com.ilieinc.harborlauncher.feed

import android.content.Context
import android.util.Log
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * A short, persistent log of what Harbor Feed did, shown on [StatusActivity] so a broken feed can be diagnosed
 * without adb. Keeps the newest [MAX] lines.
 */
internal object FeedLog {
    private const val TAG = "HarborFeed"
    private const val PREFS = "feed_log"
    private const val KEY = "lines"
    private const val MAX = 40

    private val time = SimpleDateFormat("MM-dd HH:mm:ss", Locale.US)

    fun add(context: Context, message: String, error: Throwable? = null) {
        if (error != null) Log.w(TAG, message, error) else Log.i(TAG, message)
        val line = "${time.format(Date())}  $message" + (error?.let { " (${it.javaClass.simpleName}: ${it.message})" } ?: "")
        synchronized(this) {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val lines = (prefs.getString(KEY, "") ?: "").lines().filter { it.isNotBlank() } + line
            prefs.edit().putString(KEY, lines.takeLast(MAX).joinToString("\n")).apply()
        }
    }

    fun read(context: Context): List<String> = (context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "") ?: "")
        .lines().filter { it.isNotBlank() }

    fun clear(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY).apply()
    }
}
