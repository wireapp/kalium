Receiving messages uses less CPU, mainly while the app holds a WebSocket open in the background. Looking up unprocessed events no longer scans every event kept since the connection opened, and the two queries that run for each incoming message are now reused instead of compiled every time. The notification query no longer ranks every unread event in the account.

  - ABI: unchanged.
  - Source: unchanged.
  - Migration: database migration 174 adds a partial index on `Events`. No caller changes required.
