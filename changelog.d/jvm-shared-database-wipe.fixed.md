JVM session providers discard cached sessions after a shared database wipe. Opening storage during a wipe fails with `IllegalStateException` and can be retried after deletion. Calling `nuke()` on an already closed JVM file database returns false to protect a replacement file.

  - ABI: additive
  - Source: additive
  - Behavior: `UserDatabaseBuilder.isWiping` reports a JVM file deletion in progress.
  - Migration: wipe an open database before releasing it.
