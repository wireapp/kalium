Logs now show UUIDs, and IDs logged with `toLogString()`, as their first 7 characters and `***`, and mask file paths under known local roots. This covers the message, the session tag and exception text. Signed links no longer show a query value whose key contains `signature` or `credential`.

  - ABI: additive (`LogMasking`, `DelicateLogMaskingApi`, `toLogId`). `:logic` does not change.
  - Source: additive
  - Behavior: `toLogString()` of an ID returns the hint. The user ID and client ID in the session tag, and in attributes read with `getInfoFromTagString`, are hints. When the text of an exception holds a UUID or a local path, log writers get its masked stack trace in the message and no exception.
  - Migration: set `LogMasking.showIdsAndLocalPaths = true` before you create a session to log them in full. This needs `@OptIn(DelicateLogMaskingApi::class)`. IDs that code shortens itself, as in logged URLs, stay short.
