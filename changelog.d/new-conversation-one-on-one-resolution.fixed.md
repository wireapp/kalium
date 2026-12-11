New 1:1 conversations from conversation-created events now queue the 1:1 resolution and start it once sync is live, as accepted connections do, instead of resolving inside the receive batch. A failed resolution stays queued for a later retry instead of only being logged, and an event without other members no longer throws.

  - Until the queue is drained, a brand-new 1:1 does not appear in the conversation list.
