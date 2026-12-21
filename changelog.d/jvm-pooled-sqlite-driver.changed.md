On JVM, Kalium's databases keep their SQLite connections open between queries, as on Android and Apple: one writer and, for WAL databases, up to 8 readers. Before, every query outside a transaction opened and closed its own connection.

  - ABI: unchanged
  - Source: unchanged
  - Behavior: JVM queries reuse open connections instead of opening one per statement.
  - Migration: no action required.
