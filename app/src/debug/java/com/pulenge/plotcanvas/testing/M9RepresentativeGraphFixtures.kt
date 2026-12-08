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

/**
 * A content-equivalent story-board profile kept separate from the adversarial global-edge fixture.
 * Chapters surround the world origin; each chapter contains branch/merge lanes and mostly local
 * relationships, while exactly ten percent of all relationships cross chapter boundaries whenever
 * more than one chapter exists.
 */
object M9RepresentativeGraphFixtureFactory {
    const val FixedSeed: Long = 0x4D39_5354_4F52_5931L
    const val NodesPerChapter: Int = 100
    const val CrossChapterEdgeDivisor: Int = 10

    fun create(scale: M9GraphScale): M9LargeGraphFixture {
        require(scale.nodeCount % NodesPerChapter == 0)
        val random = RepresentativeSplitMix64(FixedSeed xor scale.nodeCount.toLong())
        val chapterCount = scale.nodeCount / NodesPerChapter
        val chapterColumns = ceil(sqrt(chapterCount.toDouble())).toInt()
        val chapterRows = (chapterCount + chapterColumns - 1) / chapterColumns
        val nodes = ArrayList<PlotNode>(scale.nodeCount)
        val bounds = LinkedHashMap<PlotNodeId, WorldRect>(scale.nodeCount * 4 / 3)

        repeat(scale.nodeCount) { index ->
            val chapter = index / NodesPerChapter
            val localIndex = index % NodesPerChapter
            val step = localIndex / LanesPerChapter
            val lane = localIndex % LanesPerChapter
            val chapterColumn = chapter % chapterColumns
            val chapterRow = chapter / chapterColumns
            val chapterCenterX =
                (chapterColumn - (chapterColumns - 1) / 2.0) * ChapterHorizontalPitchWorld
            val chapterCenterY =
                (chapterRow - (chapterRows - 1) / 2.0) * ChapterVerticalPitchWorld
            val widthWorld = RepresentativeNodeWidths[random.nextInt(RepresentativeNodeWidths.size)]
            val centerX = chapterCenterX +
                (step - (StepsPerChapter - 1) / 2.0) * LocalHorizontalSpacingWorld +
                random.nextInt(61) - 30.0
            val centerY = chapterCenterY +
                (lane - (LanesPerChapter - 1) / 2.0) * LocalVerticalSpacingWorld +
                branchOffsetWorld(step, lane) +
                random.nextInt(81) - 40.0
            val hanCharacterCount = if ((index + 1) % LongNodeInterval == 0) {
                LongNodeHanCharacters
            } else {
                RegularNodeHanCharacters
            }
            val text = representativeNarrativeText(
                marker = "[C${(chapter + 1).toString().padStart(3, '0')}-" +
                    "${(localIndex + 1).toString().padStart(3, '0')}]",
                hanCharacterCount = hanCharacterCount,
                corpusOffset = random.nextInt(RepresentativeNarrativeCorpus.length),
            )
            val estimatedHeight = representativeNodeHeightWorld(widthWorld, hanCharacterCount)
            val topLeft = CanvasPoint(
                x = centerX - widthWorld / 2.0,
                y = centerY - estimatedHeight / 2.0,
            )
            val id = PlotNodeId(index + 1L)
            val node = PlotNode(
                id = id,
                topLeftWorld = topLeft,
                text = text,
                widthWorld = widthWorld,
            )
            nodes += node
            bounds[id] = WorldRect(
                left = topLeft.x,
                top = topLeft.y,
                right = topLeft.x + widthWorld,
                bottom = topLeft.y + estimatedHeight,
            )
        }

        val pairs = representativeDirectedPairs(scale, chapterCount, random)
        val edges = pairs.mapIndexed { index, pair ->
            val sourceId = PlotNodeId(pair.sourceIndex + 1L)
            val targetId = PlotNodeId(pair.targetIndex + 1L)
            val source = requireNotNull(bounds[sourceId]).center
            val target = requireNotNull(bounds[targetId]).center
            val controlPoint = if (index % CurvedEdgeInterval == 0) {
                representativeControlPoint(source, target, index)
            } else {
                null
            }
            val detailNote = if (index % DetailNoteInterval == 0) {
                representativeNarrativeText(
                    marker = "[关系备注-${(index + 1).toString().padStart(5, '0')}]",
                    hanCharacterCount = DetailNoteHanCharacters,
                    corpusOffset = random.nextInt(RepresentativeNarrativeCorpus.length),
                )
            } else {
                ""
            }
            PlotEdge(
                id = PlotEdgeId(index + 1L),
                sourceNodeId = sourceId,
                targetNodeId = targetId,
                controlPoint = controlPoint,
                color = PlotEdgeColor.entries[index % PlotEdgeColor.entries.size],
                relationshipText = if (index % EmptyRelationshipInterval == 0) {
                    ""
                } else {
                    "章节推进 ${index + 1}"
                },
                detailNote = detailNote,
                noteAnchor = detailNote.takeIf(String::isNotEmpty)?.let {
                    EdgeNoteAnchor(0.12 + (index % 76) * 0.01)
                },
            )
        }

        val board = BoardSnapshot(
            boardId = BoardId("m9-representative-board-${scale.nodeCount}"),
            nodes = nodes,
            edges = edges,
            canvasTransform = CanvasTransform(
                offset = CanvasPoint(720.0, 1_300.0),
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
        return M9LargeGraphFixture(
            scale = scale,
            project = ProjectBoardSnapshot(
                project = ProjectMetadata(
                    id = ProjectId("m9-representative-project-${scale.nodeCount}"),
                    name = "M9 ${scale.nodeCount} 节点剧情代表图",
                    createdAtEpochMillis = FixedTimestampEpochMillis,
                    updatedAtEpochMillis = FixedTimestampEpochMillis,
                    deletionState = ProjectDeletionState.Active,
                    manualSortPosition = scale.ordinal.toLong(),
                    thumbnailRevision = 1L,
                ),
                board = board,
            ),
            nodeBoundsWorld = bounds,
        )
    }

    private fun representativeDirectedPairs(
        scale: M9GraphScale,
        chapterCount: Int,
        random: RepresentativeSplitMix64,
    ): List<RepresentativeDirectedPair> {
        val crossChapterEdges = if (chapterCount > 1) {
            scale.edgeCount / CrossChapterEdgeDivisor
        } else {
            0
        }
        val localTarget = scale.edgeCount - crossChapterEdges
        val pairs = LinkedHashSet<RepresentativeDirectedPair>(scale.edgeCount * 4 / 3)

        repeat(chapterCount) { chapter ->
            val chapterStart = chapter * NodesPerChapter
            repeat(LanesPerChapter) { lane ->
                repeat(StepsPerChapter - 1) { step ->
                    pairs += RepresentativeDirectedPair(
                        sourceIndex = chapterStart + step * LanesPerChapter + lane,
                        targetIndex = chapterStart + (step + 1) * LanesPerChapter + lane,
                    )
                }
            }
            repeat(StepsPerChapter - 1) { step ->
                val sourceLane = step % LanesPerChapter
                val targetLane = (sourceLane + 1 + step % (LanesPerChapter - 1)) % LanesPerChapter
                pairs += RepresentativeDirectedPair(
                    sourceIndex = chapterStart + step * LanesPerChapter + sourceLane,
                    targetIndex = chapterStart + (step + 1) * LanesPerChapter + targetLane,
                )
            }
        }

        while (pairs.size < localTarget) {
            val chapter = random.nextInt(chapterCount)
            val chapterStart = chapter * NodesPerChapter
            val sourceLocal = random.nextInt(NodesPerChapter)
            val sourceStep = sourceLocal / LanesPerChapter
            val sourceLane = sourceLocal % LanesPerChapter
            val forward = sourceStep < StepsPerChapter - 3 || random.nextInt(4) != 0
            val stepDelta = 1 + random.nextInt(3)
            val targetStep = if (forward) {
                minOf(StepsPerChapter - 1, sourceStep + stepDelta)
            } else {
                maxOf(0, sourceStep - stepDelta)
            }
            var targetLane = (sourceLane + random.nextInt(3) - 1)
                .coerceIn(0, LanesPerChapter - 1)
            if (targetStep == sourceStep && targetLane == sourceLane) {
                targetLane = (sourceLane + 1) % LanesPerChapter
            }
            pairs += RepresentativeDirectedPair(
                sourceIndex = chapterStart + sourceLocal,
                targetIndex = chapterStart + targetStep * LanesPerChapter + targetLane,
            )
        }

        while (pairs.size < scale.edgeCount) {
            val sourceChapter = random.nextInt(chapterCount)
            val targetChapter = (sourceChapter + 1 + random.nextInt(chapterCount - 1)) % chapterCount
            val sourceLocal = random.nextInt(NodesPerChapter)
            val sourceStep = sourceLocal / LanesPerChapter
            val sourceLane = sourceLocal % LanesPerChapter
            val targetStep = (sourceStep + random.nextInt(7) - 3).coerceIn(0, StepsPerChapter - 1)
            val targetLane = (sourceLane + random.nextInt(LanesPerChapter)) % LanesPerChapter
            pairs += RepresentativeDirectedPair(
                sourceIndex = sourceChapter * NodesPerChapter + sourceLocal,
                targetIndex = targetChapter * NodesPerChapter +
                    targetStep * LanesPerChapter + targetLane,
            )
        }
        return pairs.toList()
    }

    private fun branchOffsetWorld(step: Int, lane: Int): Double {
        val phase = (step % 6) - 2.5
        val direction = when {
            lane < LanesPerChapter / 2 -> -1.0
            lane > LanesPerChapter / 2 -> 1.0
            else -> 0.0
        }
        return phase * direction * 34.0
    }

    private fun representativeControlPoint(
        source: CanvasPoint,
        target: CanvasPoint,
        edgeIndex: Int,
    ): EdgeControlPoint? {
        val dx = target.x - source.x
        val dy = target.y - source.y
        val length = hypot(dx, dy)
        if (!length.isFinite() || length <= 0.0) return null
        val bend = minOf(900.0, 90.0 + length * 0.04 + (edgeIndex % 5) * 18.0)
        val sign = if (edgeIndex % 2 == 0) 1.0 else -1.0
        return EdgeControlPoint(
            CanvasPoint(
                x = (source.x + target.x) / 2.0 - dy / length * bend * sign,
                y = (source.y + target.y) / 2.0 + dx / length * bend * sign,
            ),
        )
    }

    private fun representativeNarrativeText(
        marker: String,
        hanCharacterCount: Int,
        corpusOffset: Int,
    ): String = buildString(marker.length + hanCharacterCount + 4) {
        append(marker)
        append('\n')
        repeat(hanCharacterCount) { index ->
            if (index > 0 && index % ParagraphHanCharacters == 0) append('\n')
            append(RepresentativeNarrativeCorpus[(corpusOffset + index) % RepresentativeNarrativeCorpus.length])
        }
    }

    private fun representativeNodeHeightWorld(
        widthWorld: Double,
        hanCharacterCount: Int,
    ): Double {
        val charactersPerLine = max(
            8,
            ((widthWorld - EstimatedHorizontalPaddingWorld) / EstimatedCharacterWidthWorld).toInt(),
        )
        val wrappedLines = (hanCharacterCount + charactersPerLine - 1) / charactersPerLine
        val explicitBreaks = (hanCharacterCount - 1) / ParagraphHanCharacters
        return EstimatedVerticalPaddingWorld +
            (wrappedLines + explicitBreaks) * EstimatedLineHeightWorld
    }
}

private data class RepresentativeDirectedPair(
    val sourceIndex: Int,
    val targetIndex: Int,
)

private class RepresentativeSplitMix64(seed: Long) {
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

private val RepresentativeNodeWidths = doubleArrayOf(420.0, 480.0, 540.0, 600.0)
private const val StepsPerChapter = 20
private const val LanesPerChapter = 5
private const val LocalHorizontalSpacingWorld = 920.0
private const val LocalVerticalSpacingWorld = 820.0
private const val ChapterHorizontalPitchWorld = 21_000.0
private const val ChapterVerticalPitchWorld = 7_200.0
private const val RegularNodeHanCharacters = 184
private const val LongNodeHanCharacters = 600
private const val LongNodeInterval = 25
private const val DetailNoteHanCharacters = 72
private const val DetailNoteInterval = 5
private const val EmptyRelationshipInterval = 5
private const val CurvedEdgeInterval = 4
private const val ParagraphHanCharacters = 92
private const val EstimatedHorizontalPaddingWorld = 48.0
private const val EstimatedCharacterWidthWorld = 17.0
private const val EstimatedLineHeightWorld = 24.0
private const val EstimatedVerticalPaddingWorld = 48.0
private const val FixedTimestampEpochMillis = 1_725_000_000_000L

private const val RepresentativeNarrativeCorpus =
    "主角沿着章节线索追查旧案伙伴在分岔处提出另一种解释两条行动路线随后汇聚到同一个关键抉择" +
        "人物关系因隐瞒和承诺不断变化伏笔在对话与场景细节中逐步显现新的证据迫使众人重新评估立场" +
        "支线事件回应前文冲突并推动下一章目标每次选择都保留后果直到最终节点完成情节上的收束"

