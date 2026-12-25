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
- **`AccountRuntime`** (internal) starts and stops the account's background work, in a fixed order. It arrives later on
  this branch. Until then `UserSessionScope` starts and stops that work.

`AccountInputs` lists everything the graph needs from outside the account. The graph is declared once, in common
code. Platform-specific inputs are `expect` types or nullable, so no platform needs its own graph.

### Bindings

- An internal class in `:logic` gets `@Inject`, and its interface a `@Binds` in the binding container of its area.
  `@Provides` is for public classes, types from other modules and values that need configuration. The graph lists its containers.
- Repositories and anything holding a mutex, cache, flow or job are `@SingleIn(AccountScope::class)`. Stateless use
  cases are not scoped.
- A type with several meanings gets a qualifier or its own type. User and conversation IDs are the same Kotlin type,
  so the account's own ID is `@SelfUserId`.
- Building an object never starts work. An object with background work has a `start()`, or a suspending function that its
  owner launches. `AccountGraphTest` checks this for the main ones.
- A real cycle is broken with `Lazy` at the one edge that is used later, not during construction.
- Constructor defaults are for tests. The build requires a binding for every parameter; one that should keep its default
  in production is marked `@OptionalBinding`.

### Writing a feature scope

`ConnectionScope` is the example:

1. An internal `ConnectionAccessors` interface next to the scope lists what the scope reads. `AccountGraph` extends it.
2. The scope takes that interface and has one `public val x: X get() = account.x` per use case. It contains no wiring.
3. `UserSessionScope` holds the scope in a plain `val`, so every read returns the same instance.
4. The area's container binds the use cases.

Creating the scope creates nothing else, and reading a property creates only that use case and what it needs. A use case
that holds state is `@SingleIn(AccountScope::class)`.

All accessors share the graph's namespace. If two scopes use one name for different types, the build fails; give one
internal accessor a more specific name and keep the public one.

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
  `UnmigratedAccountParts` lists the few objects the graph needs from there, and goes away once they have moved. They are
  injected as `Lazy`, because the session may still be under construction.
- Metro is a compiler plugin and moves with Kotlin. Kotlin 2.5.0 needs Metro 1.6.0 or later. wire-android and
  wire-prism include this build and use Metro themselves, so all three upgrade Kotlin and Metro in step.
- The Metro runtime becomes a dependency of `:logic`.
- An object that used to be rebuilt on each read now lives as long as the session. It must not keep a value that can
  become stale unless something refreshes it.

## Options considered

- **`by lazy` everywhere.** Rejected for the reasons above.
- **One `@GraphExtension` per feature scope.** It gives each scope its own namespace, but Metro generates the unscoped
  objects again inside every extension: 15 KB of bytecode for the seven use cases of `ConnectionScope`, against 1 KB for
  an interface on the graph. The account's scopes have no conflicting names today.
- **Koin or another runtime container.** A missing binding would show up only at runtime.
- **Dagger or kotlin-inject.** Dagger does not support Kotlin/Native. kotlin-inject does, but the apps already use Metro.
