Storage, MLS, Proteus and E2EI failure logs now show the class of each exception in the cause chain and the stack frames. Only database, CoreCrypto and Proteus exceptions keep their message.

  - ABI: no change
  - Source: no change
  - Behavior: the text of `StorageFailure.Generic`, `CoreFailure.Unknown` and `MLSFailure.Generic` changes. Network failure logs do not change. Read `rootCause` for the original exception.
