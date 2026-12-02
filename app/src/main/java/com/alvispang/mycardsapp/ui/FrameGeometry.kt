package com.alvispang.mycardsapp.ui

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.tan

data class CardCorner(val x: Float, val y: Float)
data class ImageDimensions(val width: Float, val height: Float)

private const val MAX_FRAME_TILT_DEGREES = 10f
private val MAX_FRAME_SLOPE = tan(Math.toRadians(MAX_FRAME_TILT_DEGREES.toDouble())).toFloat()

enum class FrameValidation {
    VALID,
    TOO_TALL,
    TOO_SHORT,
    TOO_TILTED,
    INVALID
}

fun defaultFrame(image: ImageDimensions, targetWidth: Float): List<CardCorner> {
    val width = min(targetWidth, min(image.width, image.height / 1.55f))
    val height = width * 1.55f
    val left = (1f - width / image.width) / 2f
    val top = (1f - height / image.height) / 2f
    return listOf(
        CardCorner(left, top),
        CardCorner(1f - left, top),
        CardCorner(1f - left, 1f - top),
        CardCorner(left, 1f - top)
    )
}

fun findCornerAtTouch(
    corners: List<CardCorner>,
    image: ImageDimensions,
    touchX: Float,
    touchY: Float,
    touchRadius: Float
): Int {
    var closest = -1
    var closestDistance = Float.POSITIVE_INFINITY
    corners.forEachIndexed { index, corner ->
        val distance = hypot(touchX - corner.x * image.width, touchY - corner.y * image.height)
        if (distance <= touchRadius && distance < closestDistance) {
            closest = index
            closestDistance = distance
        }
    }
    return closest
}

fun validateFrame(corners: List<CardCorner>, image: ImageDimensions): FrameValidation {
    if (corners.size != 4 || image.width <= 0f || image.height <= 0f) return FrameValidation.INVALID
    val points = corners.map { CardCorner(it.x * image.width, it.y * image.height) }
    if (points.any { !it.x.isFinite() || !it.y.isFinite() }) return FrameValidation.INVALID
    val turns = points.indices.map { index ->
        val first = points[index]
        val second = points[(index + 1) % 4]
        val third = points[(index + 2) % 4]
        (second.x - first.x) * (third.y - second.y) -
            (second.y - first.y) * (third.x - second.x)
    }
    if (turns.any { it <= 0.000001f }) return FrameValidation.INVALID
    fun distance(first: CardCorner, second: CardCorner) = hypot(first.x - second.x, first.y - second.y)
    val topWidth = distance(points[0], points[1])
    val bottomWidth = distance(points[3], points[2])
    val leftHeight = distance(points[0], points[3])
    val rightHeight = distance(points[1], points[2])
    if (topWidth <= 0f || bottomWidth <= 0f || leftHeight <= 0f || rightHeight <= 0f) {
        return FrameValidation.INVALID
    }
    val horizontalEdges = listOf(
        abs(points[1].y - points[0].y) / abs(points[1].x - points[0].x),
        abs(points[2].y - points[3].y) / abs(points[2].x - points[3].x)
    )
    val verticalEdges = listOf(
        abs(points[3].x - points[0].x) / abs(points[3].y - points[0].y),
        abs(points[2].x - points[1].x) / abs(points[2].y - points[1].y)
    )
    if (horizontalEdges.any { it > MAX_FRAME_SLOPE } || verticalEdges.any { it > MAX_FRAME_SLOPE }) {
        return FrameValidation.TOO_TILTED
    }
    val width = (distance(points[0], points[1]) + distance(points[3], points[2])) / 2f
    val height = (distance(points[0], points[3]) + distance(points[1], points[2])) / 2f
    if (width <= 0f || height <= 0f) return FrameValidation.INVALID
    val ratio = height / width
    if (ratio < 1.55f * 0.95f - 1e-6f) return FrameValidation.TOO_SHORT
    if (ratio > 1.55f * 1.05f + 1e-6f) return FrameValidation.TOO_TALL
    return FrameValidation.VALID
}
