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

The coordinate is `com.wire.kalium:detekt-rules`, not `com.wire:detekt-rules`. wire-android and wire-prism still
pin the external jar `com.wire:detekt-rules:<version>`. If this build used the same coordinate, Gradle would replace
that jar with these sources as soon as the app bumps its Kalium pointer, and rules missing here, such as
`EnforceTestCoreUIWaitRule`, would stop running without any error.

### Switch an app to these rules

An app opts in by changing `detektPlugins("com.wire:detekt-rules:<version>")` to
`detektPlugins("com.wire.kalium:detekt-rules")`, and by deleting its `wireDetektRulesRepo()` ivy repository. Do this
in the same change that moves `EnforceTestCoreUIWaitRule` into an app-side rule set, so no rule stops running. Bumping
the Kalium pointer alone changes nothing for the app. Never declare both coordinates: both jars ship
`com.wire.detekt.WireRuleSetProvider`, only one is loaded, and the other jar's rules silently stop running.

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
