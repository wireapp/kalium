On JVM, `getExtensionFromMimeType` now uses the same built-in MIME table as iOS and JS instead of Apache Tika, which is no longer a dependency.

  - ABI: no change
  - Source: no change
  - Behavior: JVM only. `image/jpeg` maps to `jpeg` (was `jpg`); unknown types return `null` (was an empty string, which produced names such as `preview.`); malformed types no longer throw; MIME parameters such as `; charset=utf-8` are ignored. Types outside the table return `null`.
  - Migration: none, unless JVM consumers rely on Tika's wider MIME coverage.
