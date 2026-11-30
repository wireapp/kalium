Sync no longer gets stuck in a retry loop when the backend has no notification visible to the client, for example after every retained notification expired. The `GET /notifications/last` call made before opening the websocket, only to refresh the access token, no longer blocks the connection whatever it returns. Slow sync now records that the notification stream was empty instead of failing, and incremental sync then fetches pending events from the beginning of the stream. Each connection that still finds no notification refreshes that record. If the client was offline for more than 14 days in this state, a new slow sync runs, so expired notifications are not missed silently.

  - ABI and source: adds `CoreFailure.NotificationStreamEmpty`.
  - Migration: no action required.
