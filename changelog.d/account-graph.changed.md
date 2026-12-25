Kalium builds the shared objects of a session once instead of on every access. `UserSessionScope.connection` now returns the same `ConnectionScope` on each read, and `:logic` depends on the Metro 1.4.5 runtime.

  - ABI: unchanged.
  - Source: unchanged.
  - Behavior: conversation folder changes in one session now run one at a time, because they share one lock.
  - Migration: builds that include Kalium must use a Kotlin version supported by Metro 1.4.5. Kotlin 2.5.0 needs Metro 1.6.0 or later.
