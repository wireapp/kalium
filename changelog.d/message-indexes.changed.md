Reduced the size of the user database by removing message indexes that are unused or that another index can replace. Storing a message also writes less, and loading the last message of every conversation is faster.

  - ABI and source: no Kalium API changes.
  - Behavior: messages of a conversation with exactly the same timestamp can now appear in a different order in offset-based lists, matching the message timeline, and another one of them can become the last message after a deletion. Existing database files do not shrink. The freed space stays inside the file and is used for new data before the file grows again.
  - Migration: user database schema 175 removes and rebuilds message indexes when the database is first opened. With 200,000 messages this took about 5 seconds on a Samsung A50.
