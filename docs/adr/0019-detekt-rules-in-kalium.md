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
`includeBuild("detekt-rules")`. Consumers declare `detektPlugins("com.wire:detekt-rules")` with no version, and
Gradle builds the rules from source. The rules compile against the detekt and Kotlin versions in
`gradle/libs.versions.toml`.

The rules have one version per Kalium commit. wire-android and wire-prism get that version through their Kalium
pin. A rule and the API it checks change in one pull request, and CI runs the rule tests.

`EnforceTestCoreUIWaitRule` stays outside Kalium because it targets Android UI tests. It moves to an app-side rule
set loaded next to this one. Detekt loads every rule set on the `detektPlugins` configuration, so each app can add
its own set. Rule-set ids and Maven coordinates must not overlap.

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
