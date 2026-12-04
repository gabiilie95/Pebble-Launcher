/*
 * Copyright (C) 2025 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.android.launcher3.widget.util

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetManager.OPTION_APPWIDGET_SIZES
import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import android.os.Bundle
import android.util.Log
import android.util.SizeF
import com.android.launcher3.dagger.ApplicationContext
import com.android.launcher3.util.Executors
import javax.inject.Inject

/** Helper class for handling widget updates */
open class WidgetSizeHandler @Inject constructor(@ApplicationContext private val context: Context) {

    /**
     * Updates the widget size range if it is not currently the same. This makes two binder calls,
     * one for getting the existing options, [AppWidgetManager.getAppWidgetOptions] and if it
     * doesn't match the expected value, another call to update it,
     * [AppWidgetManager.updateAppWidgetOptions].
     *
     * Note that updating the options is a costly call as it wakes up the provider process and
     * causes a full widget update, hence two binder calls are preferable over unnecessarily
     * updating the widget options.
     */
    open fun updateSizeRangesAsync(
        widgetId: Int,
        info: AppWidgetProviderInfo,
        spanX: Int,
        spanY: Int,
    ) {
        Executors.UI_HELPER_EXECUTOR.execute {
            // [Harbor] A widget id that is no longer bound here (removed, or left over from a
            // restore or sync) can make the system service throw, e.g. an NPE in
            // AppWidgetServiceImpl.updateAppWidgetOptions on Android 17 foldables after a fold or
            // unfold. A failed size hint must never crash the launcher, so skip unbound ids and
            // drop any binder-side failure.
            try {
                val widgetManager = AppWidgetManager.getInstance(context)
                if (widgetManager.getAppWidgetInfo(widgetId) == null) return@execute
                val sizeOptions =
                    WidgetSizes.getWidgetSizeOptions(context, info.provider, spanX, spanY)
                if (
                    sizeOptions.getWidgetSizeList() !=
                        widgetManager.getAppWidgetOptions(widgetId)?.getWidgetSizeList()
                )
                    widgetManager.updateAppWidgetOptions(widgetId, sizeOptions)
            } catch (e: RuntimeException) {
                Log.w(TAG, "Could not update size options for widget $widgetId", e)
            }
        }
    }

    companion object {

        private const val TAG = "WidgetSizeHandler" // [Harbor]

        fun Bundle.getWidgetSizeList() = getParcelableArrayList<SizeF>(OPTION_APPWIDGET_SIZES)
    }
}
