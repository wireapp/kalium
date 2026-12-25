Kalium builds the shared objects of a session once instead of on every access. Each feature scope of `UserSessionScope` is one instance; a use case without state may still be new on each read, and `:logic` depends on the Metro 1.4.5 runtime.

  - ABI: unchanged for `:logic`. `LongWorkScope` and `CellsScope` gained functions marked `@InternalKaliumApi`.
  - Source: unchanged.
  - Behavior: conversation folder changes in one session now run one at a time, because they share one lock. A `LongWorkScope` that an app creates itself reports work only after `startMonitoring()`; `UserSessionScope.longWork` is already started.
  - Migration: builds that include Kalium must use a Kotlin version supported by Metro 1.4.5. Kotlin 2.5.0 needs Metro 1.6.0 or later.
