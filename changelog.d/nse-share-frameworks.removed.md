Removed the `KaliumNSE` and `KaliumShare` XCFrameworks. `:nse` and `:share` remain Kotlin libraries.

  - ABI: the libraries are unchanged; the two frameworks and their `assembleKalium…XCFramework` tasks are gone.
  - Migration: export `com.wire.kalium:kalium-nse` and `com.wire.kalium:kalium-share` from a framework the host builds, linked with `-application_extension`.
