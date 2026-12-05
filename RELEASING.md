# Releasing

`VERSION` is the release number; `BUILDNUMBER` is the build number. A release
also needs a `## <version>` section in `CHANGELOG.md` - that section becomes the
GitHub release notes. The version is also declared in `app/build.gradle.kts` (`versionName`); the tools refuse to build while the two disagree. `versionCode` still comes from `BUILDNUMBER`.

The tooling lives in `tools/` and is the same in every RetroHive repository;
`tools/release.json` is the only part specific to this one. It replaces the old
private `retrohive-tools` repository: nothing in it names a private host or path.

```sh
make set-version V=1.1.0      # VERSION and `app/build.gradle.kts`, together
make bump-build               # next BUILDNUMBER
make release-plan             # what would be built
make release                  # checks, then dist/ with SHA-256 sidecars
make release-verify           # dist/ still matches the tree and the manifest
make release-prepare          # dist/release/github-assets + release notes
```

`make release` runs `make compile`, `make test` and `make build` (JDK 17 and the Android SDK) first and refuses to build if they fail, if a
check changes a tracked file, or if the source contains a local secret
(`src/config.local.php`, `.update-token`, `.env`, `local.properties`). Archives
are reproducible: the same tree gives the same digests.

Then commit, push to `main` on GitHub, and publish:

```sh
export GITHUB_TOKEN=...       # Contents: read and write on this repository
make release-publish CONFIRM=1
```

Publication checks that the commit is clean and holds exactly the packaged
files, that `main` on GitHub is this commit, and that the prepared assets still
match the build. It tags the commit with the bare version (`1.1.0`), creates a
draft release, uploads and digest-checks each asset, and only then makes it
public and latest. A receipt is kept in `dist/release/github-receipt.json`.

Artifacts: `retrohive-clients-android-<version>.tar.gz` and the debug-signed `retrohive-clients-android-<version>-debug.apk` - installable by anyone who allows unknown sources - each with a `.sha256`. Play uploads still need a release-signed bundle from Studio.
