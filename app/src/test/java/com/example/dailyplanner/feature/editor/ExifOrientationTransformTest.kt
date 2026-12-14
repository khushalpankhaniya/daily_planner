/**
 * Unit tests verifying EXIF orientation constants map to the right rotation degrees and flip flags.
 * Covers all 8 standard EXIF orientation values plus an unknown/undefined fallback.
 */
package com.example.dailyplanner.feature.editor

import android.media.ExifInterface
import com.example.dailyplanner.feature.editor.ui.elements.ExifOrientationTransform
import com.example.dailyplanner.feature.editor.ui.elements.exifOrientationToTransform
import org.junit.Assert.assertEquals
import org.junit.Test

class ExifOrientationTransformTest {

    @Test
    fun allEightExifOrientationsAndUnknownMapCorrectly() {
        assertEquals(
            ExifOrientationTransform(0f, flipHorizontal = false),
            exifOrientationToTransform(ExifInterface.ORIENTATION_NORMAL)
        )
        assertEquals(
            ExifOrientationTransform(0f, flipHorizontal = true),
            exifOrientationToTransform(ExifInterface.ORIENTATION_FLIP_HORIZONTAL)
        )
        assertEquals(
            ExifOrientationTransform(180f, flipHorizontal = false),
            exifOrientationToTransform(ExifInterface.ORIENTATION_ROTATE_180)
        )
        assertEquals(
            ExifOrientationTransform(180f, flipHorizontal = true),
            exifOrientationToTransform(ExifInterface.ORIENTATION_FLIP_VERTICAL)
        )
        assertEquals(
            ExifOrientationTransform(270f, flipHorizontal = true),
            exifOrientationToTransform(ExifInterface.ORIENTATION_TRANSPOSE)
        )
        assertEquals(
            ExifOrientationTransform(90f, flipHorizontal = false),
            exifOrientationToTransform(ExifInterface.ORIENTATION_ROTATE_90)
        )
        assertEquals(
            ExifOrientationTransform(90f, flipHorizontal = true),
            exifOrientationToTransform(ExifInterface.ORIENTATION_TRANSVERSE)
        )
        assertEquals(
            ExifOrientationTransform(270f, flipHorizontal = false),
            exifOrientationToTransform(ExifInterface.ORIENTATION_ROTATE_270)
        )
        assertEquals(
            ExifOrientationTransform(0f, flipHorizontal = false),
            exifOrientationToTransform(ExifInterface.ORIENTATION_UNDEFINED)
        )
        assertEquals(
            ExifOrientationTransform(0f, flipHorizontal = false),
            exifOrientationToTransform(999)
        )
    }
}
