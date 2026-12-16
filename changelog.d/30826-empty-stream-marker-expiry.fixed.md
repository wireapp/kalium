Clients on the legacy notification stream no longer skip the messages received while offline when their empty-stream marker expired (more than 14 days offline before receiving their first notification). The slow sync that follows now keeps reading the stream from its beginning instead of saving the most recent event ID. If the last saved event ID or the marker cannot be read from storage, slow sync now fails and retries instead of jumping to the most recent event ID.

  - ABI: unchanged
  - Source: unchanged
  - Behavior: after an expired empty-stream marker, incremental sync replays the notifications still on the backend; storage failures reading the stream position fail slow sync instead of advancing it
