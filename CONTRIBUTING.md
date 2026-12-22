# Contributing

Thanks for helping improve `android-appupdate`. This is a small library — patches
are welcome, and the bar is simply "does it make the update chain more correct or
more usable, without growing the dependency surface".

## Building and testing

Requirements: JDK 21 (the Kotlin toolchain is 21 with `-Xjdk-release=17`) and the
Android SDK (compileSdk 34). Gradle downloads everything else through the wrapper.

```bash
# unit tests + lint + assemble
./gradlew :appupdate:testDebugUnitTest :appupdate:lintRelease :appupdate:assembleRelease

# everything CI runs (also verifies the publish command and the sample build)
./gradlew check :appupdate:lintRelease :sample:assembleDebug :appupdate:publishToMavenLocal
```

Dependency checksums are pinned in `gradle/verification-metadata.xml`. If you add
or upgrade a dependency, refresh it with
`./gradlew --write-verification-metadata sha256 <tasks>` and commit the result.

## Code style

- Official Kotlin code style (`kotlin.code.style=official`).
- `appupdate` uses **explicit API mode**: every public declaration needs an
  explicit visibility modifier and an explicit return type.
- KDoc in Chinese is the house style for source comments; keep public KDoc clear
  and accurate (it is what users read in the IDE).
- Tests: JUnit 4 + Robolectric + kotlinx-coroutines-test + MockWebServer for
  verification; pure logic gets pure JVM tests.
- Keep the library **zero UI, zero OkHttp, zero Compose**. New runtime dependencies
  are almost never the answer.

## Pull requests

1. Fork, branch from `main`, make your change.
2. Add or update tests that fail without your change and pass with it.
3. Run the full commands above until they are green.
4. Describe in the PR:
   - the motivation (what breaks or is missing today),
   - what the tests cover,
   - whether any public API changed (added / deprecated / behavior change);
     check the diff against `README.md` and `CHANGELOG.md`.

Update `CHANGELOG.md` under `## [Unreleased]` for user-visible changes.

There is no CLA; contributing means you agree your contribution is licensed under
Apache-2.0 (the repository's license).

## Security

Do not report vulnerabilities in public issues — see [SECURITY.md](SECURITY.md).
