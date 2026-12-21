The iOS share extension can mention conversation members. `KaliumShareSender.members` lists a conversation's members, `KaliumShareOutbox.askAppForMembers` and `appMembers` ask the app while it owns the account, and `KaliumShareRequest.mentions` sends the mentions, directly or through the app.

  - ABI: `KaliumShareRequest` has a new `mentions` field, so Swift callers pass it.
  - Behavior: a mention is sent only while it names a member of the conversation, or everyone in a group; any other stays plain text.
