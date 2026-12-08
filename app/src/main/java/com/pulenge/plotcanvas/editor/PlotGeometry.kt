package com.pulenge.plotcanvas.editor

import com.pulenge.plotcanvas.canvas.CanvasPoint
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

data class WorldRect(
    val left: Double,
    val top: Double,
    val right: Double,
    val bottom: Double,
) {
    val isValid: Boolean
        get() = left.isFinite() && top.isFinite() && right.isFinite() &&
            bottom.isFinite() && right > left && bottom > top

    val width: Double
        get() = right - left

    val height: Double
        get() = bottom - top

    val center: CanvasPoint
        get() = CanvasPoint(
            x = (left + right) / 2.0,
            y = (top + bottom) / 2.0,
        )

    fun contains(point: CanvasPoint): Boolean =
        isValid && point.isFinite && point.x in left..right && point.y in top..bottom

    fun intersects(other: WorldRect, clearanceWorld: Double = 0.0): Boolean {
        if (!isValid || !other.isValid || !clearanceWorld.isFinite() || clearanceWorld < 0.0) {
            return false
        }
        return left < other.right + clearanceWorld &&
            right + clearanceWorld > other.left &&
            top < other.bottom + clearanceWorld &&
            bottom + clearanceWorld > other.top
    }
}

enum class PlotDirection {
    Up,
    Right,
    Down,
    Left,
}

data class LineSegment(
    val start: CanvasPoint,
    val end: CanvasPoint,
) {
    val isFinite: Boolean
        get() = start.isFinite && end.isFinite

    val length: Double
        get() = hypot(end.x - start.x, end.y - start.y)
}

data class StraightEdgeGeometry(
    val segment: LineSegment,
    val directionToTarget: CanvasPoint,
)

data class QuadraticBezier(
    val start: CanvasPoint,
    val control: CanvasPoint,
    val end: CanvasPoint,
) {
    val isFinite: Boolean
        get() = start.isFinite && control.isFinite && end.isFinite
}

data class QuadraticEdgeGeometry(
    val curve: QuadraticBezier,
    val directionToTarget: CanvasPoint,
)

sealed interface EdgePathGeometry {
    val start: CanvasPoint
    val end: CanvasPoint

    data class Straight(val segment: LineSegment) : EdgePathGeometry {
        override val start: CanvasPoint get() = segment.start
        override val end: CanvasPoint get() = segment.end
    }

    data class Quadratic(val curve: QuadraticBezier) : EdgePathGeometry {
        override val start: CanvasPoint get() = curve.start
        override val end: CanvasPoint get() = curve.end
    }
}

data class ArrowHead(
    val tip: CanvasPoint,
    val left: CanvasPoint,
    val right: CanvasPoint,
)

data class EdgeHitCandidate(
    val edgeId: PlotEdgeId,
    val segment: LineSegment,
    val quadraticControl: CanvasPoint? = null,
)

data class DirectionalPlacement(
    val topLeftWorld: CanvasPoint,
    val slot: Int,
)

data class PathProjection(
    val progress: Double,
    val pointWorld: CanvasPoint,
    val distanceWorld: Double,
)

data class EdgeInsertionGeometry(
    val centerWorld: CanvasPoint,
    val firstControlPoint: EdgeControlPoint?,
    val secondControlPoint: EdgeControlPoint?,
)

private data class ParameterizedLineSegment(
    val segment: LineSegment,
    val startParameter: Double,
    val endParameter: Double,
)

fun nodeWorldRect(node: PlotNode, heightWorld: Double): WorldRect? {
    if (!heightWorld.isFinite() || heightWorld <= 0.0) return null
    val rect = WorldRect(
        left = node.topLeftWorld.x,
        top = node.topLeftWorld.y,
        right = node.topLeftWorld.x + node.widthWorld,
        bottom = node.topLeftWorld.y + heightWorld,
    )
    return rect.takeIf { it.isValid }
}

fun boundaryPointToward(rect: WorldRect, toward: CanvasPoint): CanvasPoint? {
    if (!rect.isValid || !toward.isFinite) return null
    val center = rect.center
    val dx = toward.x - center.x
    val dy = toward.y - center.y
    if (!dx.isFinite() || !dy.isFinite() || (dx == 0.0 && dy == 0.0)) return null

    val halfWidth = rect.width / 2.0
    val halfHeight = rect.height / 2.0
    val scaleToBoundary = 1.0 / max(abs(dx) / halfWidth, abs(dy) / halfHeight)
    if (!scaleToBoundary.isFinite() || scaleToBoundary <= 0.0) return null

    return CanvasPoint(
        x = center.x + dx * scaleToBoundary,
        y = center.y + dy * scaleToBoundary,
    ).takeIf { it.isFinite }
}

fun straightEdgeBetween(
    source: WorldRect,
    target: WorldRect,
    minLengthWorld: Double = DEFAULT_MIN_EDGE_LENGTH_WORLD,
): StraightEdgeGeometry? {
    if (!source.isValid || !target.isValid || !minLengthWorld.isFinite() || minLengthWorld < 0.0) {
        return null
    }
    if (source.intersects(target)) return null

    val start = boundaryPointToward(source, target.center) ?: return null
    val end = boundaryPointToward(target, source.center) ?: return null
    val segment = LineSegment(start = start, end = end)
    val length = segment.length
    if (!length.isFinite() || length <= minLengthWorld) return null

    val direction = CanvasPoint(
        x = (end.x - start.x) / length,
        y = (end.y - start.y) / length,
    )
    return if (direction.isFinite) {
        StraightEdgeGeometry(segment = segment, directionToTarget = direction)
    } else {
        null
    }
}

fun edgePathBetween(
    source: WorldRect,
    target: WorldRect,
    controlPoint: EdgeControlPoint?,
): Pair<EdgePathGeometry, CanvasPoint>? {
    if (controlPoint == null) {
        val straight = straightEdgeBetween(source, target) ?: return null
        return EdgePathGeometry.Straight(straight.segment) to straight.directionToTarget
    }
    val curved = quadraticEdgeBetween(
        source = source,
        target = target,
        controlPointWorld = controlPoint.positionWorld,
    ) ?: return null
    return EdgePathGeometry.Quadratic(curved.curve) to curved.directionToTarget
}

fun quadraticEdgeBetween(
    source: WorldRect,
    target: WorldRect,
    controlPointWorld: CanvasPoint,
): QuadraticEdgeGeometry? {
    if (!source.isValid || !target.isValid || !controlPointWorld.isFinite ||
        source.intersects(target)
    ) return null
    val fullCurve = QuadraticBezier(
        start = source.center,
        control = controlPointWorld,
        end = target.center,
    )
    if (!fullCurve.isFinite) return null
    val (sourceExit, targetEntry) = quadraticClipParameters(fullCurve, source, target)
        ?: return null

    val clipped = quadraticSubcurve(fullCurve, sourceExit, targetEntry) ?: return null
    val tangent = normalizedDirection(quadraticDerivativeAt(fullCurve, targetEntry))
        ?: normalizedDirection(clipped.end - clipped.control)
        ?: return null
    return QuadraticEdgeGeometry(curve = clipped, directionToTarget = tangent)
}

fun quadraticPointAt(curve: QuadraticBezier, parameter: Double): CanvasPoint {
    if (!curve.isFinite || !parameter.isFinite()) return CanvasPoint(Double.NaN, Double.NaN)
    val oneMinusT = 1.0 - parameter
    return CanvasPoint(
        x = oneMinusT * oneMinusT * curve.start.x +
            2.0 * oneMinusT * parameter * curve.control.x +
            parameter * parameter * curve.end.x,
        y = oneMinusT * oneMinusT * curve.start.y +
            2.0 * oneMinusT * parameter * curve.control.y +
            parameter * parameter * curve.end.y,
    )
}

fun quadraticDerivativeAt(curve: QuadraticBezier, parameter: Double): CanvasPoint {
    if (!curve.isFinite || !parameter.isFinite()) return CanvasPoint(Double.NaN, Double.NaN)
    return CanvasPoint(
        x = 2.0 * (1.0 - parameter) * (curve.control.x - curve.start.x) +
            2.0 * parameter * (curve.end.x - curve.control.x),
        y = 2.0 * (1.0 - parameter) * (curve.control.y - curve.start.y) +
            2.0 * parameter * (curve.end.y - curve.control.y),
    )
}

fun pointOnEdgePath(path: EdgePathGeometry, progress: Double): CanvasPoint? {
    if (!progress.isFinite() || progress !in 0.0..1.0) return null
    val point = when (path) {
        is EdgePathGeometry.Straight -> CanvasPoint(
            x = path.segment.start.x + (path.segment.end.x - path.segment.start.x) * progress,
            y = path.segment.start.y + (path.segment.end.y - path.segment.start.y) * progress,
        )
        is EdgePathGeometry.Quadratic -> quadraticPointAt(path.curve, progress)
    }
    return point.takeIf(CanvasPoint::isFinite)
}

fun tangentOnEdgePath(path: EdgePathGeometry, progress: Double): CanvasPoint? {
    if (!progress.isFinite() || progress !in 0.0..1.0) return null
    val tangent = when (path) {
        is EdgePathGeometry.Straight -> path.segment.end - path.segment.start
        is EdgePathGeometry.Quadratic -> quadraticDerivativeAt(path.curve, progress)
    }
    return normalizedDirection(tangent)
}

fun closestProgressOnEdgePath(
    pointWorld: CanvasPoint,
    path: EdgePathGeometry,
    flatnessWorld: Double,
    minProgress: Double = MIN_EDGE_NOTE_PROGRESS,
    maxProgress: Double = MAX_EDGE_NOTE_PROGRESS,
    maxDepth: Int = DEFAULT_QUADRATIC_MAX_DEPTH,
): PathProjection? {
    if (!pointWorld.isFinite || !flatnessWorld.isFinite() || flatnessWorld <= 0.0 ||
        !minProgress.isFinite() || !maxProgress.isFinite() ||
        minProgress < 0.0 || maxProgress > 1.0 || minProgress > maxProgress ||
        maxDepth !in 0..MAX_PROJECTION_DEPTH
    ) return null

    if (path is EdgePathGeometry.Straight) {
        if (!path.segment.isFinite || path.segment.length <= DEFAULT_MIN_EDGE_LENGTH_WORLD) {
            return null
        }
        val progress = projectionParameter(pointWorld, path.segment).coerceIn(
            minProgress,
            maxProgress,
        )
        val projected = pointOnEdgePath(path, progress) ?: return null
        return PathProjection(
            progress = progress,
            pointWorld = projected,
            distanceWorld = hypot(pointWorld.x - projected.x, pointWorld.y - projected.y),
        )
    }

    val curve = (path as EdgePathGeometry.Quadratic).curve
    if (!curve.isFinite) return null
    val segments = mutableListOf<ParameterizedLineSegment>()
    fun flatten(current: QuadraticBezier, start: Double, end: Double, depth: Int) {
        val chord = LineSegment(current.start, current.end)
        val flatness = pointToSegmentDistance(current.control, chord)
        if (depth >= maxDepth || flatness <= flatnessWorld) {
            segments += ParameterizedLineSegment(chord, start, end)
            return
        }
        val (left, right) = splitQuadratic(current)
        val midpoint = (start + end) / 2.0
        flatten(left, start, midpoint, depth + 1)
        flatten(right, midpoint, end, depth + 1)
    }
    flatten(curve, 0.0, 1.0, 0)
    if (segments.isEmpty()) return null

    var bestProgress = minProgress
    var bestDistance = Double.POSITIVE_INFINITY
    var bestIntervalStart = minProgress
    var bestIntervalEnd = maxProgress

    fun consider(progress: Double, intervalStart: Double, intervalEnd: Double) {
        val clamped = progress.coerceIn(minProgress, maxProgress)
        val candidate = quadraticPointAt(curve, clamped)
        if (!candidate.isFinite) return
        val distance = hypot(pointWorld.x - candidate.x, pointWorld.y - candidate.y)
        if (distance < bestDistance) {
            bestProgress = clamped
            bestDistance = distance
            bestIntervalStart = max(minProgress, intervalStart)
            bestIntervalEnd = min(maxProgress, intervalEnd)
        }
    }

    segments.forEach { segment ->
        val local = projectionParameter(pointWorld, segment.segment)
        val progress = segment.startParameter +
            (segment.endParameter - segment.startParameter) * local
        consider(progress, segment.startParameter, segment.endParameter)
    }
    consider(minProgress, minProgress, minProgress)
    consider(maxProgress, maxProgress, maxProgress)
    if (!bestDistance.isFinite()) return null

    if (bestIntervalEnd > bestIntervalStart) {
        var low = bestIntervalStart
        var high = bestIntervalEnd
        repeat(PROJECTION_REFINEMENT_STEPS) {
            val third = (high - low) / 3.0
            val left = low + third
            val right = high - third
            val leftPoint = quadraticPointAt(curve, left)
            val rightPoint = quadraticPointAt(curve, right)
            val leftDistance = hypot(pointWorld.x - leftPoint.x, pointWorld.y - leftPoint.y)
            val rightDistance = hypot(pointWorld.x - rightPoint.x, pointWorld.y - rightPoint.y)
            if (leftDistance <= rightDistance) high = right else low = left
        }
        consider((low + high) / 2.0, bestIntervalStart, bestIntervalEnd)
    }

    val projected = quadraticPointAt(curve, bestProgress).takeIf(CanvasPoint::isFinite)
        ?: return null
    return PathProjection(bestProgress, projected, bestDistance)
}

fun splitQuadraticAt(
    curve: QuadraticBezier,
    parameter: Double,
): Pair<QuadraticBezier, QuadraticBezier>? {
    if (!curve.isFinite || !parameter.isFinite() || parameter <= 0.0 || parameter >= 1.0) {
        return null
    }
    val startControl = curve.start + (curve.control - curve.start) * parameter
    val controlEnd = curve.control + (curve.end - curve.control) * parameter
    val splitPoint = startControl + (controlEnd - startControl) * parameter
    val left = QuadraticBezier(curve.start, startControl, splitPoint)
    val right = QuadraticBezier(splitPoint, controlEnd, curve.end)
    return (left to right).takeIf { left.isFinite && right.isFinite }
}

fun edgeInsertionGeometry(
    source: WorldRect,
    target: WorldRect,
    controlPoint: EdgeControlPoint?,
): EdgeInsertionGeometry? {
    if (controlPoint == null) {
        val segment = straightEdgeBetween(source, target)?.segment ?: return null
        return EdgeInsertionGeometry(
            centerWorld = CanvasPoint(
                x = (segment.start.x + segment.end.x) / 2.0,
                y = (segment.start.y + segment.end.y) / 2.0,
            ),
            firstControlPoint = null,
            secondControlPoint = null,
        )
    }
    if (!source.isValid || !target.isValid || source.intersects(target)) return null
    val fullCurve = QuadraticBezier(source.center, controlPoint.positionWorld, target.center)
    val (sourceExit, targetEntry) = quadraticClipParameters(fullCurve, source, target)
        ?: return null
    val insertionParameter = (sourceExit + targetEntry) / 2.0
    val (first, second) = splitQuadraticAt(fullCurve, insertionParameter) ?: return null
    return EdgeInsertionGeometry(
        centerWorld = first.end,
        firstControlPoint = EdgeControlPoint(first.control),
        secondControlPoint = EdgeControlPoint(second.control),
    )
}

fun pointToQuadraticDistance(
    point: CanvasPoint,
    curve: QuadraticBezier,
    flatnessWorld: Double,
    maxDepth: Int = DEFAULT_QUADRATIC_MAX_DEPTH,
): Double {
    if (!point.isFinite || !curve.isFinite || !flatnessWorld.isFinite() ||
        flatnessWorld <= 0.0 || maxDepth < 0
    ) return Double.POSITIVE_INFINITY

    fun distanceTo(current: QuadraticBezier, depth: Int): Double {
        val chord = LineSegment(current.start, current.end)
        val flatness = pointToSegmentDistance(current.control, chord)
        if (depth >= maxDepth || flatness <= flatnessWorld) {
            return pointToSegmentDistance(point, chord)
        }
        val (left, right) = splitQuadratic(current)
        return min(distanceTo(left, depth + 1), distanceTo(right, depth + 1))
    }
    return distanceTo(curve, 0)
}

fun controlPointSnapsToStraight(
    controlPointWorld: CanvasPoint,
    sourceCenterWorld: CanvasPoint,
    targetCenterWorld: CanvasPoint,
    screenThresholdPx: Double,
    scale: Double,
): Boolean {
    val tolerance = worldHitTolerance(screenThresholdPx, scale) ?: return false
    if (!controlPointWorld.isFinite || !sourceCenterWorld.isFinite || !targetCenterWorld.isFinite) {
        return false
    }
    return pointToSegmentDistance(
        point = controlPointWorld,
        segment = LineSegment(sourceCenterWorld, targetCenterWorld),
    ) <= tolerance
}

fun arrowHeadFor(
    segment: LineSegment,
    length: Double,
    halfWidth: Double,
): ArrowHead? {
    if (!segment.isFinite || !length.isFinite() || length <= 0.0 ||
        !halfWidth.isFinite() || halfWidth <= 0.0
    ) {
        return null
    }
    val segmentLength = segment.length
    if (!segmentLength.isFinite() || segmentLength <= 0.0) return null

    return arrowHeadForDirection(
        tip = segment.end,
        directionToTarget = CanvasPoint(
            x = (segment.end.x - segment.start.x) / segmentLength,
            y = (segment.end.y - segment.start.y) / segmentLength,
        ),
        length = length,
        halfWidth = halfWidth,
    )
}

fun arrowHeadForDirection(
    tip: CanvasPoint,
    directionToTarget: CanvasPoint,
    length: Double,
    halfWidth: Double,
): ArrowHead? {
    if (!tip.isFinite || !length.isFinite() || length <= 0.0 ||
        !halfWidth.isFinite() || halfWidth <= 0.0
    ) return null
    val direction = normalizedDirection(directionToTarget) ?: return null
    val baseX = tip.x - direction.x * length
    val baseY = tip.y - direction.y * length
    val arrow = ArrowHead(
        tip = tip,
        left = CanvasPoint(x = baseX - direction.y * halfWidth, y = baseY + direction.x * halfWidth),
        right = CanvasPoint(x = baseX + direction.y * halfWidth, y = baseY - direction.x * halfWidth),
    )
    return arrow.takeIf { it.tip.isFinite && it.left.isFinite && it.right.isFinite }
}

fun pointToSegmentDistance(point: CanvasPoint, segment: LineSegment): Double {
    if (!point.isFinite || !segment.isFinite) return Double.POSITIVE_INFINITY
    val dx = segment.end.x - segment.start.x
    val dy = segment.end.y - segment.start.y
    val lengthSquared = dx * dx + dy * dy
    if (!lengthSquared.isFinite()) return Double.POSITIVE_INFINITY
    if (lengthSquared == 0.0) {
        return hypot(point.x - segment.start.x, point.y - segment.start.y)
    }

    val projection = (
        (point.x - segment.start.x) * dx +
            (point.y - segment.start.y) * dy
        ) / lengthSquared
    val t = projection.coerceIn(0.0, 1.0)
    return hypot(
        point.x - (segment.start.x + t * dx),
        point.y - (segment.start.y + t * dy),
    )
}

fun worldHitTolerance(screenTolerancePx: Double, scale: Double): Double? {
    if (!screenTolerancePx.isFinite() || screenTolerancePx <= 0.0 ||
        !scale.isFinite() || scale <= 0.0
    ) {
        return null
    }
    return (screenTolerancePx / scale).takeIf { it.isFinite() && it > 0.0 }
}

fun closestEdgeAtPoint(
    pointWorld: CanvasPoint,
    candidates: List<EdgeHitCandidate>,
    toleranceWorld: Double,
): PlotEdgeId? {
    if (!pointWorld.isFinite || !toleranceWorld.isFinite() || toleranceWorld <= 0.0) {
        return null
    }

    var bestId: PlotEdgeId? = null
    var bestDistance = Double.POSITIVE_INFINITY
    candidates.forEach { candidate ->
        val distance = candidate.quadraticControl?.let { control ->
            pointToQuadraticDistance(
                point = pointWorld,
                curve = QuadraticBezier(candidate.segment.start, control, candidate.segment.end),
                flatnessWorld = max(
                    toleranceWorld / 16.0,
                    MIN_QUADRATIC_FLATNESS_WORLD,
                ),
            )
        } ?: pointToSegmentDistance(pointWorld, candidate.segment)
        if (distance <= toleranceWorld && (
                distance < bestDistance ||
                    (distance == bestDistance &&
                        (bestId == null || candidate.edgeId.sessionValue < bestId!!.sessionValue))
                )
        ) {
            bestDistance = distance
            bestId = candidate.edgeId
        }
    }
    return bestId
}

data class BidirectionalControlPoints(
    val existing: EdgeControlPoint,
    val created: EdgeControlPoint,
)

fun defaultBidirectionalControlPoints(
    existingSourceCenter: CanvasPoint,
    existingTargetCenter: CanvasPoint,
): BidirectionalControlPoints? {
    val delta = existingTargetCenter - existingSourceCenter
    val distance = hypot(delta.x, delta.y)
    if (!distance.isFinite() || distance <= MIN_CENTER_DISTANCE_WORLD) return null
    val midpoint = CanvasPoint(
        x = (existingSourceCenter.x + existingTargetCenter.x) / 2.0,
        y = (existingSourceCenter.y + existingTargetCenter.y) / 2.0,
    )
    val normal = CanvasPoint(x = -delta.y / distance, y = delta.x / distance)
    val bend = (distance * DEFAULT_BIDIRECTIONAL_BEND_RATIO)
        .coerceIn(MIN_BIDIRECTIONAL_BEND_WORLD, MAX_BIDIRECTIONAL_BEND_WORLD)
    return BidirectionalControlPoints(
        existing = EdgeControlPoint(midpoint + normal * bend),
        created = EdgeControlPoint(midpoint - normal * bend),
    )
}

fun mirrorControlPointAcrossCenterLine(
    controlPoint: EdgeControlPoint,
    sourceCenter: CanvasPoint,
    targetCenter: CanvasPoint,
): EdgeControlPoint? {
    if (!sourceCenter.isFinite || !targetCenter.isFinite) return null
    val delta = targetCenter - sourceCenter
    val lengthSquared = delta.x * delta.x + delta.y * delta.y
    if (!lengthSquared.isFinite() || lengthSquared <= MIN_CENTER_DISTANCE_WORLD) return null
    val fromSource = controlPoint.positionWorld - sourceCenter
    val projection = (fromSource.x * delta.x + fromSource.y * delta.y) / lengthSquared
    val projected = sourceCenter + delta * projection
    val mirrored = projected * 2.0 - controlPoint.positionWorld
    return mirrored.takeIf { it.isFinite }?.let(::EdgeControlPoint)
}

fun signedDistanceFromCenterLine(
    point: CanvasPoint,
    sourceCenter: CanvasPoint,
    targetCenter: CanvasPoint,
): Double {
    if (!point.isFinite || !sourceCenter.isFinite || !targetCenter.isFinite) return Double.NaN
    val delta = targetCenter - sourceCenter
    val length = hypot(delta.x, delta.y)
    if (!length.isFinite() || length <= MIN_CENTER_DISTANCE_WORLD) return Double.NaN
    val fromSource = point - sourceCenter
    return (delta.x * fromSource.y - delta.y * fromSource.x) / length
}

private fun quadraticClipParameters(
    curve: QuadraticBezier,
    source: WorldRect,
    target: WorldRect,
): Pair<Double, Double>? {
    if (!curve.isFinite || !source.isValid || !target.isValid || source.intersects(target)) {
        return null
    }
    val sourceExit = rectangleBoundaryIntersections(curve, source)
        .sorted()
        .firstOrNull { parameter ->
            parameter < 1.0 && !source.contains(
                quadraticPointAt(curve, (parameter + PARAMETER_PROBE).coerceAtMost(1.0)),
            )
        } ?: return null
    val targetEntry = rectangleBoundaryIntersections(curve, target)
        .sortedDescending()
        .firstOrNull { parameter ->
            parameter > 0.0 && !target.contains(
                quadraticPointAt(curve, (parameter - PARAMETER_PROBE).coerceAtLeast(0.0)),
            )
        } ?: return null
    return (sourceExit to targetEntry).takeIf {
        targetEntry - sourceExit > MIN_PARAMETER_SPAN
    }
}

private fun rectangleBoundaryIntersections(
    curve: QuadraticBezier,
    rect: WorldRect,
): List<Double> {
    if (!curve.isFinite || !rect.isValid) return emptyList()
    val result = mutableListOf<Double>()

    fun addVertical(x: Double) {
        quadraticRoots(
            a = curve.start.x - 2.0 * curve.control.x + curve.end.x,
            b = 2.0 * (curve.control.x - curve.start.x),
            c = curve.start.x - x,
        ).forEach { parameter ->
            val point = quadraticPointAt(curve, parameter)
            if (parameter in 0.0..1.0 &&
                point.y >= rect.top - INTERSECTION_EPSILON &&
                point.y <= rect.bottom + INTERSECTION_EPSILON
            ) result += parameter
        }
    }

    fun addHorizontal(y: Double) {
        quadraticRoots(
            a = curve.start.y - 2.0 * curve.control.y + curve.end.y,
            b = 2.0 * (curve.control.y - curve.start.y),
            c = curve.start.y - y,
        ).forEach { parameter ->
            val point = quadraticPointAt(curve, parameter)
            if (parameter in 0.0..1.0 &&
                point.x >= rect.left - INTERSECTION_EPSILON &&
                point.x <= rect.right + INTERSECTION_EPSILON
            ) result += parameter
        }
    }

    addVertical(rect.left)
    addVertical(rect.right)
    addHorizontal(rect.top)
    addHorizontal(rect.bottom)
    return result.sorted().fold(mutableListOf()) { distinct, value ->
        if (distinct.none { abs(it - value) <= PARAMETER_EPSILON }) distinct += value
        distinct
    }
}

private fun quadraticRoots(a: Double, b: Double, c: Double): List<Double> {
    if (!a.isFinite() || !b.isFinite() || !c.isFinite()) return emptyList()
    if (abs(a) <= POLYNOMIAL_EPSILON) {
        if (abs(b) <= POLYNOMIAL_EPSILON) return emptyList()
        return listOf(-c / b).filter(Double::isFinite)
    }
    val discriminant = b * b - 4.0 * a * c
    if (!discriminant.isFinite() || discriminant < -POLYNOMIAL_EPSILON) {
        return emptyList()
    }
    val root = sqrt(max(0.0, discriminant))
    return listOf(
        (-b - root) / (2.0 * a),
        (-b + root) / (2.0 * a),
    ).filter(Double::isFinite)
}

private fun quadraticSubcurve(
    curve: QuadraticBezier,
    startParameter: Double,
    endParameter: Double,
): QuadraticBezier? {
    if (!curve.isFinite || !startParameter.isFinite() || !endParameter.isFinite() ||
        startParameter !in 0.0..1.0 || endParameter !in 0.0..1.0 ||
        endParameter <= startParameter
    ) return null
    val start = quadraticPointAt(curve, startParameter)
    val end = quadraticPointAt(curve, endParameter)
    val derivative = quadraticDerivativeAt(curve, startParameter)
    val control = start + derivative * ((endParameter - startParameter) / 2.0)
    return QuadraticBezier(start, control, end).takeIf { it.isFinite }
}

private fun splitQuadratic(curve: QuadraticBezier): Pair<QuadraticBezier, QuadraticBezier> =
    requireNotNull(splitQuadraticAt(curve, 0.5))

private fun projectionParameter(point: CanvasPoint, segment: LineSegment): Double {
    val dx = segment.end.x - segment.start.x
    val dy = segment.end.y - segment.start.y
    val lengthSquared = dx * dx + dy * dy
    if (!lengthSquared.isFinite() || lengthSquared <= 0.0) return 0.0
    return (((point.x - segment.start.x) * dx + (point.y - segment.start.y) * dy) /
        lengthSquared).coerceIn(0.0, 1.0)
}

private fun normalizedDirection(point: CanvasPoint): CanvasPoint? {
    if (!point.isFinite) return null
    val length = hypot(point.x, point.y)
    if (!length.isFinite() || length <= DEFAULT_MIN_EDGE_LENGTH_WORLD) return null
    return CanvasPoint(point.x / length, point.y / length)
}

fun findDirectionalPlacement(
    source: WorldRect,
    occupied: List<WorldRect>,
    direction: PlotDirection,
    newNodeWidthWorld: Double,
    newNodeHeightWorld: Double,
    gapWorld: Double,
    slotSpacingWorld: Double,
    clearanceWorld: Double = 0.0,
): DirectionalPlacement? {
    if (!source.isValid || !newNodeWidthWorld.isFinite() || newNodeWidthWorld <= 0.0 ||
        !newNodeHeightWorld.isFinite() || newNodeHeightWorld <= 0.0 ||
        !gapWorld.isFinite() || gapWorld < 0.0 ||
        !slotSpacingWorld.isFinite() || slotSpacingWorld <= 0.0 ||
        !clearanceWorld.isFinite() || clearanceWorld < 0.0 ||
        occupied.any { !it.isValid }
    ) {
        return null
    }

    for (slotIndex in 0..MAX_LOCAL_PLACEMENT_SLOT_INDEX) {
        val slot = placementSlotAt(slotIndex)
        val perpendicularOffset = slot * slotSpacingWorld
        val topLeft = when (direction) {
            PlotDirection.Right -> CanvasPoint(
                x = source.right + gapWorld,
                y = source.center.y - newNodeHeightWorld / 2.0 + perpendicularOffset,
            )

            PlotDirection.Left -> CanvasPoint(
                x = source.left - gapWorld - newNodeWidthWorld,
                y = source.center.y - newNodeHeightWorld / 2.0 + perpendicularOffset,
            )

            PlotDirection.Down -> CanvasPoint(
                x = source.center.x - newNodeWidthWorld / 2.0 + perpendicularOffset,
                y = source.bottom + gapWorld,
            )

            PlotDirection.Up -> CanvasPoint(
                x = source.center.x - newNodeWidthWorld / 2.0 + perpendicularOffset,
                y = source.top - gapWorld - newNodeHeightWorld,
            )
        }
        if (!topLeft.isFinite) return null
        val candidate = WorldRect(
            left = topLeft.x,
            top = topLeft.y,
            right = topLeft.x + newNodeWidthWorld,
            bottom = topLeft.y + newNodeHeightWorld,
        )
        if (!candidate.isValid) return null
        if (occupied.none { candidate.intersects(it, clearanceWorld) }) {
            return DirectionalPlacement(topLeftWorld = topLeft, slot = slot)
        }
    }
    return null
}

internal fun placementSlotAt(index: Int): Int {
    require(index >= 0) { "Placement slot index must be non-negative." }
    if (index == 0) return 0
    return if (index % 2 == 1) (index + 1) / 2 else -(index / 2)
}

private operator fun CanvasPoint.minus(other: CanvasPoint): CanvasPoint =
    CanvasPoint(x = x - other.x, y = y - other.y)

private operator fun CanvasPoint.times(value: Double): CanvasPoint =
    CanvasPoint(x = x * value, y = y * value)

private const val DEFAULT_MIN_EDGE_LENGTH_WORLD = 1e-6
private const val DEFAULT_QUADRATIC_MAX_DEPTH = 14
private const val MAX_PROJECTION_DEPTH = 20
private const val PROJECTION_REFINEMENT_STEPS = 18
private const val MIN_QUADRATIC_FLATNESS_WORLD = 1e-4
private const val PARAMETER_PROBE = 1e-6
private const val MIN_PARAMETER_SPAN = 1e-6
private const val PARAMETER_EPSILON = 1e-8
private const val INTERSECTION_EPSILON = 1e-7
private const val POLYNOMIAL_EPSILON = 1e-12
private const val MIN_CENTER_DISTANCE_WORLD = 1e-6
private const val DEFAULT_BIDIRECTIONAL_BEND_RATIO = 0.18
private const val MIN_BIDIRECTIONAL_BEND_WORLD = 36.0
private const val MAX_BIDIRECTIONAL_BEND_WORLD = 120.0
private const val MAX_LOCAL_PLACEMENT_SLOT_INDEX = 10_000
