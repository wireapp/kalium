Each session now shares one MLS public key cache and one E2EI repository. The periodic refresh updates the keys that MLS operations use, and certificate refreshes and credential checks can no longer replace the PKI hooks of a running enrollment.

  - ABI: unchanged.
  - Source: unchanged.
  - Behavior: `ForegroundActionsUseCase` and `CheckCrlRevocationListUseCase` calls made during an E2EI enrollment wait until it ends.
