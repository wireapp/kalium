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
- **`AccountRuntime`** (internal, `com.wire.kalium.logic.runtime`) starts, pauses, stops and closes the account.

`UserSessionScope` creates the graph and starts the runtime. The session provider of each platform stops and closes it.

`AccountInputs` lists everything the graph needs from outside the account. The graph is declared once, in common
code. Platform-specific inputs are `expect` types or nullable, so no platform needs its own graph. A public scope that exists on one platform only, such as the
legacy Android backup, belongs in that platform's `PlatformScopes`.

### Bindings

- An internal class in `:logic` gets `@Inject`, and its interface a `@Binds` in the binding container of its area.
  `@Provides` is for public classes, types from other modules and values that need configuration. The graph lists its containers.
- A use case goes in its area's `*UseCaseBindings` if there is one. Everything else goes in the area's other container.
- Repositories, mappers and anything holding a mutex, cache, flow or job are `@SingleIn(AccountScope::class)`. So is any
  object that two others in the graph take: unscoped, each of them would get a copy, with its own copies of everything
  unscoped below it. What a DAO, API or global scope already keeps is passed on without a scope.
- A type with several meanings gets a qualifier or its own type. User and conversation IDs are the same Kotlin type,
  so the account's own ID is `@SelfUserId`.
- Building an object never starts work. An object with background work has a `start()`, or a suspending function that its
  owner launches.
- `Lazy` is for a real cycle, at the one edge that is used later, and for an object that may never be needed, such as
  the call manager.
- Constructor defaults are for tests. The build requires a binding for every parameter; one that should keep its default
  in production is marked `@OptionalBinding`.

`AccountGraphRulesTest` enforces the scoping rules. It reads source text, so it does not see state behind a factory call
or a shared object that a `@Provides` function returns. `AccountGraphTest` fails when creating the graph or the background
work starts something.

### Starting and stopping

- `AccountRuntime.start()` creates the account's folders, then opens the database and the network client, so a failure in
  any of them reaches the caller. The `*BackgroundWork` classes, one per area, are then created and started in the account's own coroutine:
  opening several accounts at once must not hold up the first screen of the app. To add a job, inject it into the class of
  its area, or of `AccountUpkeep` for the account itself, and start it there. Jobs run independently, and sync starts last.
- `stopWork()` cancels the account's job first, then waits a limited time for uploads, workers and calls to end.
- `close()` stops the work, then closes the crypto clients, the network and the database, in that order. Workers may hold
  a crypto transaction, and a transaction may be sending a request.
- Stopping and closing never create an object: they ask the injected `Lazy` whether anyone has used it. Metro shares that
  `Lazy` for a scoped object, except where it breaks a cycle. `AccountGraphTest` fails if that happens to an object that
  must be closed.

### Writing a feature scope

`ConnectionScope` is the example:

1. An internal `ConnectionAccessors` interface next to the scope lists what the scope reads. `AccountGraph` extends it.
2. The scope takes that interface and has one `public val x: X get() = account.x` per use case. It contains no wiring.
3. `UserSessionScope` holds the scope in a plain `val`, so every read returns the same instance.
4. The area's container binds the use cases.

Creating the scope creates nothing else, and reading a property creates only that use case and what it needs. A use case
that holds state is `@SingleIn(AccountScope::class)`.

A use case that belongs to no area is a property of `AccountGraph`, read by a `get()` on `UserSessionScope`.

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

Metro does not respect `internal` across modules: it hands an application the internal members of a scope too. So
`UserSessionScope` keeps its internals behind `graph`, whose type an application cannot name. `AppScopesRulesTest` checks
that no internal member has a public type, and that no type is offered twice unless the two behave differently.

## Consequences

- `UserSessionScope` contains no wiring. `CellsScope` still builds its own objects, because `:domain:cells` does not
  use Metro; the graph owns the one instance.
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
