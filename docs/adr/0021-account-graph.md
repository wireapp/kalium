# 21. Build an account's objects with a compile-time graph

Date: 2026-12-25

## Status

Accepted

## Context

`UserSessionScope` wired a whole account by hand in about 3,360 lines. Most of its properties were `get() =`, so
every reference rebuilt the object and everything below it. Starting an idle session created about 33,000 Kalium
objects. Worse, objects that hold a mutex or a cache were silently duplicated: each copy had its own lock and its
own cache.

Turning getters into `by lazy` one at a time does not fix this. It depends on declaration order, fails at runtime,
and needs someone to remember which objects hold state.

## Decision

Split the session into three parts:

- **`AccountGraph`** (internal, `com.wire.kalium.logic.di.account`) builds every object of one account. It is a
  [Metro](https://zacsweers.github.io/metro/) dependency graph, checked at compile time: a missing or duplicate
  binding fails the build. An object is created on first use, so creating the graph starts nothing.
- **`UserSessionScope` and the feature scopes** stay the public API. They only expose objects from the graph.
- **`AccountRuntime`** (internal) starts and stops the account's background work, in a fixed order.

`AccountInputs` lists everything the graph needs from outside the account. The graph is declared once, in common
code. Platform-specific inputs are `expect` types or nullable, so no platform needs its own graph.

### Bindings

- A class in `:logic` gets `@Inject`, and its interface a `@Binds` in the binding container of its area. `@Provides`
  is for types from other modules and for values that need configuration. The graph lists its containers.
- Repositories and anything holding a mutex, cache, flow or job are `@SingleIn(AccountScope::class)`. Stateless use
  cases are not scoped.
- A type with several meanings gets a qualifier or its own type. User and conversation IDs are the same Kotlin type,
  so the account's own ID is `@SelfUserId`.
- A real cycle is broken with `Lazy` at the one edge that is used later, not during construction.
- Metro fills a constructor parameter that has a default value only if the graph binds its type, and otherwise uses
  the default without an error. A dependency with state therefore never has a default value.

### Writing a feature scope

`ConnectionScope` is the example:

1. The class has an internal constructor whose parameters are its properties. It contains no wiring.
2. Its area's container binds the use cases and has one `@Provides @SingleIn(AccountScope::class)` function that
   calls the constructor. A property whose object starts work when it is created takes `Lazy`.
3. `AccountGraph` and `UserSessionScope` each get one property for it, so every read returns the same instance.

Do not put `@Inject` on a public class. Metro then generates a public `MetroFactory` inside it, which becomes part of
the JVM, Android and klib ABI. The code generated for internal classes and containers does not appear in the ABI
dumps or in the Apple framework header.

### Using the scopes from an application graph

An application on Metro can pass a scope to its own graph with `@Includes`. The scope's public properties become
bindings. Two included scopes may expose the same type, and the build fails only if that type is requested. An extra
`@Provides` for it does not help, because it is one more duplicate. Metro also treats a public function without parameters
as a binding, so such a function on a scope must not have side effects.

## Consequences

- The code moves area by area. What has not moved yet is still wired in `UserSessionScope` and reads from the graph.
  `UnmigratedAccountParts` lists the few objects the graph needs from there, and goes away once they have moved.
- Metro is a compiler plugin and moves with Kotlin. Kotlin 2.5.0 needs Metro 1.6.0 or later. wire-android and
  wire-prism include this build and use Metro themselves, so all three upgrade Kotlin and Metro in step.
- The Metro runtime becomes a dependency of `:logic`.
- An object that used to be rebuilt on each read now lives as long as the session. It must not keep a value that can
  become stale unless something refreshes it.

## Options considered

- **`by lazy` everywhere.** Rejected for the reasons above.
- **Koin or another runtime container.** A missing binding would show up only at runtime.
- **Dagger or kotlin-inject.** Dagger does not support Kotlin/Native. kotlin-inject does, but the apps already use Metro.
