# Wire detekt rules

Custom [detekt](https://detekt.dev) rules for Wire code, built from source as a Gradle included build
of Kalium. See [ADR 0019](../docs/adr/0019-detekt-rules-in-kalium.md) for the decision.

## Use

Kalium's `detekt` task loads the rules with an unversioned plugin dependency. Gradle substitutes it with this build:

```kotlin
dependencies {
    detektPlugins("com.wire.kalium:detekt-rules")
}
```

Never declare the old external `com.wire:detekt-rules` jar next to it: only one of the two is loaded, and the rules of the
other silently stop running. ADR 0019 has the reason for the coordinate and the steps to switch an app.

The rules are in the `WireRuleSet` rule set. Configure them under `WireRuleSet:` in `detekt/detekt.yml`.

## Test

```shell
./gradlew :detekt-rules:test
```

## Change a rule

1. Add or edit the rule in `src/main/kotlin/com/wire/detekt/rules/`.
2. Register a new rule in `WireRuleSetProvider`.
3. Add a test next to the existing ones, and configure the rule in `detekt/detekt.yml`.
4. Run `./gradlew --stop`, then `./gradlew detekt`.

Step 4 matters. A running Gradle daemon keeps the rule classes it loaded, so after an edit it can
report the old behavior until the daemon restarts. CI starts a fresh daemon and is not affected.

## Build setup

The build reads its detekt and Kotlin versions from Kalium's `gradle/libs.versions.toml`, so the rules compile
against the same detekt that runs them. `detekt-rules` is excluded from Kalium's project list in
`settings.gradle.kts` and from Kalium's own `detekt` run.
