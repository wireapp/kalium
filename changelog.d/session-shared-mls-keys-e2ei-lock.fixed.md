Each session now shares one MLS public key cache and one E2EI repository. The periodic refresh updates the keys that MLS operations use, and certificate refreshes and credential checks can no longer replace the PKI hooks while an enrollment acquires its credential.

  - ABI: unchanged.
  - Source: unchanged.
  - Behavior: `ForegroundActionsUseCase` and `CheckCrlRevocationListUseCase` calls made while an E2EI enrollment acquires its credential, sign-in included, wait until it is installed.
