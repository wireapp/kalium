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
package com.wire.kalium.cells

import com.wire.kalium.cells.data.CellAttachmentsDataSource
import com.wire.kalium.cells.data.CellConfigDataSource
import com.wire.kalium.cells.data.CellConversationDataSource
import com.wire.kalium.cells.data.CellFileDataSource
import com.wire.kalium.cells.data.CellUploadCoordinatorImpl
import com.wire.kalium.cells.data.CellUploadManagerImpl
import com.wire.kalium.cells.data.CellUsersDataSource
import com.wire.kalium.cells.data.CellsApiImpl
import com.wire.kalium.cells.data.CellsAwsClient
import com.wire.kalium.cells.data.CellsDataSource
import com.wire.kalium.cells.data.FileDownloader
import com.wire.kalium.cells.data.MessageAttachmentDraftDataSource
import com.wire.kalium.cells.data.cellsAwsClient
import com.wire.kalium.cells.data.installCellsS3HttpTimeout
import com.wire.kalium.cells.data.fileDownloader
import com.wire.kalium.cells.domain.CellAttachmentDraftUploads
import com.wire.kalium.cells.domain.CellAttachmentDraftUploadsImpl
import com.wire.kalium.cells.domain.CellAttachmentsRepository
import com.wire.kalium.cells.domain.CellConfigRepository
import com.wire.kalium.cells.domain.CellConversationRepository
import com.wire.kalium.cells.domain.CellFileRepository
import com.wire.kalium.cells.domain.CellUploadCoordinator
import com.wire.kalium.cells.domain.CellUploadManager
import com.wire.kalium.cells.domain.CellUsersRepository
import com.wire.kalium.cells.domain.CellsApi
import com.wire.kalium.cells.domain.CellsRepository
import com.wire.kalium.cells.domain.MessageAttachmentDraftRepository
import com.wire.kalium.cells.domain.NodeServiceBuilder
import com.wire.kalium.cells.domain.SelfTeamIdProvider
import com.wire.kalium.cells.domain.SelfTeamIdProviderImpl
import com.wire.kalium.cells.domain.usecase.AddAttachmentDraftUseCase
import com.wire.kalium.cells.domain.usecase.AddAttachmentDraftUseCaseImpl
import com.wire.kalium.cells.domain.usecase.CheckCellNodeAvailabilityUseCase
import com.wire.kalium.cells.domain.usecase.CheckCellNodeAvailabilityUseCaseImpl
import com.wire.kalium.cells.domain.usecase.DeleteCellAssetUseCase
import com.wire.kalium.cells.domain.usecase.DeleteCellAssetUseCaseImpl
import com.wire.kalium.cells.domain.usecase.DeleteCellAssetsUseCase
import com.wire.kalium.cells.domain.usecase.DeleteCellAssetsUseCaseImpl
import com.wire.kalium.cells.domain.usecase.DeleteMessageAttachmentsUseCase
import com.wire.kalium.cells.domain.usecase.DeleteMessageAttachmentsUseCaseImpl
import com.wire.kalium.cells.domain.usecase.EmptyRecycleBinUseCase
import com.wire.kalium.cells.domain.usecase.EmptyRecycleBinUseCaseImpl
import com.wire.kalium.cells.domain.usecase.GetAllTagsUseCase
import com.wire.kalium.cells.domain.usecase.GetAllTagsUseCaseImpl
import com.wire.kalium.cells.domain.usecase.GetCellFileUseCase
import com.wire.kalium.cells.domain.usecase.GetCellFileUseCaseImpl
import com.wire.kalium.cells.domain.usecase.GetCellFilesPagedUseCase
import com.wire.kalium.cells.domain.usecase.GetCellFilesPagedUseCaseImpl
import com.wire.kalium.cells.domain.usecase.GetCellConversationsPagedUseCase
import com.wire.kalium.cells.domain.usecase.GetCellConversationsPagedUseCaseImpl
import com.wire.kalium.cells.domain.usecase.GetCellGroupConversationsUseCase
import com.wire.kalium.cells.domain.usecase.GetEditorUrlUseCase
import com.wire.kalium.cells.domain.usecase.GetEditorUrlUseCaseImpl
import com.wire.kalium.cells.domain.usecase.GetPdfPreviewUrlUseCase
import com.wire.kalium.cells.domain.usecase.GetPdfPreviewUrlUseCaseImpl
import com.wire.kalium.cells.domain.usecase.GetFoldersUseCase
import com.wire.kalium.cells.domain.usecase.GetFoldersUseCaseImpl
import com.wire.kalium.cells.domain.usecase.GetCellGroupConversationsUseCaseImpl
import com.wire.kalium.cells.domain.usecase.GetMessageAttachmentUseCase
import com.wire.kalium.cells.domain.usecase.GetMessageAttachmentUseCaseImpl
import com.wire.kalium.cells.domain.usecase.GetMessageAttachmentsUseCase
import com.wire.kalium.cells.domain.usecase.GetMessageAttachmentsUseCaseImpl
import com.wire.kalium.cells.domain.usecase.GetOwnersUseCase
import com.wire.kalium.cells.domain.usecase.GetOwnersUseCaseImpl
import com.wire.kalium.cells.domain.usecase.GetPaginatedNodesUseCase
import com.wire.kalium.cells.domain.usecase.GetPaginatedNodesUseCaseImpl
import com.wire.kalium.cells.domain.usecase.GetWireCellConfigurationUseCase
import com.wire.kalium.cells.domain.usecase.GetWireCellConfigurationUseCaseImpl
import com.wire.kalium.cells.domain.usecase.IsAtLeastOneCellAvailableUseCase
import com.wire.kalium.cells.domain.usecase.IsAtLeastOneCellAvailableUseCaseImpl
import com.wire.kalium.cells.domain.usecase.MoveNodeUseCase
import com.wire.kalium.cells.domain.usecase.MoveNodeUseCaseImpl
import com.wire.kalium.cells.domain.usecase.MoveNodesUseCase
import com.wire.kalium.cells.domain.usecase.MoveNodesUseCaseImpl
import com.wire.kalium.cells.domain.usecase.ObserveAttachmentDraftsUseCase
import com.wire.kalium.cells.domain.usecase.ObserveAttachmentDraftsUseCaseImpl
import com.wire.kalium.cells.domain.usecase.PublishAttachmentsUseCase
import com.wire.kalium.cells.domain.usecase.PublishAttachmentsUseCaseImpl
import com.wire.kalium.cells.domain.usecase.RefreshCellAssetStateUseCase
import com.wire.kalium.cells.domain.usecase.RefreshCellAssetStateUseCaseImpl
import com.wire.kalium.cells.domain.usecase.RemoveAttachmentDraftUseCase
import com.wire.kalium.cells.domain.usecase.RemoveAttachmentDraftUseCaseImpl
import com.wire.kalium.cells.domain.usecase.RemoveAttachmentDraftsUseCase
import com.wire.kalium.cells.domain.usecase.RemoveAttachmentDraftsUseCaseImpl
import com.wire.kalium.cells.domain.usecase.RemoveNodeTagsUseCase
import com.wire.kalium.cells.domain.usecase.RemoveNodeTagsUseCaseImpl
import com.wire.kalium.cells.domain.usecase.ReplaceCellFileContentUseCase
import com.wire.kalium.cells.domain.usecase.ReplaceCellFileContentUseCaseImpl
import com.wire.kalium.cells.domain.usecase.RenameNodeUseCase
import com.wire.kalium.cells.domain.usecase.RenameNodeUseCaseImpl
import com.wire.kalium.cells.domain.usecase.RestoreNodeFromRecycleBinUseCase
import com.wire.kalium.cells.domain.usecase.RestoreNodeFromRecycleBinUseCaseImpl
import com.wire.kalium.cells.domain.usecase.RestoreNodesFromRecycleBinUseCase
import com.wire.kalium.cells.domain.usecase.RestoreNodesFromRecycleBinUseCaseImpl
import com.wire.kalium.cells.domain.usecase.RetryAttachmentUploadUseCase
import com.wire.kalium.cells.domain.usecase.RetryAttachmentUploadUseCaseImpl
import com.wire.kalium.cells.domain.usecase.UpdateNodeTagsUseCase
import com.wire.kalium.cells.domain.usecase.UpdateNodeTagsUseCaseImpl
import com.wire.kalium.cells.domain.usecase.create.CreateDocumentFileUseCase
import com.wire.kalium.cells.domain.usecase.create.CreateDocumentFileUseCaseImpl
import com.wire.kalium.cells.domain.usecase.create.CreateFolderUseCase
import com.wire.kalium.cells.domain.usecase.create.CreateFolderUseCaseImpl
import com.wire.kalium.cells.domain.usecase.create.CreatePresentationFileUseCase
import com.wire.kalium.cells.domain.usecase.create.CreatePresentationFileUseCaseImpl
import com.wire.kalium.cells.domain.usecase.create.CreateSpreadsheetFileUseCase
import com.wire.kalium.cells.domain.usecase.create.CreateSpreadsheetFileUseCaseImpl
import com.wire.kalium.cells.domain.usecase.download.DownloadCellFileUseCase
import com.wire.kalium.cells.domain.usecase.download.DownloadCellFileUseCaseImpl
import com.wire.kalium.cells.domain.usecase.download.DownloadCellVersionUseCase
import com.wire.kalium.cells.domain.usecase.download.DownloadCellVersionUseCaseImpl
import com.wire.kalium.cells.domain.usecase.publiclink.CreatePublicLinkPasswordUseCase
import com.wire.kalium.cells.domain.usecase.publiclink.CreatePublicLinkPasswordUseCaseImpl
import com.wire.kalium.cells.domain.usecase.publiclink.CreatePublicLinkUseCase
import com.wire.kalium.cells.domain.usecase.publiclink.CreatePublicLinkUseCaseImpl
import com.wire.kalium.cells.domain.usecase.publiclink.DeletePublicLinkUseCase
import com.wire.kalium.cells.domain.usecase.publiclink.DeletePublicLinkUseCaseImpl
import com.wire.kalium.cells.domain.usecase.publiclink.GetPublicLinkPasswordUseCase
import com.wire.kalium.cells.domain.usecase.publiclink.GetPublicLinkPasswordUseCaseImpl
import com.wire.kalium.cells.domain.usecase.publiclink.GetPublicLinkUseCase
import com.wire.kalium.cells.domain.usecase.publiclink.GetPublicLinkUseCaseImpl
import com.wire.kalium.cells.domain.usecase.publiclink.SetPublicLinkExpirationUseCase
import com.wire.kalium.cells.domain.usecase.publiclink.SetPublicLinkExpirationUseCaseImpl
import com.wire.kalium.cells.domain.usecase.publiclink.UpdatePublicLinkPasswordUseCase
import com.wire.kalium.cells.domain.usecase.publiclink.UpdatePublicLinkPasswordUseCaseImpl
import com.wire.kalium.cells.domain.usecase.versioning.GetNodeVersionsUseCase
import com.wire.kalium.cells.domain.usecase.versioning.GetNodeVersionsUseCaseImpl
import com.wire.kalium.cells.domain.usecase.versioning.RestoreNodeVersionUseCase
import com.wire.kalium.cells.domain.usecase.versioning.RestoreNodeVersionUseCaseImpl
import com.wire.kalium.cells.domain.usecase.offline.DeleteOfflineFileUseCase
import com.wire.kalium.cells.domain.usecase.offline.DeleteOfflineFileUseCaseImpl
import com.wire.kalium.cells.domain.usecase.GetConversationNameUseCase
import com.wire.kalium.cells.domain.usecase.GetConversationNameUseCaseImpl
import com.wire.kalium.cells.domain.usecase.GetUserNameUseCase
import com.wire.kalium.cells.domain.usecase.GetUserNameUseCaseImpl
import com.wire.kalium.cells.domain.usecase.ObserveIsAtLeastOneCellAvailableUseCase
import com.wire.kalium.cells.domain.usecase.ObserveIsAtLeastOneCellAvailableUseCaseImpl
import com.wire.kalium.cells.domain.usecase.offline.GetOfflineFileUseCase
import com.wire.kalium.cells.domain.usecase.offline.GetOfflineFileUseCaseImpl
import com.wire.kalium.cells.domain.usecase.offline.ObserveOfflineFilesUseCase
import com.wire.kalium.cells.domain.usecase.offline.ObserveOfflineFilesUseCaseImpl
import com.wire.kalium.cells.domain.usecase.offline.ObserveOfflineFilesByConversationUseCase
import com.wire.kalium.cells.domain.usecase.offline.ObserveOfflineFilesByConversationUseCaseImpl
import com.wire.kalium.cells.domain.usecase.offline.SaveOfflineFileUseCase
import com.wire.kalium.cells.domain.usecase.offline.SaveOfflineFileUseCaseImpl
import com.wire.kalium.cells.sdk.kmp.api.NodeServiceApi
import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.network.NetworkStateObserver
import com.wire.kalium.network.api.base.authenticated.AccessTokenApi
import com.wire.kalium.network.session.SessionManager
import com.wire.kalium.persistence.dao.UserDAO
import com.wire.kalium.persistence.dao.cellfile.CellFileDao
import com.wire.kalium.persistence.dao.conversation.ConversationDAO
import com.wire.kalium.persistence.dao.message.attachment.MessageAttachmentsDao
import com.wire.kalium.persistence.dao.messageattachment.MessageAttachmentDraftDao
import com.wire.kalium.persistence.dao.publiclink.PublicLinkDao
import com.wire.kalium.persistence.dao.UserConfigDAO
import com.wire.kalium.persistence.dao.member.MemberDAO
import com.wire.kalium.util.InternalKaliumApi
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpRedirect
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.job
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.cancel
import okio.FileSystem
import okio.SYSTEM
import kotlin.coroutines.CoroutineContext

public class CellsScope(
    private val cellsClient: HttpClient,
    private val dao: CellScopeDao,
    private val sessionManager: SessionManager,
    private val accessTokenApi: AccessTokenApi,
    private val userId: UserId,
    private val networkStateObserver: NetworkStateObserver,
) : CoroutineScope {

    public data class CellScopeDao(
        val attachmentDraftDao: MessageAttachmentDraftDao,
        val conversationsDao: ConversationDAO,
        val attachmentsDao: MessageAttachmentsDao,
        val cellFileDao: CellFileDao,
        val userDao: UserDAO,
        val memberDao: MemberDAO,
        val publicLinkDao: PublicLinkDao,
        val userConfigDAO: UserConfigDAO,
    )

    override val coroutineContext: CoroutineContext = SupervisorJob()

    /**
     * A dedicated minimalist HttpClient for downloads
     */
    public val downloadHttpClient: HttpClient by lazy {
        HttpClient(cellsClient.engine) {
            followRedirects = true
            install(HttpRedirect) {
                checkHttpMethod = false
                allowHttpsDowngrade = false
            }
        }.closedWithScope()
    }

    private val cellsCredentialsProvider: CellsCredentialsProvider by lazy {
        CellsCredentialsProviderImpl(getCellConfig)
    }

    private val cellAwsClient: CellsAwsClient by lazy {
        val s3Client = HttpClient(cellsClient.engine) { installCellsS3HttpTimeout() }.closedWithScope()
        cellsAwsClient(s3Client, cellsCredentialsProvider, sessionManager, accessTokenApi)
    }

    /** The account's engine cannot finish closing while a client created on it is open. */
    private fun HttpClient.closedWithScope(): HttpClient {
        this@CellsScope.coroutineContext.job.invokeOnCompletion { close() }
        return this
    }

    private val nodeServiceApiMutex = Mutex()
    private var _nodeServiceApi: NodeServiceApi? = null

    private suspend fun getNodeServiceApiCached(): NodeServiceApi {
        // If already initialized, return it
        _nodeServiceApi?.let { return it }

        // Lock to ensure only one coroutine initializes
        return nodeServiceApiMutex.withLock {
            _nodeServiceApi ?: NodeServiceBuilder
                .withHttpClient(cellsClient)
                .withCredentials(cellsCredentialsProvider)
                .build()
                .also { _nodeServiceApi = it }
        }
    }

    private val cellsApi: CellsApi by lazy {
        CellsApiImpl(getNodeServiceApi = { getNodeServiceApiCached() })
    }

    private val cellsRepository: CellsRepository by lazy {
        CellsDataSource(
            cellsApi = cellsApi,
            publicLinkDao = dao.publicLinkDao,
            awsClient = cellAwsClient,
            fileSystem = FileSystem.SYSTEM
        )
    }

    private val cellsConversationRepository: CellConversationRepository by lazy {
        CellConversationDataSource(dao.conversationsDao)
    }

    private val cellAttachmentsRepository: CellAttachmentsRepository by lazy {
        CellAttachmentsDataSource(dao.attachmentsDao, dao.cellFileDao)
    }

    public val messageAttachmentsDraftRepository: MessageAttachmentDraftRepository by lazy {
        MessageAttachmentDraftDataSource(dao.attachmentDraftDao)
    }

    private val usersRepository: CellUsersRepository by lazy {
        CellUsersDataSource(dao.userDao, dao.memberDao)
    }

    private val cellConfigRepository: CellConfigRepository by lazy {
        CellConfigDataSource(dao.userConfigDAO)
    }

    private val cellFileRepository: CellFileRepository by lazy {
        CellFileDataSource(dao.cellFileDao)
    }

    public val fileSharing: CellFileSharing by lazy { CellFileSharing(cellsRepository) }

    public val uploadManager: CellUploadManager by lazy {
        CellUploadManagerImpl(
            repository = cellsRepository,
            uploadScope = this,
        )
    }

    private val uploadCoordinatorLazy = lazy {
        CellUploadCoordinatorImpl(
            uploadManager = uploadManager,
            cellsRepository = cellsRepository,
            scope = this,
            networkStateObserver = networkStateObserver,
        )
    }
    public val uploadCoordinator: CellUploadCoordinator by uploadCoordinatorLazy

    /** Cancels everything that runs in this scope, and the uploads if there ever were any. */
    @InternalKaliumApi
    public fun stop() {
        if (uploadCoordinatorLazy.isInitialized()) {
            uploadCoordinator.cancelAll()
            uploadCoordinator.dismissAll()
        }
        cancel()
    }

    private val draftUploads: CellAttachmentDraftUploadsImpl by lazy { CellAttachmentDraftUploadsImpl(this) }
    public val attachmentDraftUploads: CellAttachmentDraftUploads get() = draftUploads

    public val addAttachment: AddAttachmentDraftUseCase by lazy {
        AddAttachmentDraftUseCaseImpl(uploadManager, cellsConversationRepository, messageAttachmentsDraftRepository, this, draftUploads)
    }

    public val removeAttachment: RemoveAttachmentDraftUseCase by lazy {
        RemoveAttachmentDraftUseCaseImpl(uploadManager, messageAttachmentsDraftRepository, cellsRepository)
    }

    public val removeAttachments: RemoveAttachmentDraftsUseCase by lazy {
        RemoveAttachmentDraftsUseCaseImpl(messageAttachmentsDraftRepository)
    }

    public val observeAttachments: ObserveAttachmentDraftsUseCase by lazy {
        ObserveAttachmentDraftsUseCaseImpl(messageAttachmentsDraftRepository, uploadManager, draftUploads = draftUploads)
    }

    public val replaceFileContent: ReplaceCellFileContentUseCase by lazy {
        ReplaceCellFileContentUseCaseImpl(cellsRepository, cellsConversationRepository)
    }

    public val publishAttachments: PublishAttachmentsUseCase by lazy {
        PublishAttachmentsUseCaseImpl(cellsRepository)
    }

    private val selfTeamIdProvider: SelfTeamIdProvider by lazy {
        SelfTeamIdProviderImpl(userId, usersRepository)
    }

    public val observeFiles: GetPaginatedNodesUseCase by lazy {
        GetPaginatedNodesUseCaseImpl(
            cellsRepository,
            cellsConversationRepository,
            cellAttachmentsRepository,
            usersRepository,
            selfTeamIdProvider,
        )
    }

    public val observePagedFiles: GetCellFilesPagedUseCase by lazy {
        GetCellFilesPagedUseCaseImpl(observeFiles)
    }

    public val downloadCellFile: DownloadCellFileUseCase by lazy {
        DownloadCellFileUseCaseImpl(cellsRepository, cellAttachmentsRepository)
    }

    private val fileDownloader: FileDownloader
        get() = fileDownloader(httpClient = downloadHttpClient)

    public val refreshAsset: RefreshCellAssetStateUseCase by lazy {
        RefreshCellAssetStateUseCaseImpl(cellsRepository, cellAttachmentsRepository)
    }

    public val deleteAttachmentsUseCase: DeleteMessageAttachmentsUseCase by lazy {
        DeleteMessageAttachmentsUseCaseImpl(cellsRepository, cellAttachmentsRepository)
    }

    public val deleteCellAssetUseCase: DeleteCellAssetUseCase by lazy {
        DeleteCellAssetUseCaseImpl(cellsRepository, cellAttachmentsRepository)
    }

    public val deleteCellAssetsUseCase: DeleteCellAssetsUseCase by lazy {
        DeleteCellAssetsUseCaseImpl(cellsRepository, cellAttachmentsRepository)
    }

    public val createPublicLinkUseCase: CreatePublicLinkUseCase by lazy {
        CreatePublicLinkUseCaseImpl(cellsCredentialsProvider, cellsRepository)
    }

    public val getPublicLinkUseCase: GetPublicLinkUseCase by lazy {
        GetPublicLinkUseCaseImpl(cellsCredentialsProvider, cellsRepository)
    }

    public val deletePublicLinkUseCase: DeletePublicLinkUseCase by lazy {
        DeletePublicLinkUseCaseImpl(cellsRepository)
    }

    public val retryAttachmentUpload: RetryAttachmentUploadUseCase by lazy {
        RetryAttachmentUploadUseCaseImpl(uploadManager, messageAttachmentsDraftRepository, this, draftUploads)
    }

    public val createFolderUseCase: CreateFolderUseCase by lazy {
        CreateFolderUseCaseImpl(cellsRepository)
    }
    public val createSpreadsheetFileUseCase: CreateSpreadsheetFileUseCase by lazy {
        CreateSpreadsheetFileUseCaseImpl(cellsRepository)
    }
    public val createPresentationFileUseCase: CreatePresentationFileUseCase by lazy {
        CreatePresentationFileUseCaseImpl(cellsRepository)
    }
    public val createDocumentFileUseCase: CreateDocumentFileUseCase by lazy {
        CreateDocumentFileUseCaseImpl(cellsRepository)
    }
    public val moveNodeUseCase: MoveNodeUseCase by lazy {
        MoveNodeUseCaseImpl(cellsRepository)
    }
    public val moveNodesUseCase: MoveNodesUseCase by lazy {
        MoveNodesUseCaseImpl(cellsRepository)
    }
    public val getFoldersUseCase: GetFoldersUseCase by lazy {
        GetFoldersUseCaseImpl(cellsRepository)
    }
    public val restoreNodeFromRecycleBin: RestoreNodeFromRecycleBinUseCase by lazy {
        RestoreNodeFromRecycleBinUseCaseImpl(cellsRepository, cellAttachmentsRepository)
    }
    public val restoreNodesFromRecycleBin: RestoreNodesFromRecycleBinUseCase by lazy {
        RestoreNodesFromRecycleBinUseCaseImpl(cellsRepository, cellAttachmentsRepository)
    }
    public val emptyRecycleBin: EmptyRecycleBinUseCase by lazy {
        EmptyRecycleBinUseCaseImpl(cellsRepository)
    }
    public val getAllTags: GetAllTagsUseCase by lazy {
        GetAllTagsUseCaseImpl(cellsRepository)
    }
    public val updateNodeTagsUseCase: UpdateNodeTagsUseCase by lazy {
        UpdateNodeTagsUseCaseImpl(cellsRepository)
    }
    public val removeNodeTagsUseCase: RemoveNodeTagsUseCase by lazy {
        RemoveNodeTagsUseCaseImpl(cellsRepository)
    }
    public val renameNodeUseCase: RenameNodeUseCase by lazy {
        RenameNodeUseCaseImpl(cellsRepository, cellAttachmentsRepository)
    }

    public val isCellAvailable: IsAtLeastOneCellAvailableUseCase by lazy {
        IsAtLeastOneCellAvailableUseCaseImpl(cellsConversationRepository)
    }
    public val observeIsCellAvailable: ObserveIsAtLeastOneCellAvailableUseCase by lazy {
        ObserveIsAtLeastOneCellAvailableUseCaseImpl(cellsConversationRepository)
    }

    public val getMessageAttachmentUseCase: GetMessageAttachmentUseCase by lazy {
        GetMessageAttachmentUseCaseImpl(cellAttachmentsRepository)
    }
    public val getOwnersUseCase: GetOwnersUseCase by lazy {
        GetOwnersUseCaseImpl(usersRepository)
    }

    public val getCellGroupConversationsUseCase: GetCellGroupConversationsUseCase by lazy {
        GetCellGroupConversationsUseCaseImpl(cellsConversationRepository)
    }

    public val getCellConversationsPagedUseCase: GetCellConversationsPagedUseCase by lazy {
        GetCellConversationsPagedUseCaseImpl(cellsConversationRepository)
    }

    public val getMessageAttachmentsUseCase: GetMessageAttachmentsUseCase by lazy {
        GetMessageAttachmentsUseCaseImpl(cellAttachmentsRepository)
    }

    public val getCellFileUseCase: GetCellFileUseCase by lazy {
        GetCellFileUseCaseImpl(cellsRepository)
    }
    public val checkCellNodeAvailability: CheckCellNodeAvailabilityUseCase by lazy {
        CheckCellNodeAvailabilityUseCaseImpl(cellsRepository, cellAttachmentsRepository)
    }

    public val createPublicLinkPasswordUseCase: CreatePublicLinkPasswordUseCase by lazy {
        CreatePublicLinkPasswordUseCaseImpl(cellsRepository)
    }

    public val updatePublicLinkPasswordUseCase: UpdatePublicLinkPasswordUseCase by lazy {
        UpdatePublicLinkPasswordUseCaseImpl(cellsRepository)
    }

    public val getPublicLinkPassword: GetPublicLinkPasswordUseCase by lazy {
        GetPublicLinkPasswordUseCaseImpl(cellsRepository)
    }

    public val setPublicLinkExpiration: SetPublicLinkExpirationUseCase by lazy {
        SetPublicLinkExpirationUseCaseImpl(cellsRepository)
    }

    public val getEditorUrl: GetEditorUrlUseCase by lazy {
        GetEditorUrlUseCaseImpl(cellsRepository)
    }

    public val getPdfPreviewUrl: GetPdfPreviewUrlUseCase by lazy {
        GetPdfPreviewUrlUseCaseImpl(cellsRepository)
    }

    public val getNodeVersions: GetNodeVersionsUseCase by lazy {
        GetNodeVersionsUseCaseImpl(cellsRepository)
    }

    public val restoreNodeVersion: RestoreNodeVersionUseCase by lazy {
        RestoreNodeVersionUseCaseImpl(cellsRepository)
    }
    public val downloadCellVersion: DownloadCellVersionUseCase by lazy {
        DownloadCellVersionUseCaseImpl(fileDownloader)
    }

    public val getCellConfig: GetWireCellConfigurationUseCase by lazy {
        GetWireCellConfigurationUseCaseImpl(cellConfigRepository)
    }

    public val saveOfflineFile: SaveOfflineFileUseCase by lazy {
        SaveOfflineFileUseCaseImpl(cellFileRepository)
    }

    public val deleteOfflineFile: DeleteOfflineFileUseCase by lazy {
        DeleteOfflineFileUseCaseImpl(cellFileRepository)
    }

    public val observeOfflineFiles: ObserveOfflineFilesUseCase by lazy {
        ObserveOfflineFilesUseCaseImpl(cellFileRepository)
    }

    public val observeOfflineFilesByConversation: ObserveOfflineFilesByConversationUseCase by lazy {
        ObserveOfflineFilesByConversationUseCaseImpl(cellFileRepository)
    }

    public val getOfflineFile: GetOfflineFileUseCase by lazy {
        GetOfflineFileUseCaseImpl(cellFileRepository)
    }

    public val getConversationName: GetConversationNameUseCase by lazy {
        GetConversationNameUseCaseImpl(cellsConversationRepository)
    }

    public val getUserName: GetUserNameUseCase by lazy {
        GetUserNameUseCaseImpl(usersRepository)
    }
}
