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

package com.wire.kalium.logic.util

import com.wire.kalium.common.functional.Either
import com.wire.kalium.logic.data.asset.FakeKaliumFileSystem
import okio.Buffer
import okio.buffer
import okio.use
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs

class BackupUtilsZipSlipTest {

    @Test
    fun givenEntryEscapingWithParentSegments_whenExtractingAll_thenFailsAndNothingIsWrittenOutside() {
        assertEscapingEntryIsRejected("../evil.txt")
    }

    @Test
    fun givenNestedEntryEscapingWithParentSegments_whenExtractingAll_thenFailsAndNothingIsWrittenOutside() {
        assertEscapingEntryIsRejected("nested/../../evil.txt")
    }

    @Test
    fun givenEntryWithAbsolutePath_whenExtractingAll_thenFails() {
        val fileSystem = FakeKaliumFileSystem()
        val outputPath = fileSystem.rootCachePath / "zip-slip"
        fileSystem.createDirectories(outputPath)

        val result = extractCompressedFile(
            inputSource = zipOf("${fileSystem.rootCachePath}/evil.txt" to "pwned"),
            outputRootPath = outputPath,
            param = ExtractFilesParam.All,
            fileSystem = fileSystem,
        )

        assertIs<Either.Left<*>>(result)
        assertFalse(fileSystem.exists(fileSystem.rootCachePath / "evil.txt"))
    }

    @Test
    fun givenSafeNestedEntry_whenExtractingAll_thenFileIsWrittenInsideOutputFolder() {
        val fileSystem = FakeKaliumFileSystem()
        val outputPath = fileSystem.rootCachePath / "zip-slip"
        fileSystem.createDirectories(outputPath / "nested")

        val result = extractCompressedFile(
            inputSource = zipOf("nested/./file.txt" to "hello"),
            outputRootPath = outputPath,
            param = ExtractFilesParam.All,
            fileSystem = fileSystem,
        )

        assertIs<Either.Right<Long>>(result)
        assertEquals("hello", fileSystem.source(outputPath / "nested" / "file.txt").buffer().use { it.readUtf8() })
    }

    private fun assertEscapingEntryIsRejected(entryName: String) {
        val fileSystem = FakeKaliumFileSystem()
        val outputPath = fileSystem.rootCachePath / "zip-slip"
        fileSystem.createDirectories(outputPath / "nested")

        val result = extractCompressedFile(
            inputSource = zipOf(entryName to "pwned"),
            outputRootPath = outputPath,
            param = ExtractFilesParam.All,
            fileSystem = fileSystem,
        )

        assertIs<Either.Left<*>>(result)
        assertFalse(fileSystem.exists(fileSystem.rootCachePath / "evil.txt"))
    }

    private fun zipOf(vararg entries: Pair<String, String>): Buffer {
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { zip ->
            entries.forEach { (name, content) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(content.encodeToByteArray())
                zip.closeEntry()
            }
        }
        return Buffer().write(bytes.toByteArray())
    }
}
