Timeline snapshots expose the optional client writing time as `MessageListItem.clientCreatedAtMillis`. Messages without a writing time return `null`. Timeline ordering still uses the server timestamp.

Recompile consumers that construct or copy `MessageListItem`. When constructing an item, pass `null` if the writing time is unknown.
