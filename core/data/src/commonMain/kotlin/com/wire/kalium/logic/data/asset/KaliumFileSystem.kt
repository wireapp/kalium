/*
 * Wire
 * Copyright (C) 2025 Wire Swiss GmbH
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

import okio.Path
import okio.Sink
import okio.Source

@Suppress("TooManyFunctions")
public interface KaliumFileSystem {
    /**
     * Provides the root of the cache path, used to store temporary files
     */
    public val rootCachePath: Path

    /**
     * Provides the root of the current user database path, used to store all the Database information.
     */
    public val rootDBPath: Path

    /**
     * Opens an output stream that will be used to write the data on the given [outputPath]
     * @param mustCreate whether to force the creation of the outputPath if it doesn't exist on the current file system
     */
    public fun sink(outputPath: Path, mustCreate: Boolean = false): Sink

    public fun source(inputPath: Path): Source

    /**
     * It will create the provided [dir] in the current file system along with the needed subdirectories if they were not created previously
     */
    public fun createDirectories(dir: Path)

    /**
     * It will make sure the given [dir] gets created on the file system
     * @param mustCreate whether it is certain that [dir] doesn't exist and will need to be created
     */
    public fun createDirectory(dir: Path, mustCreate: Boolean = false)

    /**
     * This will delete the content of the given file [path]
     * @param mustExist whether it is certain that [path] exists before the deletion
     */
    public fun delete(path: Path, mustExist: Boolean = false)

    /**
     * This will delete recursively the given [dir] and all its content
     * @param mustExist whether it is certain that [dir] exists before the deletion
     */
    public fun deleteContents(dir: Path, mustExist: Boolean = false)

    /**
     * Checks whether the given [path] is already created and exists on the current file system
     */
    public fun exists(path: Path): Boolean

    /**
     * Copies effectively the content of [sourcePath] into [targetPath]
     */
    public fun copy(sourcePath: Path, targetPath: Path)

    /**
     * Creates a temporary path if it didn't exist before and returns it if successful.
     * @param pathString a predefined temp path string. If not provided the temporary folder will be created with a default path
     */
    public fun tempFilePath(pathString: String? = null): Path

    /**
     * Creates a persistent path on the internal storage folder of the file system if it didn't exist before and returns it if successful
     * @param assetName the asset path string
     */
    public fun providePersistentAssetPath(assetName: String): Path

    /**
     * Fetches the persistent [Path] of the current user's avatar in the [KaliumFileSystem]
     */
    public fun selfUserAvatarPath(): Path

    public suspend fun readByteArray(inputPath: Path): ByteArray

    /**
     * Writes the data contained on [dataSource] into the provided [outputSink]
     * @return the number of bytes written
     */
    public suspend fun writeData(outputSink: Sink, dataSource: Source): Long

    /**
     * Provides a list of paths found in the given [dir] path from where the call is being invoked.
     */
    public suspend fun listDirectories(dir: Path): List<Path>
    public fun size(path: Path): Long?
}
