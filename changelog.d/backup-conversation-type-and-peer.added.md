Multi-platform backups now save each conversation's type and, for a 1:1, the other participant. `BackupConversation` gains `type` (`BackupConversationType.ONE_ON_ONE`, `GROUP` or `CHANNEL`) and `oneOnOnePeerId`. Restore uses the saved type instead of guessing from a blank name, so an unnamed group no longer comes back as a 1:1 and a channel comes back as a channel. It also adds the saved participant to a restored 1:1 that has no other participant. Backups made before this change still restore with the name guess.

Meetings, with their messages and reactions, are no longer saved in backups. They aren't listed as chats, and restore brought them back as regular groups.

  - ABI: additive
  - Source: additive
  - Behavior: restored 1:1s keep their participant, channels stay channels, and backups leave out meetings
