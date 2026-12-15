package com.example.myapplication.ui.workspace

/**
 * Window classes from S01 / ADR-005. Input is available content width, *after* system insets,
 * not device width or physical screen size.
 */
internal enum class WorkspaceWidthClass {
    Compact,
    Medium,
    Expanded,
    Wide
}

internal object WorkspaceLayoutPolicy {
    const val PERSISTENT_PAGE_RAIL_DP = 176f
    const val MIN_CANVAS_WIDTH_DP = 560f

    fun classify(availableWidthDp: Float): WorkspaceWidthClass {
        require(availableWidthDp.isFinite() && availableWidthDp >= 0f) {
            "Available width must be a nonnegative finite dp value"
        }
        return when {
            availableWidthDp < 600f -> WorkspaceWidthClass.Compact
            availableWidthDp < 840f -> WorkspaceWidthClass.Medium
            availableWidthDp < 1200f -> WorkspaceWidthClass.Expanded
            else -> WorkspaceWidthClass.Wide
        }
    }

    /**
     * Only expanded/wide windows can show a persistent page rail.
     * Reserve enough horizontal space for the canvas if a rail is displayed.
     * This is a layout rule, not approval of multi-page navigation or v2 page writes.
     */
    fun allowsPersistentPageRail(availableWidthDp: Float): Boolean =
        when (classify(availableWidthDp)) {
            WorkspaceWidthClass.Compact, WorkspaceWidthClass.Medium -> false
            WorkspaceWidthClass.Expanded, WorkspaceWidthClass.Wide ->
                availableWidthDp - PERSISTENT_PAGE_RAIL_DP >= MIN_CANVAS_WIDTH_DP
        }
}
