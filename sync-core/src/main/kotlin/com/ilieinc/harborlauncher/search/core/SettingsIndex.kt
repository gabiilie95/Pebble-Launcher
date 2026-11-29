package com.ilieinc.harborlauncher.search.core

import java.util.Locale

/**
 * A small, readable index of the system settings pages people search for most ("wifi", "bluetooth",
 * "battery", ...). Android does not let a launcher read the Settings app's own search index, so Harbor
 * keeps this list and opens each page through its public intent action.
 */
object SettingsIndex {

    /** [id] doubles as the key of the page's display name on the Android side. */
    data class Entry(val id: String, val action: String, val keywords: List<String>)

    val entries: List<Entry> = listOf(
        Entry("wifi", "android.settings.WIFI_SETTINGS", listOf("wifi", "wi-fi", "wireless", "internet", "network")),
        Entry("network", "android.settings.WIRELESS_SETTINGS", listOf("network", "internet", "mobile", "sim", "carrier")),
        Entry("mobile_data", "android.settings.DATA_USAGE_SETTINGS", listOf("mobile data", "data usage", "cellular")),
        Entry("hotspot", "android.settings.TETHER_SETTINGS", listOf("hotspot", "tethering", "tether")),
        Entry("airplane", "android.settings.AIRPLANE_MODE_SETTINGS", listOf("airplane", "aeroplane", "flight mode")),
        Entry("bluetooth", "android.settings.BLUETOOTH_SETTINGS", listOf("bluetooth", "pair", "headphones", "earbuds")),
        Entry("connected_devices", "android.settings.CONNECTED_DEVICES_SETTINGS", listOf("connected devices", "connection preferences")),
        Entry("nfc", "android.settings.NFC_SETTINGS", listOf("nfc", "tap to pay", "contactless")),
        Entry("cast", "android.settings.CAST_SETTINGS", listOf("cast", "screen mirroring", "chromecast")),
        Entry("vpn", "android.settings.VPN_SETTINGS", listOf("vpn")),
        Entry("display", "android.settings.DISPLAY_SETTINGS", listOf("display", "brightness", "screen", "screen timeout", "font size")),
        Entry("dark_theme", "android.settings.DARK_THEME_SETTINGS", listOf("dark theme", "dark mode", "night mode")),
        Entry("night_light", "android.settings.NIGHT_DISPLAY_SETTINGS", listOf("night light", "blue light", "eye comfort")),
        Entry("wallpaper", "android.intent.action.SET_WALLPAPER", listOf("wallpaper", "background", "style", "theme")),
        Entry("sound", "android.settings.SOUND_SETTINGS", listOf("sound", "volume", "ringtone", "vibration", "vibrate")),
        Entry("notifications", "android.settings.NOTIFICATION_SETTINGS", listOf("notifications", "notification")),
        Entry("dnd", "android.settings.ZEN_MODE_SETTINGS", listOf("do not disturb", "dnd", "modes", "silence", "focus")),
        Entry("apps", "android.settings.APPLICATION_SETTINGS", listOf("apps", "applications", "installed apps", "uninstall")),
        Entry("default_apps", "android.settings.MANAGE_DEFAULT_APPS_SETTINGS", listOf("default apps", "default browser", "home app", "launcher")),
        Entry("battery", "android.intent.action.POWER_USAGE_SUMMARY", listOf("battery", "power", "charging")),
        Entry("battery_saver", "android.settings.BATTERY_SAVER_SETTINGS", listOf("battery saver", "power saving")),
        Entry("storage", "android.settings.INTERNAL_STORAGE_SETTINGS", listOf("storage", "space", "memory", "free up")),
        Entry("location", "android.settings.LOCATION_SOURCE_SETTINGS", listOf("location", "gps")),
        Entry("security", "android.settings.SECURITY_SETTINGS", listOf("security", "lock screen", "screen lock", "fingerprint", "face unlock", "password", "pin")),
        Entry("privacy", "android.settings.PRIVACY_SETTINGS", listOf("privacy", "permissions", "permission manager")),
        Entry("accounts", "android.settings.SYNC_SETTINGS", listOf("accounts", "google account", "passwords", "sync")),
        Entry("accessibility", "android.settings.ACCESSIBILITY_SETTINGS", listOf("accessibility", "talkback", "magnification")),
        Entry("languages", "android.settings.LOCALE_SETTINGS", listOf("language", "languages", "locale")),
        Entry("keyboard", "android.settings.INPUT_METHOD_SETTINGS", listOf("keyboard", "input", "gboard")),
        Entry("date_time", "android.settings.DATE_SETTINGS", listOf("date", "time", "time zone", "clock")),
        Entry("developer", "android.settings.APPLICATION_DEVELOPMENT_SETTINGS", listOf("developer options", "usb debugging", "developer")),
        Entry("about", "android.settings.DEVICE_INFO_SETTINGS", listOf("about phone", "android version", "model", "build number", "phone number")),
        Entry("system_update", "android.settings.SYSTEM_UPDATE_SETTINGS", listOf("system update", "software update", "update")),
        Entry("print", "android.settings.ACTION_PRINT_SETTINGS", listOf("print", "printing", "printer")),
        Entry("all", "android.settings.SETTINGS", listOf("settings")),
    )

    /**
     * Pages whose display name or keywords match [query], best first. A word matches when it starts with
     * the query word, so "blu" finds Bluetooth and "dark m" finds Dark theme.
     */
    fun search(query: String, labels: Map<String, String>, max: Int): List<Entry> {
        val q = normalize(query)
        if (q.isEmpty() || max <= 0) return emptyList()
        val qWords = q.split(' ')
        return entries
            .mapNotNull { entry ->
                val phrases = listOfNotNull(labels[entry.id]?.let(::normalize)) + entry.keywords.map(::normalize)
                phrases.mapNotNull { score(qWords, q, it) }.maxOrNull()?.let { entry to it }
            }
            .sortedByDescending { it.second }
            .take(max)
            .map { it.first }
    }

    private fun score(qWords: List<String>, q: String, phrase: String): Int? {
        if (phrase == q) return 3
        if (phrase.startsWith(q)) return 2
        val words = phrase.split(' ')
        if (qWords.all { qw -> words.any { it.startsWith(qw) } }) return 1
        return null
    }

    private fun normalize(text: String) = text.trim().lowercase(Locale.ROOT)
        .replace('-', ' ')
        .replace(Regex("\\s+"), " ")
}
