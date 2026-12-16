Timeline snapshots expose the optional client writing time as `MessageListItem.clientCreatedAtMillis`. Messages without a writing time return `null`. Timeline ordering still uses the server timestamp.

Existing constructor and copy signatures remain available as deprecated compatibility overloads. No database migration or caller changes are required.
