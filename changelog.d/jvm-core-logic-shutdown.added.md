JVM hosts can now call `CoreLogic.shutdown()` to stop managed scopes and release the global database and file-backed account databases without deleting stored sessions. Shared storage stays open for other owners, and cached in-memory account data survives. Call it from a host-owned coroutine before discarding the instance.

  - ABI: additive
  - Source: additive
  - Behavior: shutdown is permanent for the instance and safe to call repeatedly.
  - Migration: no action required.
