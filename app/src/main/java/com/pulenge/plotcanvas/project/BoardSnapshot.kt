package com.pulenge.plotcanvas.project

import com.pulenge.plotcanvas.canvas.CanvasTransform
import com.pulenge.plotcanvas.editor.EditorState
import com.pulenge.plotcanvas.editor.PlotEdge
import com.pulenge.plotcanvas.editor.PlotNode

data class BoardSnapshot(
    val boardId: BoardId,
    val nodes: List<PlotNode>,
    val edges: List<PlotEdge>,
    val canvasTransform: CanvasTransform,
    val nextNodeIdValue: Long,
    val nextEdgeIdValue: Long,
    val canvasAppearance: CanvasAppearance = CanvasAppearance(),
) {
    init {
        validatedEditorState()
    }

    fun validatedEditorState(): EditorState = EditorState(
        nodes = nodes,
        edges = edges,
        canvasTransform = canvasTransform,
        nextNodeIdValue = nextNodeIdValue,
        nextEdgeIdValue = nextEdgeIdValue,
    )
}

data class ProjectBoardSnapshot(
    val project: ProjectMetadata,
    val board: BoardSnapshot,
)

fun EditorState.toBoardSnapshot(
    boardId: BoardId,
    canvasAppearance: CanvasAppearance = CanvasAppearance(),
): BoardSnapshot = BoardSnapshot(
    boardId = boardId,
    nodes = nodes,
    edges = edges,
    canvasTransform = canvasTransform,
    nextNodeIdValue = nextNodeIdValue,
    nextEdgeIdValue = nextEdgeIdValue,
    canvasAppearance = canvasAppearance,
)
