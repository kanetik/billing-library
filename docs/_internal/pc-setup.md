# The Windows PC

Set the PC up per the home repo's `docs/pc-rebuild.md` first
(kanetik/home, https://github.com/kanetik/home/blob/main/docs/pc-rebuild.md). This page covers only what
billing-library adds. Releases are built by CI from a `v*` tag, so the PC needs no publishing credentials to ship
one. It holds them for the local dry-run in `manual-setup.md` section 5, and it keeps the signing key's backup. The
PC runs one scheduled task for this repo, the weekly PBL update check. This repo is public: nothing below may carry
a value, a key id or an account id.

| Piece | What it does | Lives in |
|---|---|---|
| Checkout `~/Projects/billing-library` on `main`, `core.hooksPath` = `.githooks` | The `post-merge` hook and the Claude `Stop` hook run `scripts/publish-local.sh`, which runs `:billing:publishToMavenLocal` when the library's inputs changed | git |
| `local.properties` | `sdk.dir` for Gradle | this PC only |
| `~/.m2/repository/com/kanetik/billing/` | The local build Wakey and App Revenue Tracker resolve through `mavenLocal()`, plus `publish-local.log` | rebuildable |
| `~/.gradle/gradle.properties` | The Central Portal token and signing settings for a local `publishToMavenCentral` | this PC only |
| `~/.gnupg/` and `~/.gnupg/secring.gpg` | The signing key, and the legacy-format export of it that `signing.secretKeyRingFile` points at | this PC only, back it up |
| Claude desktop app scheduled task `pbl-update-check` | The weekly PBL update check: opens a bump PR when the pin is behind and runs the review loop on it before notifying (`automated-update-playbook.md`). Runs only while the app is open; uses the app's IFTTT connector and the PC's `gh` sign-in | `~/.claude/scheduled-tasks/`, recreated from the playbook's section 12 |
| Actions secrets `MAVEN_CENTRAL_USERNAME`, `MAVEN_CENTRAL_PASSWORD`, `SIGNING_KEY`, `SIGNING_PASSWORD` | What `publish.yml` signs and uploads with | GitHub, cannot be read back |

## Rebuild, in order

1. **Home setup.** Per the home doc. That clones this repo and installs a JDK 17 or later, Android Studio and `gh`.
2. **Hooks.** `git -C ~/Projects/billing-library config core.hooksPath .githooks`. The first `Stop` hook run sets it
   too.
3. **SDK.** Open the project in Android Studio once; it writes `sdk.dir` to `local.properties`.
4. **Local build.** `./gradlew :billing:publishToMavenLocal` once, so Wakey and App Revenue Tracker resolve a
   build before the hook has run.
5. **Signing key.** Git for Windows ships `gpg`; `manual-setup.md` section 2.0 covers Gpg4win. Import the
   backup of the private key (`gpg --import <backup>.asc`) and set its trust to ultimate. Then export the
   legacy ring: `gpg --export-secret-keys <LONG_KEYID> > ~/.gnupg/secring.gpg` (section 2.4).
6. **Gradle properties.** Create `~/.gradle/gradle.properties` with the five keys below. `signing.secretKeyRingFile`
   takes a drive-letter path with forward slashes (`C:/Users/<you>/.gnupg/secring.gpg`); `/c/...` resolves
   against the project instead.
7. **Update check.** In the Claude desktop app, add a scheduled task `pbl-update-check`, Mondays 18:00, with the
   prompt in `automated-update-playbook.md` section 12.
8. **Check.** `./gradlew :billing:publishToMavenCentral -PVERSION_NAME=<x.y.z-betaN> --no-configuration-cache`
   uploads a staging deployment you drop in the Portal (`manual-setup.md` section 5). Skip it unless a release
   is close.

## Secrets

None of these are in git. Keep a copy of each in a password manager.

| Secret | Where it goes | Where a new one comes from |
|---|---|---|
| `mavenCentralUsername`, `mavenCentralPassword` | `~/.gradle/gradle.properties`, and the `MAVEN_CENTRAL_USERNAME` / `MAVEN_CENTRAL_PASSWORD` Actions secrets | Central Portal (central.sonatype.com) → Account → Generate User Token. A new token replaces the old one, so update both places |
| `signing.keyId` | `~/.gradle/gradle.properties` | The last 8 characters of the key's long id: `gpg --list-secret-keys --keyid-format=long` |
| `signing.password` | `~/.gradle/gradle.properties`, and the `SIGNING_PASSWORD` Actions secret | The key's passphrase, from the password manager. It cannot be reset |
| `signing.secretKeyRingFile` | `~/.gradle/gradle.properties` | A path, not a secret: the `C:/Users/<you>/.gnupg/secring.gpg` form from step 6, for the file step 5 wrote |
| The private key | `~/.gnupg/`, and the `SIGNING_KEY` Actions secret (`gpg --armor --export-secret-keys <LONG_KEYID>`) | Restore the password-manager backup. A key lost with no backup is replaced, not recovered: `manual-setup.md` section 2 makes a new one, publishes it to `keyserver.ubuntu.com`, and updates `SIGNING_KEY` and `signing.*`. A compromised key is revoked with the revocation certificate `gpg` wrote to `~/.gnupg/openpgp-revocs.d/`; keep a copy of that file with the key backup |

Central accepts a version signed by any key a keyserver serves, so a replacement key needs no Portal change.
