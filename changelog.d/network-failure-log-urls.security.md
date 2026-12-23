Logs of failed API calls no longer print the full request URL. Each URL in the exception text is logged as `host/path?***`, and link credentials in a path are masked as `{}`.

  - ABI: no change
  - Source: no change
  - Behavior: only log text and `KaliumException.GenericError.toString()` change. Exception types, causes and messages stay the same.
