package com.ilieinc.harborlauncher.sync.core

import kotlin.math.abs

/**
 * Matches the widgets of a synced or restored layout to the widgets already set up on this device.
 *
 * A layout carries widget ids, but a widget id only means something on the device that created it:
 * a layout pulled from another device in the group (or this device's own layout after one of its
 * widgets was re-created) has ids that are not bound here. Launcher3 then gives every such widget a
 * new id and asks to set it up again, which loses the widget's settings. Instead, each layout widget
 * reuses a widget of the same provider that is already set up on this device, so it keeps working
 * as it was.
 */
object WidgetReuse {

    /** A widget on this device, or in the layout being applied. [provider] is a flattened component name. */
    data class Widget(
        val key: Long,
        val widgetId: Int,
        val provider: String,
        val profileId: Long,
        val container: Int,
        val screen: Int,
        val cellX: Int,
        val cellY: Int,
    )

    /**
     * Returns, for each layout widget that can reuse one of [local] (the widgets set up on this device,
     * already checked to be bound to their provider), the layout widget's [Widget.key] mapped to the
     * local widget id it should use. Each local widget is used at most once. In order of preference:
     * the same widget id; then the same place (container, screen and cell); then the nearest place.
     */
    fun match(layout: List<Widget>, local: List<Widget>): Map<Long, Int> {
        val result = mutableMapOf<Long, Int>()
        val free = local.toMutableList()
        val pending = layout.toMutableList()

        fun assign(predicate: (Widget, Widget) -> Boolean) {
            val iterator = pending.iterator()
            while (iterator.hasNext()) {
                val item = iterator.next()
                val found = free.firstOrNull { sameKind(item, it) && predicate(item, it) } ?: continue
                result[item.key] = found.widgetId
                free.remove(found)
                iterator.remove()
            }
        }

        assign { item, mine -> item.widgetId == mine.widgetId }
        assign { item, mine -> item.container == mine.container && item.screen == mine.screen && item.cellX == mine.cellX && item.cellY == mine.cellY }
        // Nearest first, so two widgets of the same kind on different pages keep their own settings.
        pending.sortedBy { item -> free.filter { sameKind(item, it) }.minOfOrNull { distance(item, it) } ?: Int.MAX_VALUE }
            .forEach { item ->
                val found = free.filter { sameKind(item, it) }.minByOrNull { distance(item, it) } ?: return@forEach
                result[item.key] = found.widgetId
                free.remove(found)
            }
        return result
    }

    private fun sameKind(a: Widget, b: Widget) = a.provider == b.provider && a.profileId == b.profileId

    private fun distance(a: Widget, b: Widget): Int =
        (if (a.container == b.container) 0 else 10_000) + abs(a.screen - b.screen) * 100 + abs(a.cellX - b.cellX) + abs(a.cellY - b.cellY)
}
