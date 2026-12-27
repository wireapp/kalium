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
package com.wire.kalium.cells.domain.usecase

import dev.mokkery.MockMode
import dev.mokkery.answering.returns
import dev.mokkery.answering.calls
import dev.mokkery.answering.throws
import com.wire.kalium.cells.domain.CellAttachmentsRepository
import com.wire.kalium.cells.domain.CellsRepository
import com.wire.kalium.cells.domain.model.CellNode
import com.wire.kalium.cells.domain.model.NodePreview
import com.wire.kalium.common.error.NetworkFailure
import com.wire.kalium.common.functional.getOrNull
import com.wire.kalium.common.functional.isLeft
import com.wire.kalium.common.functional.left
import com.wire.kalium.common.functional.right
import com.wire.kalium.logic.data.asset.AssetTransferStatus
import com.wire.kalium.logic.data.message.CellAssetContent
import com.wire.kalium.network.api.model.GenericAPIErrorResponse
import com.wire.kalium.network.exceptions.KaliumException
import com.wire.kalium.persistence.dao.cellfile.CellFileLocalPath
import io.ktor.http.HttpStatusCode
import dev.mokkery.matcher.any
import dev.mokkery.everySuspend
import dev.mokkery.verifySuspend
import dev.mokkery.verify.VerifyMode
import dev.mokkery.mock
import kotlinx.coroutines.test.runTest
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlinx.coroutines.CancellationException
import com.wire.kalium.common.error.StorageFailure
import kotlin.test.assertTrue

class RefreshNodeAssetStateUseCaseTest {

    private companion object {

        private const val assetId = "assetId"
        private const val localPath = "localPath"

        private val testPreviews = listOf(
            NodePreview(
                url = "http://previewUrl",
                dimension = 720,
                contentType = "image/jpg",
            )
        )

        /** What a document the backend can convert returns: a thumbnail plus a PDF rendition. */
        private val testDocumentPreviews = listOf(
            NodePreview(
                url = "http://renditionUrl",
                dimension = 0,
                contentType = "application/pdf",
            ),
        ) + testPreviews

        private val testNode: CellNode = CellNode(
            uuid = assetId,
            versionId = "versionId",
            path = "assetPath",
            modified = 1,
            size = 1024,
            eTag = "",
            type = "LEAF",
            isRecycled = false,
            isDraft = false,
            contentUrl = "http://contentUrl",
            contentHash = "contentHash",
            mimeType = "image/png",
            previews = emptyList(),
            ownerUserId = "ownerUserId",
            conversationId = "conversationId",
            publicLinkId = "publicLinkId",
            contentUrlExpiresAt = null,
        )
        private val testAttachment = CellAssetContent(
            id = assetId,
            versionId = "versionId",
            mimeType = "image/png",
            assetPath = "assetPath",
            assetSize = 1024,
            contentHash = "contentHash",
            localPath = localPath,
            contentUrl = "http://contentUrl",
            previewUrl = "http://previewUrl",
            metadata = null,
            transferStatus = AssetTransferStatus.SAVED_INTERNALLY
        )
    }

    @Test
    fun given_RequestSuccess_when_HashMismatch_then_LocalFileDeletedAndPathCleared() = runTest {
        val (arrangement, useCase) = Arrangement()
            .withNodeResponseSuccess(testNode.copy(
                contentHash = "updated",
                mimeType = "no_previews"
            ))
            .withLocalAttachment()
            .withLocalFileAvailable()
            .arrange()

        useCase.invoke(assetId)

        assertFalse { arrangement.fileSystem.exists("localPath".toPath()) }
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.attachmentsRepository.saveLocalPath(testAttachment.id, null)
        }
    }

    @Test
    fun given_RequestSuccess_when_LocalFileMissing_then_LocalFilePathClearedAndLocalDataUpdated() = runTest {
        val (arrangement, useCase) = Arrangement()
            .withNodeResponseSuccess(testNode.copy(
                mimeType = "no_previews"
            ))
            .withLocalAttachment()
            .withLocalFileMissing()
            .arrange()

        useCase.invoke(assetId)

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.attachmentsRepository.saveLocalPath(testAttachment.id, null)
        }
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.attachmentsRepository.updateAttachment(
                assetId,
                testNode.contentUrl,
                testNode.contentUrlExpiresAt,
                testNode.contentHash,
                testNode.path,
                testNode.supportedEditors.isNotEmpty()
            )
        }
    }

    @Test
    fun given_CurrentAssetStatusNotFound_when_LocalDataUpdated_and_ContentHashMismatch_then_CurrentAssetStatusUpdated() =
        assertNotFoundStatusReplaced(nodeContentHash = "updated", expectedStatus = AssetTransferStatus.NOT_DOWNLOADED)

    @Test
    fun given_CurrentAssetStatusNotFound_when_LocalDataUpToDate_then_CurrentAssetStatusUpdated() =
        assertNotFoundStatusReplaced(nodeContentHash = testNode.contentHash, expectedStatus = AssetTransferStatus.SAVED_INTERNALLY)

    private fun assertNotFoundStatusReplaced(nodeContentHash: String?, expectedStatus: AssetTransferStatus) = runTest {
        val (arrangement, useCase) = Arrangement()
            .withNodeResponseSuccess(testNode.copy(
                contentHash = nodeContentHash,
                mimeType = "no_previews"
            ))
            .withLocalAttachment(testAttachment.copy(
                transferStatus = AssetTransferStatus.NOT_FOUND,
            ))
            .withLocalFileAvailable()
            .arrange()

        useCase.invoke(assetId)

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.attachmentsRepository.setAssetTransferStatus(assetId, expectedStatus)
        }
    }

    @Test
    fun given_RequestSuccess_when_NodeRecycled_then_LocalFileDeleted() = runTest {
        val (arrangement, useCase) = Arrangement()
            .withNodeResponseSuccess(testNode.copy(
                mimeType = "no_previews",
                isRecycled = true,
            ))
            .withLocalAttachment()
            .withLocalFileAvailable()
            .arrange()

        useCase.invoke(assetId)

        assertFalse { arrangement.fileSystem.exists("localPath".toPath()) }

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.attachmentsRepository.setAssetTransferStatus(assetId, AssetTransferStatus.NOT_FOUND)
        }
    }

    @Test
    fun given_Asset_when_NodeRequestFailed_then_ErrorReturned() = runTest {
        val (_, useCase) = Arrangement()
            .withNodeResponseError()
            .arrange()

        val result = useCase.invoke(assetId)

        assertTrue { result.isLeft() }
    }

    @Test
    fun given_Asset_when_NodeNotFound_then_LocalFileDeleted() =
        assertLocalFileDeletedWhenNodeRequestFails(HttpStatusCode.NotFound)

    @Test
    fun given_Asset_when_NodeForbidden_then_LocalFileDeleted() =
        assertLocalFileDeletedWhenNodeRequestFails(HttpStatusCode.Forbidden)

    private fun assertLocalFileDeletedWhenNodeRequestFails(status: HttpStatusCode) = runTest {
        val (arrangement, useCase) = Arrangement()
            .withNodeResponseError(status)
            .withLocalAttachment()
            .withLocalFileAvailable()
            .arrange()

        useCase.invoke(assetId)

        assertFalse { arrangement.fileSystem.exists("localPath".toPath()) }

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.attachmentsRepository.setAssetTransferStatus(assetId, AssetTransferStatus.NOT_FOUND)
        }
    }

    @Test
    fun given_OfflineAsset_when_NodeNotFound_then_LocalFileIsKept() = runTest {
        val (arrangement, useCase) = Arrangement()
            .withNodeResponseError(HttpStatusCode.NotFound)
            .withLocalAttachment()
            .withLocalFileAvailable()
            .withOfflineAsset()
            .arrange()

        useCase.invoke(assetId)

        assertTrue { arrangement.fileSystem.exists(localPath.toPath()) }
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.attachmentsRepository.setAssetTransferStatus(assetId, AssetTransferStatus.SAVED_INTERNALLY)
        }
        verifySuspend(VerifyMode.not) {
            arrangement.attachmentsRepository.deleteStandaloneAsset(assetId)
        }
    }

    @Test
    fun given_NodePreviewNotSupported_when_RefreshInvoked_then_PreviewNotRequested() =
        assertPreviewNotRequestedFor(testNode.copy(mimeType = "no_previews"))

    @Test
    fun given_NodeIsRecycled_when_RefreshInvoked_then_PreviewNotRequested() =
        assertPreviewNotRequestedFor(testNode.copy(isRecycled = true))

    private fun assertPreviewNotRequestedFor(node: CellNode) = runTest {
        val (arrangement, useCase) = Arrangement()
            .withNodeResponseSuccess(node)
            .withLocalAttachment()
            .withLocalFileAvailable()
            .arrange()

        useCase.invoke(assetId)

        verifySuspend(VerifyMode.not) {
            arrangement.cellsRepository.getPreviews(any())
        }
    }

    @Test
    fun given_NodePreviewsReturned_when_RefreshInvoked_then_PreviewNotRequested() = runTest {
        val (arrangement, useCase) = Arrangement()
            .withNodeResponseSuccess(testNode.copy(
                previews = testPreviews,
            ))
            .withLocalAttachment()
            .withLocalFileAvailable()
            .arrange()

        useCase.invoke(assetId)

        verifySuspend(VerifyMode.not) {
            arrangement.cellsRepository.getPreviews(any())
        }

        verifySuspend {
            arrangement.attachmentsRepository.savePreviewUrl(assetId, testPreviews.first().url)
        }
    }

    @Test
    fun given_NodeWithPdfAndImagePreviews_when_RefreshInvoked_then_ImagePreviewIsSaved() = runTest {
        val (arrangement, useCase) = Arrangement()
            .withNodeResponseSuccess(testNode.copy(previews = testDocumentPreviews))
            .withLocalAttachment()
            .withLocalFileAvailable()
            .arrange()

        useCase.invoke(assetId)

        // The PDF rendition is what the document is displayed with, never what its thumbnail is.
        verifySuspend {
            arrangement.attachmentsRepository.savePreviewUrl(assetId, testPreviews.first().url)
        }
        verifySuspend(VerifyMode.not) {
            arrangement.attachmentsRepository.savePreviewUrl(assetId, "http://renditionUrl")
        }
    }

    @Test
    fun given_NodePreviewsNotReady_when_RefreshInvoked_and_AssetNotFound_then_PreviewRequestNotRetried() =
        assertPreviewRequestNotRetried { withAssetNotFound() }

    @Test
    fun given_NodePreviewsGenerationFailed_when_RefreshInvoked_then_PreviewRequestNotRetried() =
        assertPreviewRequestNotRetried { withPreviewsGenerationFailed() }

    private fun assertPreviewRequestNotRetried(withPreviewsResponse: suspend Arrangement.() -> Unit) = runTest {
        val (arrangement, useCase) = Arrangement()
            .withNodeResponseSuccess(testNode)
            .apply { withPreviewsResponse() }
            .withLocalAttachment()
            .withLocalFileAvailable()
            .arrange()

        useCase.invoke(assetId)

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.cellsRepository.getPreviews(any())
        }
    }

    @Test
    fun given_NodePreviewsSuccess_when_RefreshInvoked_then_PreviewUrlUpdated() = runTest {
        val (arrangement, useCase) = Arrangement()
            .withNodeResponseSuccess(testNode)
            .withPreviewsReady()
            .withLocalAttachment()
            .withLocalFileAvailable()
            .arrange()

        useCase.invoke(assetId)

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.attachmentsRepository.savePreviewUrl(assetId, testPreviews.first().url)
        }
    }

    @Test
    fun givenPdfArrivesBeforeImage_whenRefreshing_thenPollUntilImageAndSaveOnlyThumbnail() = runTest {
        val (arrangement, useCase) = Arrangement()
            .withNodeResponseSuccess(testNode.copy(previews = testDocumentPreviews.take(1)))
            .withLocalAttachment().withLocalFileAvailable().arrange()
        var requests = 0
        everySuspend { arrangement.cellsRepository.getPreviews(assetId) } calls {
            requests++
            if (requests == 1) testDocumentPreviews.take(1).right() else testDocumentPreviews.right()
        }
        assertEquals(testNode.copy(previews = testDocumentPreviews.take(1)), useCase(assetId).getOrNull())
        assertEquals(2, requests)
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.attachmentsRepository.savePreviewUrl(assetId, testPreviews.first().url)
        }
    }

    @Test
    fun givenPendingPreviewsNeverFinish_whenRefreshing_thenRetriesAreBoundedAndNodeStillReturns() = runTest {
        val (arrangement, useCase) = Arrangement().withNodeResponseSuccess(testNode)
            .withPreviewsNotReady().withLocalAttachment().withLocalFileAvailable().arrange()
        assertEquals(testNode, useCase(assetId).getOrNull())
        verifySuspend(VerifyMode.exactly(20)) { arrangement.cellsRepository.getPreviews(assetId) }
        verifySuspend(VerifyMode.not) { arrangement.attachmentsRepository.savePreviewUrl(any(), any()) }
    }

    @Test
    fun givenThumbnailStorageFails_whenRefreshing_thenExistingBestEffortNodeResultIsPreserved() = runTest {
        val (arrangement, useCase) = Arrangement().withNodeResponseSuccess(testNode.copy(previews = testPreviews))
            .withLocalAttachment().withLocalFileAvailable().arrange()
        everySuspend { arrangement.attachmentsRepository.savePreviewUrl(any(), any()) } returns StorageFailure.DataNotFound.left()
        assertEquals(testNode.copy(previews = testPreviews), useCase(assetId).getOrNull())
    }

    @Test
    fun givenPreviewPollingIsCancelled_whenRefreshing_thenCancellationEscapes() = runTest {
        val (arrangement, useCase) = Arrangement().withNodeResponseSuccess(testNode)
            .withLocalAttachment().withLocalFileAvailable().arrange()
        everySuspend { arrangement.cellsRepository.getPreviews(any()) } throws CancellationException("preview cancelled")
        assertFailsWith<CancellationException> { useCase(assetId) }
        verifySuspend(VerifyMode.not) { arrangement.attachmentsRepository.savePreviewUrl(any(), any()) }
    }

    @Test
    fun given_NodeWithoutPreviewsYet_when_PreviewAvailabilityChecked_then_OnlyMimeTypeAndEditorsDecide() {
        val docx = "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        val node = CellNode(uuid = assetId, versionId = "versionId", path = "assetPath")
        val expectedByNode = mapOf(
            node.copy(mimeType = "image/jpg") to true,
            node.copy(mimeType = "image/*") to true,
            node.copy(mimeType = "video/*") to true,
            node.copy(mimeType = "application/pdf") to true,
            node.copy(mimeType = docx, supportedEditors = listOf("collabora")) to true,
            node.copy(mimeType = "application/zip") to false,
            node.copy(mimeType = null) to false,
        )

        // A just received file has no renditions yet: they are generated after upload, and waiting
        // for them is the whole point of asking whether previews are supported.
        listOf(null, emptyList<NodePreview>()).forEach { previews ->
            expectedByNode.forEach { (nodeOfType, expected) ->
                val checkedNode = nodeOfType.copy(previews = previews)
                assertEquals(expected, checkedNode.isPreviewSupported(), "Wrong result for $checkedNode")
            }
        }
    }

    private class Arrangement {

        val cellsRepository = mock<CellsRepository>(mode = MockMode.autoUnit)
        val attachmentsRepository = mock<CellAttachmentsRepository>(mode = MockMode.autoUnit)

        val fileSystem = FakeFileSystem()
        private var localAttachment: CellAssetContent? = null
        private var isOffline = false

        suspend fun withNodeResponseSuccess(node: CellNode = testNode) = apply {
            everySuspend { cellsRepository.getNode(any()) }.returns(node.right())
        }

        suspend fun withNodeResponseError() = apply {
            everySuspend { cellsRepository.getNode(any()) }.returns(
                NetworkFailure.ServerMiscommunication(IllegalStateException("Test")).left()
            )
        }

        suspend fun withNodeResponseError(status: HttpStatusCode) = apply {
            everySuspend { cellsRepository.getNode(any()) }.returns(
                NetworkFailure.ServerMiscommunication(
                    KaliumException.ServerError(
                        GenericAPIErrorResponse(status.value, "Test", "")
                    )
                ).left()
            )
        }

        suspend fun withLocalAttachment(attachment: CellAssetContent = testAttachment) = apply {
            localAttachment = attachment
        }

        fun withLocalFileAvailable() = apply {
            fileSystem.write(localPath.toPath()) { "".encodeToByteArray()}
        }

        fun withLocalFileMissing() = apply {
            fileSystem.delete(localPath.toPath())
        }

        fun withOfflineAsset() = apply {
            isOffline = true
        }

        suspend fun withPreviewsNotReady() = apply {
            everySuspend { cellsRepository.getPreviews(any()) }.returns(null.right())
        }

        suspend fun withPreviewsGenerationFailed() = apply {
            everySuspend { cellsRepository.getPreviews(any()) }.returns(emptyList<NodePreview>().right())
        }

        suspend fun withPreviewsReady() = apply {
            everySuspend { cellsRepository.getPreviews(any()) }.returns(testPreviews.right())
        }

        suspend fun withAssetNotFound() = apply {
            everySuspend { cellsRepository.getPreviews(any()) }.returns(
                NetworkFailure.ServerMiscommunication(
                    KaliumException.ServerError(
                        GenericAPIErrorResponse(HttpStatusCode.NotFound.value, "Test", "")
                    )
                ).left()
            )
        }

        suspend fun arrange(): Pair<Arrangement, RefreshCellAssetStateUseCaseImpl> {

            everySuspend { attachmentsRepository.setAssetTransferStatus(any(), any()) }.returns(Unit.right())
            everySuspend { attachmentsRepository.saveLocalPath(any(), any()) }.returns(Unit.right())
            everySuspend { attachmentsRepository.savePreviewUrl(any(), any()) }.returns(Unit.right())
            everySuspend { attachmentsRepository.updateAttachment(any(), any(), any(), any(), any(), any()) }.returns(Unit.right())
            everySuspend { attachmentsRepository.deleteStandaloneAsset(any()) }.returns(Unit.right())
            everySuspend { attachmentsRepository.getStandaloneAssetPathsByIds(any()) }.returns(emptyList<CellFileLocalPath>().right())
            everySuspend {
                attachmentsRepository.getAttachment(any())
            }.returns(localAttachment?.right() ?: StorageFailure.DataNotFound.left())
            everySuspend { attachmentsRepository.isAssetAvailableOffline(any()) }.returns(isOffline.right())

            return this to RefreshCellAssetStateUseCaseImpl(
                cellsRepository = cellsRepository,
                attachmentsRepository = attachmentsRepository,
                fileSystem = fileSystem
            )
        }
    }
}
