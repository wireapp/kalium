`getExtensionFromMimeType` now uses one built-in MIME table on JVM, iOS/macOS and JS. Apache Tika is no longer a JVM dependency. Android still uses `MimeTypeMap`.

  - ABI: no change
  - Source: no change
  - Behavior (JVM): `image/jpeg` maps to `jpeg` (was `jpg`); unknown types return `null` (was an empty string, which produced names such as `preview.`); malformed types no longer throw; types outside the table return `null`.
  - Behavior (JVM, iOS/macOS, JS): MIME parameters such as `; charset=utf-8` and surrounding whitespace are ignored; `audio/mp3`, `audio/mp4`, `audio/x-m4a` and `video/quicktime` now map to an extension; JS also maps `application/pdf` and `application/zip`.
  - Migration: none, unless JVM consumers rely on Tika's wider MIME coverage.
