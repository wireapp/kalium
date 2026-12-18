Added `KaliumResources` and a JVM/Android `CoreLogic` constructor taking it. `KaliumResources { httpCallExecutor = executor }` runs the HTTP calls of every `CoreLogic` sharing that instance on one borrowed executor.

- Compatibility. Additive.
