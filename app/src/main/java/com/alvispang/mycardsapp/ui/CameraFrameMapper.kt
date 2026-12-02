package com.alvispang.mycardsapp.ui

import android.graphics.Bitmap
import android.graphics.Matrix
import android.net.Uri
import androidx.camera.core.ImageProxy
import androidx.camera.view.PreviewView
import androidx.camera.view.TransformExperimental
import androidx.camera.view.transform.CoordinateTransform
import androidx.camera.view.transform.ImageProxyTransformFactory
import java.io.File
import java.io.FileOutputStream

data class CameraGuideBounds(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
)

data class MappedCameraPhoto(
    val uri: Uri,
    val corners: List<CardCorner>,
    val dimensions: ImageDimensions
)

data class CameraPhotoGeometry(
    val cropLeft: Int,
    val cropTop: Int,
    val cropWidth: Int,
    val cropHeight: Int,
    val rotation: Int,
    val corners: List<CardCorner>,
    val dimensions: ImageDimensions
)

@TransformExperimental
fun mapCameraGuideToPhoto(
    image: ImageProxy,
    previewView: PreviewView,
    guide: CameraGuideBounds
): CameraPhotoGeometry {
    val previewTransform = previewView.outputTransform
        ?: throw IllegalStateException("Camera preview is not ready yet. Please try again.")
    val crop = image.cropRect
    require(crop.width() > 0 && crop.height() > 0) { "Camera returned an empty photo crop." }

    val transformFactory = ImageProxyTransformFactory().apply {
        setUsingCropRect(true)
        setUsingRotationDegrees(true)
    }
    val coordinateTransform = CoordinateTransform(
        previewTransform,
        transformFactory.getOutputTransform(image)
    )
    val mapped = floatArrayOf(
        guide.left, guide.top,
        guide.right, guide.top,
        guide.right, guide.bottom,
        guide.left, guide.bottom
    )
    coordinateTransform.mapPoints(mapped)

    val rotation = image.imageInfo.rotationDegrees
    val outputWidth = if (rotation == 90 || rotation == 270) crop.height() else crop.width()
    val outputHeight = if (rotation == 90 || rotation == 270) crop.width() else crop.height()
    require(mapped.all { it.isFinite() }) { "Could not map the camera frame to the captured photo." }
    require(mapped.indices.all { index ->
        val limit = if (index % 2 == 0) outputWidth else outputHeight
        mapped[index] in -1f..(limit + 1f)
    }) { "The camera frame does not match the captured photo. Please try again." }
    val corners = mapped.asList().chunked(2).map { point ->
        CardCorner(
            (point[0] / outputWidth).coerceIn(0f, 1f),
            (point[1] / outputHeight).coerceIn(0f, 1f)
        )
    }

    return CameraPhotoGeometry(
        crop.left,
        crop.top,
        crop.width(),
        crop.height(),
        rotation,
        corners,
        ImageDimensions(outputWidth.toFloat(), outputHeight.toFloat())
    )
}

fun saveMappedCameraPhoto(
    image: ImageProxy,
    geometry: CameraPhotoGeometry,
    destination: File
): MappedCameraPhoto {
    try {
        val fullBitmap = image.toBitmap()
        var cropBitmap: Bitmap? = null
        var uprightBitmap: Bitmap? = null
        try {
            cropBitmap = Bitmap.createBitmap(
                fullBitmap,
                geometry.cropLeft,
                geometry.cropTop,
                geometry.cropWidth,
                geometry.cropHeight
            )
            uprightBitmap = if (geometry.rotation == 0) {
                cropBitmap
            } else {
                Bitmap.createBitmap(
                    cropBitmap,
                    0,
                    0,
                    cropBitmap.width,
                    cropBitmap.height,
                    Matrix().apply { postRotate(geometry.rotation.toFloat()) },
                    true
                )
            }
            FileOutputStream(destination).use { output ->
                check(uprightBitmap.compress(Bitmap.CompressFormat.JPEG, 95, output)) {
                    "Could not save the captured photo."
                }
            }
        } finally {
            uprightBitmap?.takeIf { it !== cropBitmap }?.recycle()
            cropBitmap?.takeIf { it !== fullBitmap }?.recycle()
            fullBitmap.recycle()
        }
    } catch (error: Exception) {
        if (destination.exists() && !destination.delete()) {
            error.addSuppressed(IllegalStateException("Could not remove the incomplete captured photo."))
        }
        throw error
    }

    return MappedCameraPhoto(
        Uri.fromFile(destination),
        geometry.corners,
        geometry.dimensions
    )
}
