A device that lost an MLS group (for example when the team migration was killed) or fell behind it, including Mixed conversations, now rejoins it when its messages arrive, instead of dropping them forever. The rejoin runs after the event batch, each group in its own CoreCrypto transaction. Messages from before a rejoin are skipped instead of shown as "couldn't decrypt", and a replayed rejoin adds no second warning.

  - Migration: none for consumers.
