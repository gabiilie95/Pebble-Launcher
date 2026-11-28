package com.ilieinc.harborlauncher.smartspace.provider

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.Icon
import android.location.Location
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.CancellationSignal
import android.util.Log
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.content.getSystemService
import androidx.core.location.LocationManagerCompat
import androidx.core.text.util.LocalePreferences
import com.android.launcher3.R
import com.ilieinc.harborlauncher.PermissionRequestActivity
import com.ilieinc.harborlauncher.smartspace.model.SmartspaceAction
import com.ilieinc.harborlauncher.smartspace.model.SmartspaceScores
import com.ilieinc.harborlauncher.smartspace.model.SmartspaceTarget
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

/**
 * [Harbor] Weather next to the date, like Pixel's At a Glance, without needing the Google app.
 *
 * Uses the free Open-Meteo forecast API (no key) with the device's coarse location, rounded to about 1 km
 * before it leaves the device. Refreshes every 30 minutes while At a Glance is on screen. The last reading
 * is kept in a device-local preference file (not part of the synced backup) so the card shows at once.
 *
 * When the Google app's own At a Glance weather is also available, that one wins (see [mergeWeatherTargets]).
 */
class WeatherProvider(context: Context) :
    SmartspaceDataSource(
        context,
        R.string.smartspace_weather_open_meteo,
        { smartspaceWeather },
    ) {

    private val cache = context.getSharedPreferences(CACHE_FILE, Context.MODE_PRIVATE)

    override val internalTargets: Flow<List<SmartspaceTarget>> = flow {
        cachedReading()?.let { emit(listOf(it.toTarget())) }
        while (true) {
            val reading = runCatching { fetchReading() }
                .onFailure { Log.w(TAG, "Weather update failed", it) }
                .getOrNull()
            if (reading != null) store(reading)
            val shown = reading ?: cachedReading()
            emit(listOfNotNull(shown?.toTarget()))
            delay(if (reading != null) REFRESH_MS else RETRY_MS)
        }
    }.flowOn(Dispatchers.IO)

    override suspend fun requiresSetup(): Boolean = !PermissionRequestActivity.hasPermissions(context, Manifest.permission.ACCESS_COARSE_LOCATION)

    override suspend fun startSetup(activity: Activity) {
        val granted = PermissionRequestActivity.requestRuntimePermissions(
            activity,
            Manifest.permission.ACCESS_COARSE_LOCATION,
        )
        if (!granted) {
            Toast.makeText(activity, R.string.smartspace_weather_permission_denied, Toast.LENGTH_LONG).show()
        }
    }

    private data class Reading(
        val temperature: Int,
        val fahrenheit: Boolean,
        val code: Int,
        val isDay: Boolean,
        val timeMs: Long,
    )

    private suspend fun fetchReading(): Reading? {
        val location = findLocation() ?: return null
        val fahrenheit = useFahrenheit()
        val url = URL(
            "https://api.open-meteo.com/v1/forecast" +
                "?latitude=${round2(location.latitude)}&longitude=${round2(location.longitude)}" +
                "&current=temperature_2m,weather_code,is_day" +
                "&temperature_unit=${if (fahrenheit) "fahrenheit" else "celsius"}",
        )
        val connection = url.openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 15_000
            connection.readTimeout = 15_000
            connection.setRequestProperty("User-Agent", "Harbor-Launcher")
            if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                Log.w(TAG, "Open-Meteo answered ${connection.responseCode}")
                return null
            }
            val body = connection.inputStream.bufferedReader().use { it.readText() }
            val current = JSONObject(body).getJSONObject("current")
            return Reading(
                temperature = current.getDouble("temperature_2m").roundToInt(),
                fahrenheit = fahrenheit,
                code = current.getInt("weather_code"),
                isDay = current.optInt("is_day", 1) == 1,
                timeMs = System.currentTimeMillis(),
            )
        } finally {
            connection.disconnect()
        }
    }

    @SuppressLint("MissingPermission") // checked by hasPermissions
    private suspend fun findLocation(): Location? {
        if (!PermissionRequestActivity.hasPermissions(context, Manifest.permission.ACCESS_COARSE_LOCATION)) return null
        val manager = context.getSystemService<LocationManager>() ?: return null
        val now = System.currentTimeMillis()
        val lastKnown = manager.getProviders(true)
            .mapNotNull { runCatching { manager.getLastKnownLocation(it) }.getOrNull() }
            .maxByOrNull { it.time }
        if (lastKnown != null && now - lastKnown.time < LOCATION_MAX_AGE_MS) return lastKnown

        val provider = when {
            manager.isProviderEnabled(LocationManager.NETWORK_PROVIDER) -> LocationManager.NETWORK_PROVIDER

            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                manager.isProviderEnabled(LocationManager.FUSED_PROVIDER) -> LocationManager.FUSED_PROVIDER

            else -> return lastKnown
        }
        val fresh = withTimeoutOrNull(LOCATION_TIMEOUT_MS) {
            suspendCancellableCoroutine<Location?> { continuation ->
                val signal = CancellationSignal()
                continuation.invokeOnCancellation { signal.cancel() }
                LocationManagerCompat.getCurrentLocation(
                    manager,
                    provider,
                    signal,
                    ContextCompat.getMainExecutor(context),
                ) { location -> if (continuation.isActive) continuation.resume(location) }
            }
        }
        return fresh ?: lastKnown
    }

    // "fahrenhe" is the value of LocalePreferences.TemperatureUnit.FAHRENHEIT (a Unicode locale keyword).
    private fun useFahrenheit(): Boolean = LocalePreferences.getTemperatureUnit() == "fahrenhe"

    private fun store(reading: Reading) {
        cache.edit()
            .putInt("temperature", reading.temperature)
            .putBoolean("fahrenheit", reading.fahrenheit)
            .putInt("code", reading.code)
            .putBoolean("isDay", reading.isDay)
            .putLong("timeMs", reading.timeMs)
            .apply()
    }

    private fun cachedReading(): Reading? {
        val time = cache.getLong("timeMs", 0L)
        if (time == 0L || System.currentTimeMillis() - time > CACHE_MAX_AGE_MS) return null
        return Reading(
            temperature = cache.getInt("temperature", 0),
            fahrenheit = cache.getBoolean("fahrenheit", false),
            code = cache.getInt("code", 0),
            isDay = cache.getBoolean("isDay", true),
            timeMs = time,
        )
    }

    private fun Reading.toTarget(): SmartspaceTarget {
        val text = "$temperature°${if (fahrenheit) "F" else "C"}"
        return SmartspaceTarget(
            id = "harborWeather",
            headerAction = SmartspaceAction(
                id = "harborWeatherAction",
                icon = conditionIcon(code, isDay),
                title = "",
                subtitle = text,
                contentDescription = context.getString(conditionName(code)),
                intent = Intent(Intent.ACTION_VIEW, Uri.parse(FORECAST_URL))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            ),
            score = SmartspaceScores.SCORE_WEATHER,
            featureType = SmartspaceTarget.FeatureType.FEATURE_WEATHER,
        )
    }

    /** Colour emoji drawn into a bitmap: Pixel's weather icons are coloured, and this needs no artwork. */
    private fun conditionIcon(code: Int, isDay: Boolean): Icon {
        val emoji = when (code) {
            0 -> if (isDay) "☀️" else "🌙"
            1, 2 -> if (isDay) "🌤️" else "☁️"
            3 -> "☁️"
            45, 48 -> "🌫️"
            in 51..67, in 80..82 -> "🌧️"
            in 71..77, 85, 86 -> "❄️"
            in 95..99 -> "⛈️"
            else -> "🌡️"
        }
        val size = 96
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = size * 0.8f
            textAlign = Paint.Align.CENTER
        }
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val y = size / 2f - (paint.descent() + paint.ascent()) / 2f
        canvas.drawText(emoji, size / 2f, y, paint)
        return Icon.createWithBitmap(bitmap)
    }

    private fun conditionName(code: Int): Int = when (code) {
        0, 1 -> R.string.weather_clear
        2 -> R.string.weather_partly_cloudy
        3 -> R.string.weather_cloudy
        45, 48 -> R.string.weather_fog
        in 51..67, in 80..82 -> R.string.weather_rain
        in 71..77, 85, 86 -> R.string.weather_snow
        in 95..99 -> R.string.weather_thunderstorm
        else -> R.string.smartspace_weather_open_meteo
    }

    private fun round2(value: Double) = String.format(Locale.ROOT, "%.2f", value)

    companion object {
        private const val TAG = "WeatherProvider"
        private const val CACHE_FILE = "harbor_weather"
        private const val FORECAST_URL = "https://www.google.com/search?q=weather"
        private val REFRESH_MS = TimeUnit.MINUTES.toMillis(30)
        private val RETRY_MS = TimeUnit.MINUTES.toMillis(5)
        private val LOCATION_MAX_AGE_MS = TimeUnit.HOURS.toMillis(3)
        private val LOCATION_TIMEOUT_MS = TimeUnit.SECONDS.toMillis(30)
        private val CACHE_MAX_AGE_MS = TimeUnit.HOURS.toMillis(3)
    }
}

/**
 * [Harbor] At most one weather (date) card. The Google app's reading is preferred, then Harbor's own,
 * and the empty placeholder date card is kept only when there is no real reading.
 */
fun mergeWeatherTargets(targets: List<SmartspaceTarget>): List<SmartspaceTarget> {
    val weather = targets.filter { it.featureType == SmartspaceTarget.FeatureType.FEATURE_WEATHER }
    if (weather.size <= 1) return targets
    val keep = weather.firstOrNull { it.id == "smartspaceWidgetWeather" }
        ?: weather.firstOrNull { it.headerAction != null }
        ?: weather.first()
    return targets.filter { it.featureType != SmartspaceTarget.FeatureType.FEATURE_WEATHER || it === keep }
}
