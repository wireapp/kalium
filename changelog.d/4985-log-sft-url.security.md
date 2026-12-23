SFT request logs now format the URL with the same rule as other logged URLs.

  - ABI: no change
  - Source: no change
  - Behavior: the three `[OnSFTRequest]` lines that name the SFT server log `host/path?query` without the scheme or port, with ID hints and masked credential query values. A URL that does not parse logs as `unparsable URL`. The request itself is unchanged.
