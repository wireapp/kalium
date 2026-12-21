Multi-platform backups now save each conversation's type and, for a 1:1, the other participant. `BackupConversation` gains `type` (`BackupConversationType.ONE_ON_ONE` or `GROUP`) and `oneOnOnePeerId`. Restore uses the saved type instead of guessing from a blank name, so an unnamed group no longer comes back as a 1:1, and adds the saved participant to a restored 1:1 that has no other participant. Backups made before this change still restore with the name guess.

  - ABI: additive
  - Source: additive
  - Behavior: restored 1:1s keep their participant, even one who never sent a message
