/*
 * Wire
 * Copyright (C) 2024 Wire Swiss GmbH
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

package com.wire.kalium.logic.feature.user

import com.wire.kalium.common.error.CoreFailure
import com.wire.kalium.logic.data.asset.AssetRepository
import com.wire.kalium.logic.data.user.UserAssetId
import com.wire.kalium.logic.data.user.UserRepository
import com.wire.kalium.common.functional.flatMap
import com.wire.kalium.common.functional.fold
import com.wire.kalium.common.functional.map
import com.wire.kalium.util.KaliumDispatcher
import com.wire.kalium.util.KaliumDispatcherImpl
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.withContext
import okio.Path

public interface UploadUserAvatarUseCase {
    /**
     * Function allowing the upload of a user profile picture (avatar)
     * This first will upload the data as an asset and then will link this asset with the [User]
     *
     * @param imageDataPath data [Path] of the actual picture
     * @return UploadAvatarResult with [UserAssetId] in case of success or [CoreFailure] on failure
     */
    public suspend operator fun invoke(imageDataPath: Path, imageDataSize: Long): UploadAvatarResult
}

@Inject
internal class UploadUserAvatarUseCaseImpl(
    private val userDataSource: UserRepository,
    private val assetDataSource: AssetRepository,
    private val dispatcher: KaliumDispatcher = KaliumDispatcherImpl
) : UploadUserAvatarUseCase {

    override suspend operator fun invoke(imageDataPath: Path, imageDataSize: Long): UploadAvatarResult {
        return withContext(dispatcher.io) {

            assetDataSource.uploadAndPersistPublicAsset(
                mimeType = "image/jpg",
                assetDataPath = imageDataPath,
                assetDataSize = imageDataSize,
                conversationId = null,
                filename = "profile-picture",
                filetype = "image/jpg"
            ).flatMap { asset ->
                userDataSource.updateSelfUser(newAssetId = asset.key).map { asset }
            }.fold({
                UploadAvatarResult.Failure(it)
            }) { updatedAsset ->
                UploadAvatarResult.Success(UserAssetId(updatedAsset.key, updatedAsset.domain))
            } // TODO(assets): remove old assets, non blocking this response, as will imply deleting locally and remotely
        }
    }
}

public sealed class UploadAvatarResult {
    public class Success(public val userAssetId: UserAssetId) : UploadAvatarResult()
    public class Failure(public val coreFailure: CoreFailure) : UploadAvatarResult()
}
