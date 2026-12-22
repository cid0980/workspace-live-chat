package com.cid0980.workspacechat

/** The next retained message is a stable fallback when the saved message was removed. */
internal object ReadingPosition {
    fun targetIndex(ids: List<Long>, anchor: Long): Int {
        require(ids.isNotEmpty())
        val exact = ids.indexOf(anchor)
        if (exact >= 0) return exact
        return ids.indexOfFirst { it > anchor }.takeIf { it >= 0 } ?: ids.lastIndex
    }

    /**
     * Where a chat starts when it opens: its newest [most] messages, or a little above the message you
     * stopped at ([anchor], 0 for none) when that one is older.
     */
    fun firstShown(ids: List<Long>, most: Int, anchor: Long): Int {
        val newest = (ids.size - most).coerceAtLeast(0)
        if (anchor == 0L || ids.isEmpty()) return newest
        return minOf(newest, (targetIndex(ids, anchor) - LEAD).coerceAtLeast(0))
    }

    private const val LEAD = 5

    fun clampOffset(offset: Int, rowHeight: Int): Int = offset.coerceIn(0, (rowHeight - 1).coerceAtLeast(0))
}
