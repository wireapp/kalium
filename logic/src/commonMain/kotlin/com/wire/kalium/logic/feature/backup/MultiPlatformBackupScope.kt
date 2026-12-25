package com.wire.kalium.logic.feature.backup

import kotlinx.coroutines.CoroutineDispatcher

public class MultiPlatformBackupScope internal constructor(private val account: MultiPlatformBackupAccessors) {
    public val create: CreateMPBackupUseCase get() = account.createMPBackup

    /** Checks a cross-platform backup before [restore]. On Android, `LegacyBackupScope.verify` also recognizes legacy backups. */
    public val verify: VerifyBackupUseCase get() = account.verifyMPBackup

    public val restore: RestoreMPBackupUseCase get() = account.restoreMPBackup.create(progressDispatcher = null)

    /**
     * Creates a restore use case that dispatches progress callbacks on [progressDispatcher].
     * This allows consumers without a UI main dispatcher to restore history.
     * The existing `restore` property continues to dispatch progress on the main dispatcher.
     */
    public fun restore(progressDispatcher: CoroutineDispatcher): RestoreMPBackupUseCase =
        account.restoreMPBackup.create(progressDispatcher)
}

/** What [MultiPlatformBackupScope] reads from the account graph. Each read creates only the object that is read. */
internal interface MultiPlatformBackupAccessors {
    val createMPBackup: CreateMPBackupUseCase
    val verifyMPBackup: VerifyBackupUseCase
    val restoreMPBackup: RestoreMPBackupUseCaseFactory
}

/** Without a dispatcher, progress is reported on the main dispatcher. */
internal fun interface RestoreMPBackupUseCaseFactory {
    fun create(progressDispatcher: CoroutineDispatcher?): RestoreMPBackupUseCase
}
