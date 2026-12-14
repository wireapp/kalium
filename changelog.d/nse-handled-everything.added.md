Added `KaliumNSEResult.handledEverything`, set when receiving caught up live, processed the whole queue and posted every unnotified alert, so the host can remove a generic "new messages" alert.

  - ABI: additive
  - Source: additive
  - Behavior: no behavior change until the host reads it.
  - Migration: none.
