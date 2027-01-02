package com.youdrop.app.ui.downloads

/** Multi-select state for one Downloads tab. Each tab owns an independent instance. */
data class DownloadsTabSelection(
    val active: Boolean = false,
    val selectedIds: Set<String> = emptySet()
)

/** Pure state transitions for per-tab Downloads multi-select and batch actions. */
object DownloadsSelection {

    fun enterAndSelect(state: DownloadsTabSelection, taskId: String): DownloadsTabSelection =
        state.copy(active = true, selectedIds = state.selectedIds + taskId)

    fun toggle(state: DownloadsTabSelection, taskId: String): DownloadsTabSelection {
        val next = if (taskId in state.selectedIds) {
            state.selectedIds - taskId
        } else {
            state.selectedIds + taskId
        }
        return state.copy(active = true, selectedIds = next)
    }

    fun selectAll(
        state: DownloadsTabSelection,
        visibleIds: Collection<String>
    ): DownloadsTabSelection = state.copy(active = true, selectedIds = visibleIds.toSet())

    fun deselectAll(state: DownloadsTabSelection): DownloadsTabSelection =
        state.copy(selectedIds = emptySet())

    fun exit(): DownloadsTabSelection = DownloadsTabSelection()

    /** Drops IDs that left the tab (status changed or task deleted) and exits if the tab is empty. */
    fun prune(
        state: DownloadsTabSelection,
        visibleIds: Set<String>
    ): DownloadsTabSelection {
        val filtered = state.selectedIds.filterTo(LinkedHashSet()) { it in visibleIds }
        val active = state.active && visibleIds.isNotEmpty()
        return if (filtered.size == state.selectedIds.size && active == state.active) {
            state
        } else {
            state.copy(active = active, selectedIds = filtered)
        }
    }

    /** Formats the toolbar counter as `selected/total` using only tasks visible in the tab. */
    fun countLabel(
        state: DownloadsTabSelection,
        visibleIds: Set<String>
    ): String {
        val selected = state.selectedIds.count { it in visibleIds }
        return "$selected/${visibleIds.size}"
    }

    fun validSelectedIds(
        state: DownloadsTabSelection,
        visibleIds: Set<String>
    ): Set<String> = state.selectedIds.filterTo(LinkedHashSet()) { it in visibleIds }
}
