Removed the temporary Apple suspension diagnostics for account locks and database operations.

  - ABI/source: `AppleSuspensionDiagnostics` is gone from `core-logger`.
  - Behavior: account locking and database access are unchanged. The `SuspensionDiagnostics` records no longer appear in OSLog.
  - Migration: remove calls to `AppleSuspensionDiagnostics.setBackgrounded` and `AppleSuspensionDiagnostics.snapshot`.
