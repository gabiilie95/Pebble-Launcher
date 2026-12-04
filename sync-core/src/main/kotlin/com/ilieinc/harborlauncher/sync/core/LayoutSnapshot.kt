package com.ilieinc.harborlauncher.sync.core

/**
 * This device's layout at its last sync with the group: the "base" of [LayoutMerge]. Kept on the
 * device only, next to the revision it belongs to, so a stale snapshot is never used.
 */
data class LayoutSnapshot(
    val groupId: String,
    val revision: Long,
    /** Hash of the settings files at that point; settings changed here since then win a merge. */
    val settingsHash: String,
    val items: List<LayoutItem>,
) {
    /** The snapshot for this device's current sync point, or null if it belongs to another one. */
    fun takeIfFor(groupId: String?, revision: Long): LayoutSnapshot? =
        takeIf { groupId != null && it.groupId == groupId && it.revision == revision && revision > 0 }

    fun encode(): String = buildString {
        append(HEADER).append('\n')
        append(listOf(groupId, revision.toString(), settingsHash).joinToString("\t") { escape(it) }).append('\n')
        for (item in items) {
            append(
                listOf(
                    item.id.toString(), item.itemType.toString(), item.container.toString(), item.screen.toString(),
                    item.cellX.toString(), item.cellY.toString(), item.spanX.toString(), item.spanY.toString(),
                    item.rank.toString(), escape(item.title), escape(item.intent), escape(item.provider),
                ).joinToString("\t"),
            ).append('\n')
        }
    }

    companion object {
        private const val HEADER = "harbor-layout-snapshot 1"
        private const val NULL = "\\0"

        /** Null when [text] is not a snapshot this version can read. */
        fun decode(text: String): LayoutSnapshot? = runCatching {
            val lines = text.split('\n').filter { it.isNotEmpty() }
            if (lines.firstOrNull() != HEADER || lines.size < 2) return null
            val head = lines[1].split('\t').map { unescape(it) }
            val items = lines.drop(2).map { line ->
                val f = line.split('\t')
                require(f.size == 12)
                LayoutItem(
                    id = f[0].toLong(), itemType = f[1].toInt(), container = f[2].toLong(), screen = f[3].toInt(),
                    cellX = f[4].toInt(), cellY = f[5].toInt(), spanX = f[6].toInt(), spanY = f[7].toInt(),
                    rank = f[8].toInt(), title = unescape(f[9]), intent = unescape(f[10]), provider = unescape(f[11]),
                )
            }
            LayoutSnapshot(head[0]!!, head[1]!!.toLong(), head[2]!!, items)
        }.getOrNull()

        private fun escape(value: String?): String = value?.replace("\\", "\\\\")?.replace("\t", "\\t")?.replace("\n", "\\n")?.replace("\r", "\\r") ?: NULL

        private fun unescape(value: String): String? {
            if (value == NULL) return null
            val out = StringBuilder()
            var i = 0
            while (i < value.length) {
                val c = value[i]
                if (c == '\\' && i + 1 < value.length) {
                    out.append(
                        when (value[i + 1]) {
                            't' -> '\t'
                            'n' -> '\n'
                            'r' -> '\r'
                            else -> value[i + 1]
                        },
                    )
                    i += 2
                } else {
                    out.append(c)
                    i++
                }
            }
            return out.toString()
        }
    }
}
