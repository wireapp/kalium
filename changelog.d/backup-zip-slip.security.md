Restoring a backup on JVM and Android now rejects archive entries whose names would write outside the extraction folder (for example `../file` or absolute paths), matching Apple. Such backups fail to restore instead of writing files elsewhere.

  - ABI: no change.
  - Source: no change.
  - Migration: no caller changes required.
