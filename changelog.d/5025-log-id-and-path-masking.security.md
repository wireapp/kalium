Logs now show UUIDs, and IDs logged with `toLogString()`, as their first 7 characters and `***`, and mask file paths under known local roots. This covers the message, the session tag and exception text. Signed links no longer show a query value whose key contains `signature` or `credential`.

  - ABI: the constructor and `copy` of `KaliumConfigs` get a new parameter, `isLogMaskingRelaxed`. Recompile code that calls them. The logger adds `LogMasking`, `DelicateLogMaskingApi` and `toLogId`.
  - Source: additive
  - Behavior: `toLogString()` of an ID returns the hint. The user ID and client ID in the session tag, and in attributes read with `getInfoFromTagString`, are hints. When the text of an exception holds a UUID or a local path, log writers get its masked stack trace in the message and no exception.
  - Migration: set `KaliumConfigs(isLogMaskingRelaxed = true)` to log them in full. Lines logged before `CoreLogic` is created stay masked. IDs that code shortens itself, as in logged URLs, stay short.
