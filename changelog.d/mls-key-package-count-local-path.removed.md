Removed the local count from `MLSKeyPackageCountUseCase`. It always returns the backend count now; nothing in Kalium read the local count after live sync stopped using it.

  - ABI: breaking. `invoke(fromAPI: Boolean = true)` is now `invoke()`.
  - Source: unchanged for callers that used the default. Calls passing `fromAPI` must drop the argument.
  - Behavior: unchanged for the default backend count.
