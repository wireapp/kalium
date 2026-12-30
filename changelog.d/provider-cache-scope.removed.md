Removed the `kalium.providerCacheScope` build property. Every `CoreLogic` now keeps its own account storage and network, as `LOCAL` did.

  - ABI: no change.
  - Behavior: with `GLOBAL`, two `CoreLogic` instances in one process no longer share an open account. Nothing changes for apps with a single `CoreLogic`.
  - Migration: remove the property from your `gradle.properties`. Leaving it there has no effect.
