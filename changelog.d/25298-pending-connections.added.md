Search results and user profiles can now expose a pending-connection `ContactStatus`. `UserSearchDetails.contactStatus` carries the status, and `SearchScope.refreshContactStatuses` refreshes statuses for a set of users.

- Compatibility. The `UserSearchDetails` constructor, `copy`, and `componentN` signatures change. Recompile Kotlin/JVM consumers and rebuild Apple frameworks.
- Migration. Call `refreshContactStatuses` to update the status of displayed users.
