package com.pulenge.plotcanvas.testing

import com.pulenge.plotcanvas.canvas.CanvasPoint
import com.pulenge.plotcanvas.canvas.CanvasTransform
import com.pulenge.plotcanvas.editor.EdgeControlPoint
import com.pulenge.plotcanvas.editor.EdgeNoteAnchor
import com.pulenge.plotcanvas.editor.PlotEdge
import com.pulenge.plotcanvas.editor.PlotEdgeColor
import com.pulenge.plotcanvas.editor.PlotEdgeId
import com.pulenge.plotcanvas.editor.PlotNode
import com.pulenge.plotcanvas.editor.PlotNodeId
import com.pulenge.plotcanvas.editor.WorldRect
import com.pulenge.plotcanvas.project.BoardId
import com.pulenge.plotcanvas.project.BoardSnapshot
import com.pulenge.plotcanvas.project.CanvasAppearance
import com.pulenge.plotcanvas.project.CanvasPaperPreset
import com.pulenge.plotcanvas.project.ProjectBoardSnapshot
import com.pulenge.plotcanvas.project.ProjectDeletionState
import com.pulenge.plotcanvas.project.ProjectId
import com.pulenge.plotcanvas.project.ProjectMetadata
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sqrt

/** Fixed M9 data sizes shared by debug builds, local JVM tests, and Android tests. */
enum class M9GraphScale(
    val nodeCount: Int,
    val edgeCount: Int,
) {
    Small(nodeCount = 100, edgeCount = 200),
    Medium(nodeCount = 1_000, edgeCount = 2_000),
    Supported(nodeCount = 5_000, edgeCount = 10_000),
    Stress(nodeCount = 10_000, edgeCount = 20_000),
}

data class M9LargeGraphFixture(
    val scale: M9GraphScale,
    val project: ProjectBoardSnapshot,
    val nodeBoundsWorld: Map<PlotNodeId, WorldRect>,
)

/**
 * Generates content-rich, deterministic M9 graphs without Android or Compose dependencies.
 *
 * Every 25th node contains 600 Han characters; the remaining nodes contain 184, producing an
 * average of 200.64 Han characters at every supported size. The graph contains a directed ring,
 * an explicit set of reverse edges, and deterministic additional relationships up to exactly 2N.
 */
object M9LargeGraphFixtureFactory {
    const val FixedSeed: Long = 0x4D39_4A55_5A48_4931L

    fun create(scale: M9GraphScale): M9LargeGraphFixture {
        val random = SplitMix64(FixedSeed xor scale.nodeCount.toLong())
        val columns = ceil(sqrt(scale.nodeCount.toDouble())).toInt()
        val nodes = ArrayList<PlotNode>(scale.nodeCount)
        val bounds = LinkedHashMap<PlotNodeId, WorldRect>(scale.nodeCount * 4 / 3)

        repeat(scale.nodeCount) { index ->
            val id = PlotNodeId(index + 1L)
            val column = index % columns
            val row = index / columns
            val widthWorld = 200.0 + random.nextInt(5) * 20.0
            val x = column * HorizontalSpacingWorld + random.nextInt(41) - 20.0
            val y = row * VerticalSpacingWorld + random.nextInt(61) - 30.0
            val hanCharacterCount = if ((index + 1) % LongNodeInterval == 0) {
                LongNodeHanCharacters
            } else {
                RegularNodeHanCharacters
            }
            val text = buildNarrativeText(
                marker = "[${(index + 1).toString().padStart(5, '0')}]",
                hanCharacterCount = hanCharacterCount,
                corpusOffset = random.nextInt(NarrativeCorpus.length),
            )
            val node = PlotNode(
                id = id,
                topLeftWorld = CanvasPoint(x, y),
                text = text,
                widthWorld = widthWorld,
            )
            nodes += node
            val estimatedHeight = estimatedNodeHeightWorld(widthWorld, hanCharacterCount)
            bounds[id] = WorldRect(
                left = x,
                top = y,
                right = x + widthWorld,
                bottom = y + estimatedHeight,
            )
        }

        val directedPairs = buildDirectedPairs(scale, random)
        val edges = ArrayList<PlotEdge>(scale.edgeCount)
        directedPairs.forEachIndexed { index, pair ->
            val sourceId = PlotNodeId(pair.sourceIndex + 1L)
            val targetId = PlotNodeId(pair.targetIndex + 1L)
            val source = requireNotNull(bounds[sourceId]).center
            val target = requireNotNull(bounds[targetId]).center
            val controlPoint = if (index % CurvedEdgeInterval == 0) {
                curvedControlPoint(source, target, index)
            } else {
                null
            }
            val detailNote = if (index % DetailNoteInterval == 0) {
                buildNarrativeText(
                    marker = "[edge-${(index + 1).toString().padStart(5, '0')}]",
                    hanCharacterCount = DetailNoteHanCharacters,
                    corpusOffset = random.nextInt(NarrativeCorpus.length),
                )
            } else {
                ""
            }
            edges += PlotEdge(
                id = PlotEdgeId(index + 1L),
                sourceNodeId = sourceId,
                targetNodeId = targetId,
                controlPoint = controlPoint,
                color = PlotEdgeColor.entries[index % PlotEdgeColor.entries.size],
                relationshipText = if (index % EmptyRelationshipInterval == 0) {
                    ""
                } else {
                    "推进线索 ${index + 1}"
                },
                detailNote = detailNote,
                noteAnchor = detailNote.takeIf(String::isNotEmpty)?.let {
                    EdgeNoteAnchor(0.10 + (index % 80) * 0.01)
                },
            )
        }

        val board = BoardSnapshot(
            boardId = BoardId("m9-baseline-board-${scale.nodeCount}"),
            nodes = nodes,
            edges = edges,
            canvasTransform = CanvasTransform(
                offset = CanvasPoint(48.0, 72.0),
                scale = 1.0,
            ),
            nextNodeIdValue = scale.nodeCount + 1L,
            nextEdgeIdValue = scale.edgeCount + 1L,
            canvasAppearance = CanvasAppearance(
                paperPreset = CanvasPaperPreset.WarmWhite,
                showGrid = true,
                showAxes = true,
            ),
        )
        val project = ProjectBoardSnapshot(
            project = ProjectMetadata(
                id = ProjectId("m9-baseline-project-${scale.nodeCount}"),
                name = "M9 ${scale.nodeCount} 节点固定基准",
                createdAtEpochMillis = FixedTimestampEpochMillis,
                updatedAtEpochMillis = FixedTimestampEpochMillis,
                deletionState = ProjectDeletionState.Active,
                manualSortPosition = scale.ordinal.toLong(),
                thumbnailRevision = 1L,
            ),
            board = board,
        )
        return M9LargeGraphFixture(scale = scale, project = project, nodeBoundsWorld = bounds)
    }

    private fun buildDirectedPairs(
        scale: M9GraphScale,
        random: SplitMix64,
    ): List<DirectedPair> {
        val pairs = LinkedHashSet<DirectedPair>(scale.edgeCount * 4 / 3)
        repeat(scale.nodeCount) { source ->
            pairs += DirectedPair(source, (source + 1) % scale.nodeCount)
        }
        repeat(scale.nodeCount / 4) { source ->
            pairs += DirectedPair((source + 1) % scale.nodeCount, source)
        }
        while (pairs.size < scale.edgeCount) {
            val source = random.nextInt(scale.nodeCount)
            val target = (source + 1 + random.nextInt(scale.nodeCount - 1)) % scale.nodeCount
            pairs += DirectedPair(source, target)
        }
        return pairs.toList()
    }

    private fun curvedControlPoint(
        source: CanvasPoint,
        target: CanvasPoint,
        edgeIndex: Int,
    ): EdgeControlPoint? {
        val dx = target.x - source.x
        val dy = target.y - source.y
        val length = hypot(dx, dy)
        if (!length.isFinite() || length <= 0.0) return null
        val bend = 72.0 + (edgeIndex % 7) * 18.0
        val sign = if (edgeIndex % 2 == 0) 1.0 else -1.0
        return EdgeControlPoint(
            CanvasPoint(
                x = (source.x + target.x) / 2.0 - dy / length * bend * sign,
                y = (source.y + target.y) / 2.0 + dx / length * bend * sign,
            ),
        )
    }

    private fun buildNarrativeText(
        marker: String,
        hanCharacterCount: Int,
        corpusOffset: Int,
    ): String = buildString(marker.length + hanCharacterCount + hanCharacterCount / ParagraphHanCharacters) {
        append(marker)
        append('\n')
        repeat(hanCharacterCount) { index ->
            if (index > 0 && index % ParagraphHanCharacters == 0) append('\n')
            append(NarrativeCorpus[(corpusOffset + index) % NarrativeCorpus.length])
        }
    }

    private fun estimatedNodeHeightWorld(widthWorld: Double, hanCharacterCount: Int): Double {
        val charactersPerLine = max(8, ((widthWorld - 24.0) / EstimatedCharacterWidthWorld).toInt())
        val wrappedLines = (hanCharacterCount + charactersPerLine - 1) / charactersPerLine
        val explicitBreaks = (hanCharacterCount - 1) / ParagraphHanCharacters
        return EstimatedVerticalPaddingWorld + (wrappedLines + explicitBreaks) * EstimatedLineHeightWorld
    }
}

private data class DirectedPair(
    val sourceIndex: Int,
    val targetIndex: Int,
)

/** Small fixed algorithm so fixture output does not depend on Kotlin Random implementation changes. */
private class SplitMix64(seed: Long) {
    private var state = seed

    fun nextInt(bound: Int): Int {
        require(bound > 0)
        state += -7046029254386353131L
        var value = state
        value = (value xor (value ushr 30)) * -4658895280553007687L
        value = (value xor (value ushr 27)) * -7723592293110705685L
        value = value xor (value ushr 31)
        return ((value ushr 1) % bound.toLong()).toInt()
    }
}

private const val RegularNodeHanCharacters = 184
private const val LongNodeHanCharacters = 600
private const val LongNodeInterval = 25
private const val DetailNoteHanCharacters = 72
private const val DetailNoteInterval = 4
private const val EmptyRelationshipInterval = 5
private const val CurvedEdgeInterval = 3
private const val ParagraphHanCharacters = 92
private const val HorizontalSpacingWorld = 480.0
private const val VerticalSpacingWorld = 1_600.0
private const val EstimatedCharacterWidthWorld = 17.0
private const val EstimatedLineHeightWorld = 24.0
private const val EstimatedVerticalPaddingWorld = 48.0
private const val FixedTimestampEpochMillis = 1_725_000_000_000L

private const val NarrativeCorpus =
    "夜色沿着旧城屋檐缓慢沉落主角在雨声中重新审视未寄出的信件远处钟声提醒众人计划已经偏离原先轨道" +
        "伙伴隐藏的动机逐渐浮现旧日承诺与眼前选择彼此冲突线索在沉默对话和细微动作之间交织" +
        "当门再次打开所有人物都必须决定继续追问真相还是保护尚未破碎的关系故事因此转向新的分支"
