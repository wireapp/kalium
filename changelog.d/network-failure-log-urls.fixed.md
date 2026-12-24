Logs of failed API calls now show each URL as `host/path?***`, using the same path masking as HTTP request logs.

  - ABI: additive
  - Source: no change
  - Behavior: only log text and the `toString()` of `KaliumException.GenericError` and `NetworkFailure.ServerMiscommunication` change. Exception types, causes and messages stay the same.
