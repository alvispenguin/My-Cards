package com.alvispang.mycardsapp.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

class FrameGeometryTest {
    private val dimensions = ImageDimensions(1000f, 1000f)

    @Test
    fun enlargedCornerTouchTargetSelectsNearDotAndKeepsNearestCornerPriority() {
        val corners = listOf(
            CardCorner(0.1f, 0.1f),
            CardCorner(0.9f, 0.1f),
            CardCorner(0.9f, 0.9f),
            CardCorner(0.1f, 0.9f)
        )
        assertEquals(0, findCornerAtTouch(corners, dimensions, 150f, 100f, 60f))
        assertEquals(-1, findCornerAtTouch(corners, dimensions, 161f, 100f, 60f))
        val closeCorners = listOf(
            CardCorner(0.1f, 0.1f),
            CardCorner(0.18f, 0.1f),
            corners[2],
            corners[3]
        )
        assertEquals(1, findCornerAtTouch(closeCorners, dimensions, 145f, 100f, 60f))
    }

    @Test
    fun acceptsTargetRatioAndInclusiveToleranceLimits() {
        listOf(1.55f, 1.55f * 0.95f, 1.55f * 1.05f).forEach { ratio ->
            assertEquals(FrameValidation.VALID, validateFrame(frame(ratio), dimensions))
        }
    }

    @Test
    fun rejectsOutOfRangeAndCrossedFrames() {
        assertEquals(
            FrameValidation.TOO_SHORT,
            validateFrame(frame(1.55f * 0.95f - 0.001f), dimensions)
        )
        assertEquals(
            FrameValidation.TOO_TALL,
            validateFrame(frame(1.55f * 1.05f + 0.001f), dimensions)
        )
        val crossed = frame(1.55f).toMutableList()
        val first = crossed[1]
        crossed[1] = crossed[2]
        crossed[2] = first
        assertEquals(FrameValidation.INVALID, validateFrame(crossed, dimensions))
    }

    @Test
    fun acceptsFrameTiltAtTenDegreesAndRejectsGreaterTilt() {
        assertEquals(FrameValidation.VALID, validateFrame(rotatedFrame(10f), dimensions))
        assertEquals(FrameValidation.VALID, validateFrame(rotatedFrame(-10f), dimensions))
        assertEquals(FrameValidation.TOO_TILTED, validateFrame(rotatedFrame(10.1f), dimensions))
        assertEquals(FrameValidation.TOO_TILTED, validateFrame(rotatedFrame(-10.1f), dimensions))
    }

    @Test
    fun defaultFrameFitsTheImageAndMatchesTheCameraGuideWhenPossible() {
        val cameraGuideWidth = 300f
        val displayedImage = ImageDimensions(400f, 600f)
        val points = defaultFrame(displayedImage, cameraGuideWidth)
        val width = (points[1].x - points[0].x) * 400f
        val height = (points[3].y - points[0].y) * 600f
        assertEquals(cameraGuideWidth, width, 0.001f)
        assertEquals(width * 1.55f, height, 0.001f)

        val smallImage = ImageDimensions(200f, 300f)
        val small = defaultFrame(smallImage, cameraGuideWidth)
        assertTrue(small.all { it.x in 0f..1f && it.y in 0f..1f })
        assertEquals(FrameValidation.VALID, validateFrame(small, smallImage))
        val fittedWidth = (small[1].x - small[0].x) * smallImage.width
        assertTrue(fittedWidth < cameraGuideWidth)
        assertEquals(smallImage.height / 1.55f, fittedWidth, 0.001f)
    }

    private fun frame(ratio: Float) = listOf(
        CardCorner(0.1f, 0.1f),
        CardCorner(0.5f, 0.1f),
        CardCorner(0.5f, 0.1f + 0.4f * ratio),
        CardCorner(0.1f, 0.1f + 0.4f * ratio)
    )

    private fun rotatedFrame(degrees: Float): List<CardCorner> {
        val radians = Math.toRadians(degrees.toDouble())
        val cosAngle = cos(radians).toFloat()
        val sinAngle = sin(radians).toFloat()
        return listOf(
            -200f to -310f,
            200f to -310f,
            200f to 310f,
            -200f to 310f
        ).map { (x, y) ->
            CardCorner(
                (500f + x * cosAngle - y * sinAngle) / dimensions.width,
                (500f + x * sinAngle + y * cosAngle) / dimensions.height
            )
        }
    }
}
