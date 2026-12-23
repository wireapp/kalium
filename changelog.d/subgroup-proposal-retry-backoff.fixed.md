Leaving a conversation, or being removed from it, now also removes the local MLS group of its conference call. Before, a call that did not end properly could leave that group and a pending proposal behind, and the client retried a commit every 5 seconds that could never succeed. Such a proposal is now dropped, also for clients that are already in this state. Any other proposal that keeps failing to commit is retried with a growing delay, from 5 seconds up to 5 minutes.

  - ABI: additive. New `MLSFailure.CommitRemovesSelf`.
  - Source: an exhaustive `when` over `MLSFailure` needs a branch for the new case.
  - Migration: no other caller changes required.
