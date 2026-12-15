Added `UserSessionScope.multiPlatformBackup.verify`, so every platform can check a cross-platform backup (format, password, owner) before restoring it. `VerifyBackupUseCase`, `VerifyBackupResult` and `BackupFileFormat` are common again; on Android, `legacyBackup.verify` still also recognizes legacy backups.

  - ABI: additive
  - Source: additive
  - Behavior: no change on Android.
  - Migration: on non-Android targets, use `multiPlatformBackup.verify` before `multiPlatformBackup.restore`.
