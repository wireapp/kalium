On JVM, Kalium's databases keep their SQLite connections open between queries, as on Android and Apple: one writer and, for WAL databases, up to 8 readers. Before, every query outside a transaction opened and closed its own connection. JVM databases can now also be encrypted in SQLCipher 4's format, when given a key.

  - ABI: additive
  - Source: additive
  - Behavior: JVM consumers get `io.github.willena:sqlite-jdbc` (SQLite with SQLite3MultipleCiphers) instead of `org.xerial:sqlite-jdbc`. Both provide the `org.sqlite` classes.
  - Migration: JVM consumers that depend on `org.xerial:sqlite-jdbc` themselves should exclude it, so that only one `org.sqlite` driver is on the classpath.
