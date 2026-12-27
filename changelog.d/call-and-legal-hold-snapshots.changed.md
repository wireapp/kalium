Call setup and message sending now read current call and legal hold state without subscribing to live updates. Live observers keep receiving changes.

  - Custom implementations of `ConversationDAO` must implement the new suspend function `getLegalHoldStatus`. It returns `DISABLED` for a missing conversation and propagates read errors.
