Added `KaliumResources` and a JVM/Android `CoreLogic` constructor taking it. `KaliumResources { httpCallExecutor = executor }` runs the HTTP calls of every `CoreLogic` sharing that instance on one borrowed executor.

  - ABI: additive
  - Source: additive
  - Behavior: no change unless a host passes an executor.
