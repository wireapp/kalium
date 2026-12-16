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

package com.wire.kalium.logic.feature.backup.legacy

/**
 * Layout of the legacy Android backup, the `.zip` format Android used before the cross-platform backup (`:domain:backup`):
 *
 * ```
 * Wire-<handle>-<timestamp>.zip
 * ├── export.json              metadata, see LegacyBackupMetadata
 * └── user-backup-database.db  plain SQLite copy of the user database
 * ```
 *
 * With a password, that archive is encrypted with ChaCha20 into `user-backup.cc20`, which is zipped again. Encryption is
 * Android only, like creating and restoring legacy backups (see `LegacyBackupScope`). The unencrypted layout and its
 * writer stay in common code because the obfuscated database copy, a debugging tool available on every platform, uses it.
 *
 * The file names are how restore recognises the archive content: do not change them.
 */
internal object LegacyBackupArchive {
    /** Written to the metadata. Must stay equal to `BackupCoder.version`, the version of the legacy encryption. */
    const val VERSION = "03"

    const val DB_FILE_NAME = "user-backup-database.db"
    const val METADATA_FILE_NAME = "export.json"
    const val ENCRYPTED_FILE_NAME = "user-backup.cc20"

    const val DB_EXTENSION = "db"
    const val METADATA_EXTENSION = "json"
    const val ENCRYPTED_EXTENSION = "cc20"

    /** Entries extracted when restoring. Anything else in the archive is ignored. */
    val ACCEPTED_FILE_NAMES: Set<String> = setOf(DB_FILE_NAME, METADATA_FILE_NAME, ENCRYPTED_FILE_NAME)
}
