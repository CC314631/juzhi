package com.pulenge.plotcanvas.performance

import com.pulenge.plotcanvas.canvas.CanvasPoint
import com.pulenge.plotcanvas.editor.CommandManager
import com.pulenge.plotcanvas.editor.EditorState
import com.pulenge.plotcanvas.editor.edgePathBetween
import com.pulenge.plotcanvas.exchange.JUZHI_MAX_IMPORT_BYTES
import com.pulenge.plotcanvas.exchange.JuzhiProjectCodec
import com.pulenge.plotcanvas.testing.M9GraphScale
import com.pulenge.plotcanvas.testing.M9LargeGraphFixture
import com.pulenge.plotcanvas.testing.M9LargeGraphFixtureFactory
import com.pulenge.plotcanvas.testing.fixtureFingerprint
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Locale
import kotlin.system.measureNanoTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Repeatable baseline collector. Timing values are observations, never pass/fail thresholds. */
class M9BaselineBenchmarkTest {
    @Test
    fun collectUnoptimizedBaseline() {
        val runtime = Runtime.getRuntime()
        println(
            listOf(
                "M9_BASELINE_ENV",
                "java=${property("java.version")}",
                "vm=${property("java.vm.name")}",
                "os=${property("os.name")}",
                "arch=${property("os.arch")}",
                "processors=${runtime.availableProcessors()}",
                "max_heap_mib=${runtime.maxMemory() / MEBIBYTE}",
                "fixed_seed=${M9LargeGraphFixtureFactory.FixedSeed}",
            ).joinToString("|"),
        )

        requestedScales().forEach { scale ->
            var fixture: M9LargeGraphFixture? = null
            val constructNanos = measureNanoTime {
                fixture = M9LargeGraphFixtureFactory.create(scale)
            }
            val data = requireNotNull(fixture)

            var initialState: EditorState? = null
            val validateStateNanos = measureNanoTime {
                initialState = data.project.board.validatedEditorState()
            }
            val baselineState = requireNotNull(initialState)

            var gestureState = baselineState
            val gestureNanos = measureNanoTime {
                repeat(GestureSamples) { sample ->
                    gestureState = gestureState.applyCanvasGesture(
                        screenFocus = CanvasPoint(540.0, 960.0),
                        pan = CanvasPoint(1.25 + sample * 0.01, -0.75),
                        zoomFactor = if (sample % 2 == 0) 1.002 else 0.998,
                    )
                }
            }

            var updatedState = baselineState
            val updateTarget = baselineState.nodes[baselineState.nodes.size / 2].id
            val updateNanos = measureNanoTime {
                repeat(UpdateSamples) {
                    updatedState = updatedState.moveNodeByWorldDelta(
                        nodeId = updateTarget,
                        worldDelta = CanvasPoint(0.25, -0.125),
                    )
                }
            }

            val oneUpdatedState = baselineState.moveNodeByWorldDelta(
                nodeId = updateTarget,
                worldDelta = CanvasPoint(1.0, -1.0),
            )
            var manager: CommandManager? = null
            val historyCommitNanos = measureNanoTime {
                manager = CommandManager.start(baselineState).commit(oneUpdatedState)
            }
            assertEquals(1, requireNotNull(manager).undoCount)

            var validGeometryCount = 0
            val geometryNanos = measureNanoTime {
                data.project.board.edges.forEach { edge ->
                    if (edgePathBetween(
                            source = requireNotNull(data.nodeBoundsWorld[edge.sourceNodeId]),
                            target = requireNotNull(data.nodeBoundsWorld[edge.targetNodeId]),
                            controlPoint = edge.controlPoint,
                        ) != null
                    ) {
                        validGeometryCount++
                    }
                }
            }
            assertEquals(scale.edgeCount, validGeometryCount)

            var encoded: String? = null
            val encodeNanos = measureNanoTime {
                encoded = JuzhiProjectCodec.encode(data.project)
            }
            val encodedBytes = requireNotNull(encoded).toByteArray(StandardCharsets.UTF_8)
            var roundTrip = "oversize"
            var decodeNanos = 0L
            if (encodedBytes.size <= JUZHI_MAX_IMPORT_BYTES) {
                decodeNanos = measureNanoTime {
                    val decoded = JuzhiProjectCodec.decode(encodedBytes)
                    assertEquals(data.project.project.name, decoded.name)
                    assertEquals(data.project.board.nodes, decoded.board.nodes)
                    assertEquals(data.project.board.edges, decoded.board.edges)
                    assertEquals(data.project.board.canvasTransform, decoded.board.canvasTransform)
                    assertEquals(data.project.board.canvasAppearance, decoded.board.canvasAppearance)
                }
                roundTrip = "ok"
            }

            assertTrue(gestureState.canvasTransform != baselineState.canvasTransform)
            assertTrue(updatedState.nodes != baselineState.nodes)
            println(
                listOf(
                    "M9_BASELINE",
                    "scale=${scale.name}",
                    "nodes=${scale.nodeCount}",
                    "edges=${scale.edgeCount}",
                    "fingerprint=${fixtureFingerprint(data)}",
                    "construct_ms=${millis(constructNanos)}",
                    "state_validate_ms=${millis(validateStateNanos)}",
                    "gesture_samples=$GestureSamples",
                    "gesture_total_ms=${millis(gestureNanos)}",
                    "gesture_ms_per_sample=${millis(gestureNanos.toDouble() / GestureSamples)}",
                    "node_update_samples=$UpdateSamples",
                    "node_update_total_ms=${millis(updateNanos)}",
                    "node_update_ms_per_sample=${millis(updateNanos.toDouble() / UpdateSamples)}",
                    "history_commit_ms=${millis(historyCommitNanos)}",
                    "edge_geometry_ms=${millis(geometryNanos)}",
                    "codec_bytes=${encodedBytes.size}",
                    "codec_mib=${decimal(encodedBytes.size.toDouble() / MEBIBYTE.toDouble())}",
                    "codec_limit_bytes=$JUZHI_MAX_IMPORT_BYTES",
                    "codec_encode_ms=${millis(encodeNanos)}",
                    "codec_decode_ms=${millis(decodeNanos)}",
                    "codec_round_trip=$roundTrip",
                    "codec_sha256=${sha256(encodedBytes)}",
                ).joinToString("|"),
            )
        }
    }
}

private fun requestedScales(): List<M9GraphScale> {
    val requested = System.getProperty("m9.baseline.scales")?.trim().orEmpty()
    if (requested.isEmpty()) return M9GraphScale.entries
    val names = requested.split(',').map(String::trim).filter(String::isNotEmpty).toSet()
    return M9GraphScale.entries.filter { it.name in names }.also { scales ->
        require(scales.size == names.size) {
            "Unknown scale in m9.baseline.scales=$requested; expected ${M9GraphScale.entries.joinToString { it.name }}"
        }
    }
}

private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
    .digest(bytes)
    .joinToString(separator = "") { byte -> "%02x".format(byte) }

private fun property(name: String): String = System.getProperty(name).orEmpty().replace('|', '_')

private fun millis(nanos: Long): String = millis(nanos.toDouble())

private fun millis(nanos: Double): String = decimal(nanos / 1_000_000.0)

private fun decimal(value: Double): String = String.format(Locale.ROOT, "%.3f", value)

private const val GestureSamples = 12
private const val UpdateSamples = 8
private const val MEBIBYTE = 1024L * 1024L
