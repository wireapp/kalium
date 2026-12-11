Restoring a backup on JVM and Android now only extracts archive entries into the extraction folder, matching Apple. Backups with entries pointing outside that folder (for example `../file` or absolute paths) fail to restore.

  - ABI: no change.
  - Source: no change.
  - Migration: no caller changes required.
