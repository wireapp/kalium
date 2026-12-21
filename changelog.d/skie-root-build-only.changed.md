Kalium applies SKIE to `:logic`, `:domain:backup`, `:nse` and `:share` only when it is the root Gradle build. A build that includes Kalium links its own Apple frameworks and runs SKIE there.

  - ABI: unchanged.
  - Behavior: an including build no longer recompiles these modules in every checkout, because SKIE no longer adds an absolute path to their compile inputs. Frameworks built from these modules through an including build get no SKIE Swift bridges; build them from Kalium itself.
