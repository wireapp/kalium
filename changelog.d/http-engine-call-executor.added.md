Added `KaliumConfigs.httpEngineConfig`. On JVM and Android, `HttpEngineConfig(callExecutor)` runs every session's HTTP calls on one shared executor, for hosts with many sessions in one process. Default behavior is unchanged.

- Compatibility. The `KaliumConfigs` constructor and `copy` signatures change. Recompile Kotlin/JVM consumers.
