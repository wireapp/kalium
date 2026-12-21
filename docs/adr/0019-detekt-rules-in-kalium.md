# 19. Host Wire's detekt rules in Kalium as an included build

Date: 2026-11-25

## Status

Accepted

## Context

Wire's custom detekt rules lived in `wireapp/wire-detekt-rules`. Each push to `main` committed a jar to
`dist/`, and consumers downloaded it from `raw.githubusercontent.com` through an ivy repository. The workflow
ran no tests. Kalium, wire-android and wire-prism each pinned a jar version by hand, so they ran different,
untested binaries, and two of the six rules had no tests.

Kalium is part of every consumer: wire-android and wire-prism include it as a submodule and an included build.
Rules that check Kalium's logging API, such as log-safety rules, must change in the same commit as that API.

## Decision

Keep the rules in `detekt-rules/`, a standalone Gradle build, and include it from `settings.gradle.kts` with
`includeBuild("detekt-rules")`. Consumers declare `detektPlugins("com.wire.kalium:detekt-rules")` with no version,
and Gradle builds the rules from source. The rules compile against the detekt and Kotlin versions in
`gradle/libs.versions.toml`.

The build publishes `com.wire.kalium:detekt-rules`, not `com.wire:detekt-rules`. The apps still pin the external jar
under `com.wire:detekt-rules:<version>`, and Gradle substitutes an included build for any dependency with a matching
coordinate, whatever the version. A shared coordinate would swap the apps' jar for these sources on the Kalium bump
and silently drop `EnforceTestCoreUIWaitRule`. With a distinct coordinate each app switches in its own change.

The rules have one version per Kalium commit. wire-android and wire-prism get that version through their Kalium
pin. A rule and the API it checks change in one pull request, and CI runs the rule tests.

`EnforceTestCoreUIWaitRule` stays outside Kalium because it targets Android UI tests. It moves to an app-side rule
set loaded next to this one. Detekt loads every rule set on the `detektPlugins` configuration, so each app can add
its own set. Rule-set ids, Maven coordinates and `RuleSetProvider` class names must not overlap. Never load both
coordinates at once: both jars ship `com.wire.detekt.WireRuleSetProvider`, only one is loaded, and the other's rules
stop running without an error.

An app switches in one change: replace `detektPlugins("com.wire:detekt-rules:<version>")` with
`detektPlugins("com.wire.kalium:detekt-rules")`, delete `wireDetektRulesRepo()`, and move
`EnforceTestCoreUIWaitRule` into the app's own rule set. Until then the app keeps the external jar.

## Options considered

- **Keep the external repository and add a test workflow.** Smallest change, but every rule change needs a bump in
  each consumer and the versions can still drift.
- **Publish to Maven Central or GitHub Packages.** Same drift. GitHub Packages needs a token to read, and Maven
  Central needs a release process for an internal tool.
- **Add the external repository to Kalium as a submodule.** One version, but a rule change takes three pull
  requests, and Kalium's CI would need recursive submodule checkout.
- **Put the rules in wire-android.** Kalium's CI cannot see them, so Kalium keeps the jar and the two-version
  problem returns.
- **Gradle source dependencies.** Incubating, and each consumer still pins its own revision.

## Consequences

- No jar, ivy repository or `isChanging` dependency remains in Kalium.
- A detekt upgrade happens in Kalium first. Consumers follow through their Kalium pin.
- A running Gradle daemon keeps the rule classes it loaded. After a rule edit, run `./gradlew --stop` before
  `detekt`. CI is not affected.
- `detekt-rules` is excluded from Kalium's own `detekt` run and from the root project list, so its code follows its
  own conventions and is verified by its tests.
