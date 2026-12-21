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
package com.wire.kalium.cells.data

import com.wire.kalium.cells.domain.CellUploadCoordinator
import com.wire.kalium.cells.domain.CellUploadEvent
import com.wire.kalium.cells.domain.CellUploadItem
import com.wire.kalium.cells.domain.CellUploadManager
import com.wire.kalium.cells.domain.CellUploadRequest
import com.wire.kalium.cells.domain.CellUploadState
import com.wire.kalium.cells.domain.CellsRepository
import com.wire.kalium.cells.domain.isActive
import com.wire.kalium.cells.domain.model.NodeIdAndVersion
import com.wire.kalium.common.error.NetworkFailure
import com.wire.kalium.common.functional.nullableFold
import com.wire.kalium.common.functional.onFailure
import com.wire.kalium.common.functional.onSuccess
import com.wire.kalium.network.NetworkState
import com.wire.kalium.network.NetworkStateObserver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import okio.FileSystem
import okio.SYSTEM
import kotlin.uuid.Uuid

/**
 * Default [CellUploadCoordinator], scheduling uploads on top of [CellUploadManager].
 *
 * All state lives in [uploads] and is mutated exclusively by the single scheduler coroutine started in
 * `init`, which drains [commands]. Public methods only post commands, so queue and slot accounting are
 * free of locks and process in a deterministic order.
 */
@Suppress("TooManyFunctions", "LongParameterList")
internal class CellUploadCoordinatorImpl internal constructor(
    private val uploadManager: CellUploadManager,
    private val cellsRepository: CellsRepository,
    private val scope: CoroutineScope,
    private val networkStateObserver: NetworkStateObserver,
    private val maxConcurrentUploads: Int = MAX_CONCURRENT_UPLOADS,
    private val largeFileThresholdBytes: Long = LARGE_FILE_THRESHOLD_BYTES,
    private val fileSystem: FileSystem = FileSystem.SYSTEM,
) : CellUploadCoordinator {

    private val _uploads = MutableStateFlow<List<CellUploadItem>>(emptyList())
    override val uploads: StateFlow<List<CellUploadItem>> = _uploads.asStateFlow()

    override val hasActiveUploads: StateFlow<Boolean> = _uploads
        .map { items -> items.any { it.state.isActive } }
        .distinctUntilChanged()
        .stateIn(scope, SharingStarted.Eagerly, false)

    // UNLIMITED so posting a command never suspends: upload workers post from inside event collection,
    // and a worker blocked on send while the scheduler waits on that same worker would deadlock.
    private val commands = Channel<Command>(Channel.UNLIMITED)

    private data class UploadWorker(val job: Job, val cancelTransfer: MutableStateFlow<Boolean>)
    private val workers = mutableMapOf<String, UploadWorker>()
    private val scheduler: Job

    init {
        scheduler = scope.launch {
            for (command in commands) {
                handle(command)
                startEligibleUploads()
            }
        }
        // StateFlow only emits on actual changes, so this fires exactly on transitions into being connected,
        // not on every stable "still connected" tick.
        scope.launch {
            networkStateObserver.observeNetworkState().collect { state ->
                if (state is NetworkState.ConnectedWithInternet) {
                    commands.trySend(Command.ResumePaused)
                }
            }
        }
    }

    override fun enqueue(requests: List<CellUploadRequest>) {
        commands.trySend(Command.Enqueue(requests))
    }

    override fun cancel(id: String) {
        commands.trySend(Command.Cancel(id))
    }

    override suspend fun cancelAndAwait(id: String) {
        val completed = CompletableDeferred<Unit>()
        val shutdown = scheduler.invokeOnCompletion { failure ->
            completed.completeExceptionally(failure ?: CancellationException("Upload scheduler stopped"))
        }
        try {
            commands.send(Command.CancelAndAwait(id, completed))
            completed.await()
        } finally {
            shutdown.dispose()
        }
    }

    override fun cancelAll() {
        commands.trySend(Command.CancelAll(conversationId = null))
    }

    override fun cancelAll(conversationId: String) {
        commands.trySend(Command.CancelAll(conversationId))
    }

    override fun retry(id: String) {
        commands.trySend(Command.Retry(id))
    }

    override fun retryAllFailed() {
        commands.trySend(Command.RetryAllFailed(conversationId = null))
    }

    override fun retryAllFailed(conversationId: String) {
        commands.trySend(Command.RetryAllFailed(conversationId))
    }

    override fun dismiss(id: String) {
        commands.trySend(Command.Dismiss(id))
    }

    override fun dismissAll() {
        commands.trySend(Command.DismissAll(conversationId = null))
    }

    override fun dismissAll(conversationId: String) {
        commands.trySend(Command.DismissAll(conversationId))
    }

    override fun beginPreparing(fileName: String, conversationId: String): String {
        val id = Uuid.random().toString()
        commands.trySend(Command.BeginPreparing(id, fileName, conversationId))
        return id
    }

    override fun attachPreparedRequest(id: String, request: CellUploadRequest) {
        commands.trySend(Command.AttachRequest(id, request))
    }

    override fun failPreparing(id: String) {
        commands.trySend(Command.FailPreparing(id))
    }

    @Suppress("CyclomaticComplexMethod")
    private suspend fun handle(command: Command) {
        when (command) {
            is Command.Enqueue -> addItems(command.requests)
            is Command.Cancel -> cancelItem(command.id)
            is Command.CancelAndAwait -> {
                // Scheduler failure completes the caller through its invokeOnCompletion handler.
                cancelItem(command.id)
                command.completed.complete(Unit)
            }
            is Command.CancelAll -> cancelAllItems(command.conversationId)
            is Command.Retry -> requeueFailed(command.id)
            is Command.RetryAllFailed -> requeueAllFailed(command.conversationId)
            is Command.Dismiss -> dismissItem(command.id)
            is Command.DismissAll -> dismissAllItems(command.conversationId)
            is Command.BeginPreparing -> addPreparingItem(command.id, command.fileName, command.conversationId)
            is Command.AttachRequest -> attachRequest(command.id, command.request)
            is Command.FailPreparing -> removePreparingItem(command.id)
            is Command.NodeCreated -> {
                updateItem(command.id) { copy(nodeUuid = command.nodeUuid, versionId = command.versionId) }
                // The worker owns cancellation of any draft created before this queued event.
            }

            is Command.Progress -> updateProgress(command.id, command.progress)
            is Command.TransferCompleted -> publishAndFinish(command.id)
            is Command.Finished -> finishItem(command.id, command.outcome)
            Command.ResumePaused -> resumeAllPaused()
        }
    }

    private fun addPreparingItem(id: String, fileName: String, conversationId: String) {
        _uploads.update {
            it + CellUploadItem(id = id, conversationId = conversationId, state = CellUploadState.Preparing(fileName))
        }
    }

    private fun attachRequest(id: String, request: CellUploadRequest) {
        updateItem(id) { copy(request = request, state = CellUploadState.Queued) }
    }

    private fun removePreparingItem(id: String) {
        _uploads.update { items -> items.filterNot { it.id == id } }
    }

    private fun addItems(requests: List<CellUploadRequest>) {
        val items = requests.map {
            CellUploadItem(id = Uuid.random().toString(), conversationId = it.destinationFolderPath.substringBefore("/"), request = it)
        }
        _uploads.update { it + items }
    }

    private fun startEligibleUploads() {
        var next = nextAdmissibleUpload()
        while (next != null) {
            val item = next
            updateItem(item.id) { copy(state = CellUploadState.Uploading()) }
            val cancelTransfer = MutableStateFlow(false)
            workers[item.id] = UploadWorker(scope.launch { runUpload(item, cancelTransfer) }, cancelTransfer)
            next = nextAdmissibleUpload()
        }
    }

    /**
     * The queue is strictly FIFO, so only the oldest queued upload is ever considered: a large file at the
     * head holds back the smaller files behind it instead of being skipped, which keeps the order the user
     * sees stable. Files above [largeFileThresholdBytes] additionally run exclusively, occupying the whole
     * pipeline and only starting once every running upload has drained.
     */
    private fun nextAdmissibleUpload(): CellUploadItem? {
        val items = _uploads.value
        val running = items.filter { it.state is CellUploadState.Uploading }
        val next = items.firstOrNull { it.state is CellUploadState.Queued }
        val hasSlot = when {
            running.any { it.isLarge } -> false
            next == null -> false
            next.isLarge -> running.isEmpty()
            else -> running.size < maxConcurrentUploads
        }
        return next?.takeIf { hasSlot }
    }

    private suspend fun runUpload(item: CellUploadItem, cancelTransfer: StateFlow<Boolean>) {
        var nodeUuid: String? = null
        try {
            // Reuse a retained failed draft only while the manager still knows it.
            val knownNode = item.nodeUuid?.takeIf { uploadManager.isUploading(it) }
            nodeUuid = when {
                knownNode != null -> knownNode.also { uploadManager.retryUpload(it) }
                else -> createDraftNode(item) ?: return
            }
            observeUpload(item.id, nodeUuid)
        } finally {
            if (cancelTransfer.value) {
                // observeUpload's structured collector has finished before this cleanup. No scheduler
                // command is needed to discover a node created while cancelAndAwait was joining us.
                withContext(NonCancellable) { nodeUuid?.let { uploadManager.cancelUpload(it) } }
            }
        }
    }

    private suspend fun createDraftNode(item: CellUploadItem): String? {
        val request = checkNotNull(item.request) { "Queued item ${item.id} has no request" }
        val destNodePath = "${request.destinationFolderPath}/${request.fileName}"
        return uploadManager.upload(request.localPath, request.sizeBytes, destNodePath).nullableFold(
            { failure ->
                val outcome = if (failure is NetworkFailure.NoNetworkConnection) CellUploadState.Paused else CellUploadState.Failed
                commands.trySend(Command.Finished(item.id, outcome))
                null
            },
            { node ->
                commands.trySend(Command.NodeCreated(item.id, node.uuid, node.versionId))
                node.uuid
            }
        )
    }

    private suspend fun observeUpload(itemId: String, nodeUuid: String) = coroutineScope {
        val events = uploadManager.observeUpload(nodeUuid) ?: run {
            // The manager drops an upload from its registry as soon as it succeeds, so a missing flow at
            // this point means the transfer already finished.
            commands.trySend(Command.TransferCompleted(itemId))
            return@coroutineScope
        }
        val collector = launch { collectEvents(itemId, nodeUuid, events) }
        yield()
        reportOutcomeReachedBeforeSubscribing(itemId, nodeUuid)
        collector.join()
    }

    private suspend fun collectEvents(itemId: String, nodeUuid: String, events: Flow<CellUploadEvent>) {
        // Keep collecting until the scheduler records the outcome and cancels this worker.
        // Explicit cancellation joins the collector before the worker aborts its manager transfer.
        events.collect { event ->
            when (event) {
                is CellUploadEvent.UploadProgress -> commands.trySend(Command.Progress(itemId, event.progress))
                CellUploadEvent.UploadCompleted -> commands.trySend(Command.TransferCompleted(itemId))
                CellUploadEvent.UploadError -> commands.trySend(Command.Finished(itemId, failureOutcome(nodeUuid)))
                // The scheduler marks the item cancelled itself, since it is the only thing that cancels.
                CellUploadEvent.UploadCancelled -> Unit
            }
        }
    }

    /**
     * Recovers an outcome that the transfer may have reached before [collectEvents] subscribed, since the
     * manager starts uploading before handing out its event flow and that flow replays nothing. Without
     * this, a fast failure would leave the item stuck as `Uploading` and its slot occupied forever.
     */
    private fun reportOutcomeReachedBeforeSubscribing(itemId: String, nodeUuid: String) {
        val info = uploadManager.getUploadInfo(nodeUuid)
        when {
            info == null -> commands.trySend(Command.TransferCompleted(itemId))
            info.uploadFailed -> commands.trySend(Command.Finished(itemId, failureOutcome(nodeUuid)))
            else -> Unit
        }
    }

    /** [CellUploadState.Paused] when the manager recorded the failure as a lost connection, else [CellUploadState.Failed]. */
    private fun failureOutcome(nodeUuid: String): CellUploadState =
        if (uploadManager.getUploadInfo(nodeUuid)?.isConnectivityIssue == true) CellUploadState.Paused else CellUploadState.Failed

    /**
     * The transfer succeeded, but the node it created is still a draft (`x-amz-meta-draft-mode: true`) and
     * stays invisible in its folder until published. Only publishing counts as the upload finishing.
     */
    private suspend fun publishAndFinish(id: String) {
        val item = _uploads.value.firstOrNull { it.id == id && it.state is CellUploadState.Uploading } ?: return
        val nodeUuid = item.nodeUuid
        val versionId = item.versionId
        if (nodeUuid == null || versionId == null) {
            finishItem(id, CellUploadState.Failed)
            return
        }
        cellsRepository.publishDrafts(listOf(NodeIdAndVersion(nodeUuid, versionId)))
            .onSuccess { finishItem(id, CellUploadState.Completed) }
            .onFailure { finishItem(id, CellUploadState.Failed) }
    }

    private suspend fun cancelItem(id: String) {
        val item = _uploads.value.firstOrNull { it.id == id } ?: return
        when (item.state) {
            CellUploadState.Queued, CellUploadState.Paused -> Unit
            is CellUploadState.Uploading -> {
                val worker = workers.remove(id)
                if (worker != null) {
                    worker.cancelTransfer.value = true
                    worker.job.cancelAndJoin()
                } else {
                    item.nodeUuid?.let { uploadManager.cancelUpload(it) }
                }
            }
            else -> return
        }
        stopWorker(id)
        // This terminal state now follows worker cleanup and the manager's transfer join.
        updateItem(id) { copy(state = CellUploadState.Cancelled) }
    }

    private suspend fun cancelAllItems(conversationId: String?) {
        _uploads.value
            .filter { it.matches(conversationId) && it.state.isActive && it.state !is CellUploadState.Preparing }
            .forEach { cancelItem(it.id) }
    }

    /** Every item parked in [CellUploadState.Paused] goes back to the real queue and gets picked up normally. */
    private fun resumeAllPaused() {
        _uploads.update { items ->
            items.map { if (it.state is CellUploadState.Paused) it.copy(state = CellUploadState.Queued) else it }
        }
    }

    private fun requeueFailed(id: String) {
        updateItem(id) {
            if (state is CellUploadState.Failed || state is CellUploadState.Cancelled) copy(state = CellUploadState.Queued) else this
        }
    }

    private fun requeueAllFailed(conversationId: String?) {
        _uploads.value
            .filter { it.matches(conversationId) && it.state is CellUploadState.Failed }
            .forEach { requeueFailed(it.id) }
    }

    private fun dismissItem(id: String) {
        val item = _uploads.value.firstOrNull { it.id == id } ?: return
        if (item.state.isActive) return
        _uploads.update { items -> items.filterNot { it.id == id } }
        deleteLocalFile(item)
    }

    private fun dismissAllItems(conversationId: String?) {
        val finished = _uploads.value.filter { it.matches(conversationId) && !it.state.isActive }
        val finishedIds = finished.mapTo(mutableSetOf()) { it.id }
        _uploads.update { items -> items.filterNot { it.id in finishedIds } }
        finished.forEach(::deleteLocalFile)
    }

    /** A null [conversationId] means "every conversation", used by the logout-time cleanup. */
    private fun CellUploadItem.matches(conversationId: String?): Boolean =
        conversationId == null || this.conversationId == conversationId

    private fun updateProgress(id: String, progress: Float) {
        updateItem(id) {
            if (state is CellUploadState.Uploading) copy(state = CellUploadState.Uploading(progress)) else this
        }
    }

    private suspend fun finishItem(id: String, outcome: CellUploadState) {
        stopWorker(id)
        // Only a running upload can finish. This drops outcomes that race a cancellation, and the duplicate
        // reports that the recovery check above can produce.
        updateItem(id) { if (state is CellUploadState.Uploading) copy(state = outcome) else this }
        val item = _uploads.value.firstOrNull { it.id == id }
        if (item?.state is CellUploadState.Completed) {
            deleteLocalFile(item)
        }
    }

    private suspend fun stopWorker(id: String) {
        workers.remove(id)?.job?.cancelAndJoin()
    }

    private fun deleteLocalFile(item: CellUploadItem) {
        val localPath = item.request?.localPath ?: return
        val _ = runCatching { fileSystem.delete(localPath, mustExist = false) }
    }

    private fun updateItem(id: String, block: CellUploadItem.() -> CellUploadItem) {
        _uploads.update { items -> items.map { if (it.id == id) block(it) else it } }
    }

    private val CellUploadItem.isLarge: Boolean
        get() = sizeBytes > largeFileThresholdBytes

    private sealed interface Command {
        data class Enqueue(val requests: List<CellUploadRequest>) : Command
        data class Cancel(val id: String) : Command
        data class CancelAndAwait(val id: String, val completed: CompletableDeferred<Unit>) : Command
        data class CancelAll(val conversationId: String?) : Command
        data class Retry(val id: String) : Command
        data class RetryAllFailed(val conversationId: String?) : Command
        data class Dismiss(val id: String) : Command
        data class DismissAll(val conversationId: String?) : Command
        data class BeginPreparing(val id: String, val fileName: String, val conversationId: String) : Command
        data class AttachRequest(val id: String, val request: CellUploadRequest) : Command
        data class FailPreparing(val id: String) : Command
        data class NodeCreated(val id: String, val nodeUuid: String, val versionId: String) : Command
        data class Progress(val id: String, val progress: Float) : Command
        data class TransferCompleted(val id: String) : Command
        data class Finished(val id: String, val outcome: CellUploadState) : Command
        data object ResumePaused : Command
    }
}

private const val MAX_CONCURRENT_UPLOADS = 3

private const val LARGE_FILE_THRESHOLD_BYTES = 100 * 1024 * 1024L
