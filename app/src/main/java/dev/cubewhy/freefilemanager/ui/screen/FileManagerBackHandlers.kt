package dev.cubewhy.freefilemanager.ui.screen

import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.runtime.Composable
import kotlinx.coroutines.CancellationException

@Composable
internal fun FileManagerBackHandlers(
    hasOverlay: Boolean,
    isQuickSheetMounted: Boolean,
    isDrawerOpen: Boolean,
    isDrawerEditMode: Boolean,
    isMultiSelectMode: Boolean,
    isFilterVisible: Boolean,
    isPaneBusy: Boolean,
    canHandleSystemBack: Boolean,
    onDismissQuickSheet: () -> Unit,
    onExitDrawerEditMode: () -> Unit,
    onCloseDrawer: () -> Unit,
    onExitMultiSelect: () -> Unit,
    onToggleFilter: () -> Unit,
    onCancelPaneLoading: () -> Unit,
    onHandleSystemBack: () -> Unit
) {
    PredictiveBackHandler(enabled = !hasOverlay && isQuickSheetMounted) { events ->
        try {
            events.collect {}
            onDismissQuickSheet()
        } catch (_: CancellationException) {
        }
    }

    PredictiveBackHandler(enabled = !hasOverlay && !isQuickSheetMounted && isDrawerOpen) { events ->
        try {
            events.collect {}
            if (isDrawerEditMode) {
                onExitDrawerEditMode()
            } else {
                onCloseDrawer()
            }
        } catch (_: CancellationException) {
        }
    }

    PredictiveBackHandler(
        enabled = !hasOverlay && !isQuickSheetMounted && !isDrawerOpen && isMultiSelectMode
    ) { events ->
        try {
            events.collect {}
            onExitMultiSelect()
        } catch (_: CancellationException) {
        }
    }

    PredictiveBackHandler(
        enabled = !hasOverlay &&
                !isQuickSheetMounted &&
                !isDrawerOpen &&
                !isMultiSelectMode &&
                isFilterVisible
    ) { events ->
        try {
            events.collect {}
            onToggleFilter()
        } catch (_: CancellationException) {
        }
    }

    PredictiveBackHandler(
        enabled = !hasOverlay &&
                !isQuickSheetMounted &&
                !isDrawerOpen &&
                !isMultiSelectMode &&
                !isFilterVisible &&
                isPaneBusy
    ) { events ->
        try {
            events.collect {}
            onCancelPaneLoading()
        } catch (_: CancellationException) {
        }
    }

    PredictiveBackHandler(
        enabled = !hasOverlay &&
                !isQuickSheetMounted &&
                !isDrawerOpen &&
                !isMultiSelectMode &&
                !isFilterVisible &&
                !isPaneBusy &&
                canHandleSystemBack
    ) { events ->
        try {
            events.collect {}
            onHandleSystemBack()
        } catch (_: CancellationException) {
        }
    }
}