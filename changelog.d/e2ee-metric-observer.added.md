Added Android support for observing MLS and Proteus decryption and recovery metrics.
Import `MetricObserver` and `MetricEvent` from `com.wire.kalium.logic.data.analytics`.
Pass the observer to the new Android `CoreLogic` constructor to receive typed
events together with the ID of the account that produced them.

- ABI and source: the stable observer API and Android `CoreLogic` constructor overload are additive.
- Behavior and migration: consumers can opt in by supplying an observer. Existing
  `CoreLogic` calls can keep using their current constructor.
