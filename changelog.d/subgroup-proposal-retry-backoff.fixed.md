A pending MLS proposal of a conference call that keeps failing to commit is now retried with a growing delay, from 5 seconds up to 5 minutes. Before, it was retried every 5 seconds without a limit. The proposal is still kept until the commit succeeds.

  - ABI: unchanged.
  - Source: unchanged.
  - Migration: no caller changes required.
