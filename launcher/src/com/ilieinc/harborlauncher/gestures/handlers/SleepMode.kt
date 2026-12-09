package com.ilieinc.harborlauncher.gestures.handlers

import androidx.annotation.StringRes
import androidx.compose.ui.res.stringResource
import com.android.launcher3.R
import com.ilieinc.harborlauncher.ui.preferences.components.controls.ListPreferenceEntry

enum class SleepMode(
    @StringRes val labelResourceId: Int,
) {
    AUTO(
        labelResourceId = R.string.sleep_mode_auto,
    ),
    ROOT(
        labelResourceId = R.string.sleep_mode_root,
    ),
    ACCESSIBILITY(
        labelResourceId = R.string.sleep_mode_accessibility,
    ),
    DEVICE_ADMIN(
        labelResourceId = R.string.sleep_mode_device_admin,
    ),
    ;

    companion object {
        fun values() = enumValues<SleepMode>().toList()

        fun fromString(string: String) = values().firstOrNull { it.toString() == string }

        fun entries(): List<ListPreferenceEntry<SleepMode>> = values().map {
            ListPreferenceEntry(value = it) { stringResource(id = it.labelResourceId) }
        }
    }
}
