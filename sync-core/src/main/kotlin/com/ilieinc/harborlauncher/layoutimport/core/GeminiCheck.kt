package com.ilieinc.harborlauncher.layoutimport.core

/**
 * One item Gemini is asked about: a numbered box drawn on the screenshot, what the matcher read
 * there, and the few things it may be.
 */
data class CheckItem(
    /** The number drawn on the screenshot, from 1. */
    val number: Int,
    val kind: Kind,
    /** The label read under an app icon, or nothing for dock icons. */
    val label: String = "",
    /** Text read on a widget. */
    val text: List<String> = emptyList(),
    val span: Span = Span.ONE,
    /** What it may be, as names Gemini can read ("Spotify", "Clock: Digital clock"). */
    val options: List<String>,
    /** The option the matcher picked, if any (index into [options]). */
    val current: Int? = null,
) {
    enum class Kind { APP, DOCK_APP, WIDGET }
}

/**
 * The optional Gemini pass after the matcher: Gemini sees the screenshot with the unsure items
 * boxed and numbered, and for each one picks one of a short list of installed apps or widgets.
 * It can only choose from the list, so it cannot invent an app; the user still reviews every pick.
 */
object GeminiCheck {
    /** Options offered per item; more mostly adds noise, and the on-device model has a small context. */
    const val MAX_OPTIONS = 6

    fun prompt(items: List<CheckItem>): String = buildString {
        appendLine("This is a screenshot of an Android phone's home screen. Numbered boxes mark items that an app importing this layout is unsure about.")
        appendLine("For each numbered item, pick the option that matches what is inside its box. Use the icon, the name under it, and for widgets what the widget shows. Answer 0 when no option fits.")
        appendLine()
        for (item in items) {
            append(item.number).append(". ")
            when (item.kind) {
                CheckItem.Kind.APP -> append("App icon").also { if (item.label.isNotBlank()) append(", name read as \"").append(item.label.clean()).append('"') }
                CheckItem.Kind.DOCK_APP -> append("App icon in the dock, without a name")
                CheckItem.Kind.WIDGET -> {
                    append("Widget, ").append(item.span.x).append('×').append(item.span.y).append(" cells")
                    val text = item.text.map { it.clean() }.filter { it.isNotBlank() }.take(4)
                    if (text.isNotEmpty()) append(", showing ").append(text.joinToString(", ") { "\"$it\"" })
                }
            }
            append(". Options: ")
            append(item.options.take(MAX_OPTIONS).mapIndexed { i, o -> "${i + 1} = ${o.clean()}" }.joinToString("; "))
            appendLine(".")
        }
        appendLine()
        append("Reply with JSON only: an object from item number to option number, for example {\"1\": 2, \"2\": 0}.")
    }

    /**
     * Gemini's answer as item number → index into that item's options, or null for "none fits".
     * Items it skipped, or answered with something that is not an option, are left out.
     */
    fun parse(answer: String, items: List<CheckItem>): Map<Int, Int?> {
        val byNumber = items.associateBy { it.number }
        val result = LinkedHashMap<Int, Int?>()
        for (match in pair.findAll(answer)) {
            val number = match.groupValues[1].toIntOrNull() ?: continue
            val choice = match.groupValues[2].toIntOrNull() ?: continue
            val item = byNumber[number] ?: continue
            val options = minOf(item.options.size, MAX_OPTIONS)
            when {
                choice == 0 -> result[number] = null
                choice in 1..options -> result[number] = choice - 1
            }
        }
        return result
    }

    /** "1": 2, "1":"2" or 1: 2, as the model may write them, inside or outside a code block. */
    private val pair = Regex("\"?(\\d+)\"?\\s*:\\s*\"?(\\d+)\"?")

    /** Text from OCR or app names, kept on one line and away from the prompt's own quotes. */
    private fun String.clean() = replace('"', '\'').replace('\n', ' ').trim().take(60)
}
