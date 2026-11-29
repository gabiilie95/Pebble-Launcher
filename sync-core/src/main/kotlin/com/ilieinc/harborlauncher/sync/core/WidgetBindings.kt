package com.ilieinc.harborlauncher.sync.core

/**
 * Decides which widgets in a restored or synced layout are still live on this device.
 *
 * A layout restore marks every widget as "id not valid", so the launcher gives each one a new widget
 * id and asks the user to set it up again. That is right for a layout from another phone, but wrong
 * when the widget id in the layout is still bound on this device to the same widget provider (a sync
 * pulling this device's own layout back, or a group whose devices kept their widget ids): there the
 * widget and its settings still exist and should be kept.
 */
object WidgetBindings {

    /**
     * True when the widget [widgetId] from the layout, for [layoutProvider] (a flattened component
     * name), is one of this launcher's bound widget ids ([hostIds]) and is bound to that same
     * provider ([boundProvider], the provider this device reports for the id, or null if none).
     */
    fun isStillBound(widgetId: Int, layoutProvider: String?, hostIds: Set<Int>, boundProvider: String?): Boolean =
        widgetId > 0 &&
            widgetId in hostIds &&
            layoutProvider != null &&
            boundProvider != null &&
            layoutProvider == boundProvider
}
