The ended session is now dropped on Android and JVM even if clearing its local data fails, so logging in again gets a working session. Every `LogoutCallback` runs even if another one fails or unregisters.

  - ABI: unchanged.
  - Source: unchanged.
  - Behavior: a failing `LogoutCallback` is logged and no longer makes `LogoutUseCase` throw.
