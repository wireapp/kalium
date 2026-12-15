Clients on the legacy notification stream no longer skip the messages received while offline when their empty-stream marker expired (more than 14 days offline before receiving their first notification). The slow sync that follows now keeps reading the stream from its beginning instead of saving the most recent event ID.

  - ABI: unchanged
  - Source: unchanged
  - Behavior: after an expired empty-stream marker, incremental sync replays the notifications still on the backend
