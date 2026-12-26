Account deletion now returns `DeleteAccountUseCase.Result.PendingVerification` when the server responds with `403 pending-delete`, allowing clients to explain that email verification is still pending.

- ABI: additive result subtype.
- Source: exhaustive `when` expressions over `DeleteAccountUseCase.Result` must handle `PendingVerification`.
- Migration: show pending email verification instructions for this result; successful requests and other failures retain their existing behavior.
