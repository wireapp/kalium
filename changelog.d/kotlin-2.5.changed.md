Kalium is built with Kotlin 2.5.0 (Mokkery 3.7.0, SKIE 0.10.17).

  - ABI: unchanged (`:logic:checkKotlinAbi` passes against the existing dumps).
  - Behavior: a consumer needs a Kotlin 2.4 or newer compiler to read Kalium's metadata, and gets `kotlin-stdlib` 2.5.0 on its runtime classpath.
