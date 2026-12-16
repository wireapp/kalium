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

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ImageResamplePolicyTest {

    @Test
    fun givenImageWithinFudgeFactor_whenCheckingShouldScale_thenItIsNotScaled() {
        assertFalse(ImageResamplePolicy.shouldScale(1600, 1200, ImageResamplePolicy.targetDimension(ImageSizeClass.Medium)))
    }

    @Test
    fun givenBigImage_whenCheckingShouldScale_thenItIsScaled() {
        assertTrue(ImageResamplePolicy.shouldScale(4000, 3000, ImageResamplePolicy.targetDimension(ImageSizeClass.Medium)))
    }

    @Test
    fun givenBigImage_whenScaling_thenResultIsSmallerAndKeepsAspectRatio() {
        val (width, height) = ImageResamplePolicy.scaledSize(4000, 3000, ImageResamplePolicy.targetDimension(ImageSizeClass.Medium))

        assertTrue(width < 4000 && height < 3000)
        assertEquals(4f / 3f, width.toFloat() / height, 0.01f)
    }

    @Test
    fun givenMediumSizeClass_thenQualityIs45AndTargetIs1448() {
        assertEquals(45, ImageResamplePolicy.compressionQuality(ImageSizeClass.Medium))
        assertEquals(1448F, ImageResamplePolicy.targetDimension(ImageSizeClass.Medium))
    }
}
