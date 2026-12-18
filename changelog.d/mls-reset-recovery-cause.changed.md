Both `ResetMLSConversationUseCase.invoke` overloads accept an optional
`recoveryCause` of type `MetricEvent.MlsResetCause`. With an observer configured,
a supplied cause is reported after the backend accepts the reset.

- ABI: breaking. Appending a defaulted parameter changes both published method
  signatures. Rebuild consumers against the updated SDK.
- Source and migration: existing Kotlin callers can omit `recoveryCause`.
  Implementations of `ResetMLSConversationUseCase` must add the new nullable
  parameter to both overrides.
