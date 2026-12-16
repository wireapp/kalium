/*
 * Wire
 * Copyright (C) 2026 Wire Swiss GmbH
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see http://www.gnu.org/licenses/.
 */
package com.wire.kalium.logic.data.asset

import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * The intended use of an image. Medium for images in conversations, Small for avatars.
 */
public enum class ImageSizeClass {
    Medium, Small
}

/**
 * Downscales and re-compresses images before they are shared.
 * The platform specific part (decoding, scaling and encoding) is implemented by each platform,
 * while the rules (target size, quality, when to scale) are shared through [ImageResamplePolicy].
 */
public interface ImageResampler {

    /**
     * Resamples, downscales and normalizes the rotation of an image based on its intended [ImageSizeClass] use.
     *
     * @param bytes the bytes of the image
     * @param sizeClass the intended size class use case
     * @param shouldRemoveMetadata whether to remove metadata before resampling
     * @return the resampled image, or the original [bytes] if there was no need for downscaling
     */
    public fun resample(bytes: ByteArray, sizeClass: ImageSizeClass, shouldRemoveMetadata: Boolean = false): ByteArray
}

/**
 * Platform independent rules used to reduce the quality of an image.
 */
public object ImageResamplePolicy {

    // An image is not scaled if it's within 30% of the target size
    private const val SCALE_FUDGE_FACTOR = 1.3F
    private const val MEDIUM_TARGET_DIMENSION = 1448F
    private const val SMALL_TARGET_DIMENSION = 280F
    private const val MEDIUM_COMPRESSION_QUALITY = 45
    private const val SMALL_COMPRESSION_QUALITY = 75
    private const val HALF = 0.5F

    /**
     * The maximum length, in pixels, of the longest side of an image of the given [sizeClass].
     */
    public fun targetDimension(sizeClass: ImageSizeClass): Float = when (sizeClass) {
        ImageSizeClass.Small -> SMALL_TARGET_DIMENSION
        ImageSizeClass.Medium -> MEDIUM_TARGET_DIMENSION
    }

    /**
     * The JPEG compression quality (0-100) used for images of the given [sizeClass].
     */
    public fun compressionQuality(sizeClass: ImageSizeClass): Int = when (sizeClass) {
        ImageSizeClass.Small -> SMALL_COMPRESSION_QUALITY
        ImageSizeClass.Medium -> MEDIUM_COMPRESSION_QUALITY
    }

    /**
     * Whether an image of [width] x [height] is big enough to be worth scaling down to [targetDimension].
     */
    public fun shouldScale(width: Int, height: Int, targetDimension: Float): Boolean {
        val oneSideIsTooLong = width > SCALE_FUDGE_FACTOR * targetDimension || height > SCALE_FUDGE_FACTOR * targetDimension
        val maxPixelCount = SCALE_FUDGE_FACTOR * targetDimension * targetDimension
        val pixelCountIsTooBig = width.toLong() * height > maxPixelCount
        return oneSideIsTooLong && pixelCountIsTooBig
    }

    /**
     * The size, as width to height, that an image of [width] x [height] should be scaled to.
     */
    public fun scaledSize(width: Int, height: Int, targetDimension: Float): Pair<Int, Int> {
        val scale1 = max(targetDimension / width, targetDimension / height)
        val scale2 = targetDimension / sqrt((width.toLong() * height).toFloat())
        val scale = if (scale2.isFinite() && scale2 < scale1) HALF * (scale2 + scale1) else scale1
        val scaledWidth = ceil(scale * width)
        val scaledHeight = (scaledWidth / width * height).roundToInt()
        return scaledWidth.toInt() to scaledHeight
    }
}
