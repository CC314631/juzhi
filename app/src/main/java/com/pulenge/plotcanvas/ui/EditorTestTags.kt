package com.pulenge.plotcanvas.ui

import com.pulenge.plotcanvas.editor.PlotDirection

object EditorTestTags {
    const val CanvasInput = "editor_canvas_input"
    const val UndoButton = "editor_undo_button"
    const val RedoButton = "editor_redo_button"
    const val CanvasPaperButton = "editor_canvas_paper_button"
    const val CanvasGridButton = "editor_canvas_grid_button"
    const val CanvasAxesButton = "editor_canvas_axes_button"
    const val CanvasPaperMenu = "editor_canvas_paper_menu"
    const val CanvasPaperWhite = "editor_canvas_paper_white"
    const val CanvasPaperWarmWhite = "editor_canvas_paper_warm_white"
    const val CanvasPaperPaleGreen = "editor_canvas_paper_pale_green"
    const val CanvasPaperLightGray = "editor_canvas_paper_light_gray"
    const val CreateButton = "editor_create_button"
    const val DeleteButton = "editor_delete_button"
    const val DeleteDialog = "editor_delete_dialog"
    const val ConfirmDeleteButton = "editor_confirm_delete_button"
    const val CancelDeleteButton = "editor_cancel_delete_button"
    const val EdgeContextBar = "edge_context_bar"
    const val EdgeColorButton = "edge_color_button"
    const val EdgeColorPalette = "edge_color_palette"
    const val EdgeTextButton = "edge_text_button"
    const val EdgeNoteButton = "edge_note_button"
    const val EdgeInsertButton = "edge_insert_button"
    const val EdgeTextDialog = "edge_text_dialog"
    const val EdgeTextField = "edge_text_field"
    const val EdgeTextSave = "edge_text_save"
    const val EdgeTextCancel = "edge_text_cancel"
    const val EdgeNoteDialog = "edge_note_dialog"
    const val EdgeNoteField = "edge_note_field"
    const val EdgeNoteSave = "edge_note_save"
    const val EdgeNoteCancel = "edge_note_cancel"
    const val EdgeInsertDialog = "edge_insert_dialog"
    const val EdgeInsertConfirm = "edge_insert_confirm"
    const val EdgeInsertCancel = "edge_insert_cancel"
    const val EdgeInsertFailureDialog = "edge_insert_failure_dialog"
    const val EdgeInsertFailureDismiss = "edge_insert_failure_dismiss"
    const val EmptyPlaceholder = "plot_node_empty_placeholder"
    const val SaveFailurePanel = "editor_save_failure_panel"
    const val SaveFailureRetry = "editor_save_failure_retry"
    const val SaveFailureExport = "editor_save_failure_export"
    const val SaveFailureDiscard = "editor_save_failure_discard"
    const val DiscardUnsavedDialog = "editor_discard_unsaved_dialog"
    const val ConfirmDiscardUnsaved = "editor_confirm_discard_unsaved"
    const val CancelDiscardUnsaved = "editor_cancel_discard_unsaved"

    fun node(sessionId: Long): String = "plot_node_$sessionId"
    fun nodePreview(sessionId: Long): String = "plot_node_preview_$sessionId"

    fun nodeOverview(sessionId: Long): String = "plot_node_overview_$sessionId"


    fun textEditor(sessionId: Long): String = "plot_node_text_editor_$sessionId"

    fun widthHandle(sessionId: Long): String = "plot_node_width_handle_$sessionId"

    fun edgeControl(sessionId: Long): String = "plot_edge_control_$sessionId"

    fun relationshipLabel(sessionId: Long): String = "plot_edge_relationship_$sessionId"

    fun edgeNoteMarker(sessionId: Long): String = "plot_edge_note_marker_$sessionId"

    fun edgeColor(colorName: String): String = "plot_edge_color_${colorName.lowercase()}"

    fun directionControl(sessionId: Long, direction: PlotDirection): String =
        "plot_node_direction_${direction.name.lowercase()}_$sessionId"
}
