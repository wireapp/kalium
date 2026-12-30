Messages from group conversations no longer stay in the delivery confirmation queue. They were never confirmed or removed, so every later confirmation run looked up each of those conversations again. A one-to-one message that arrives while a confirmation is being sent now stays queued instead of losing its confirmation.

  - ABI: unchanged.
  - Source: unchanged.
  - Migration: no caller changes required.
