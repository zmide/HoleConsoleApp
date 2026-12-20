# CI/CD & Release Guide

This repository ships with ready-to-use **GitHub Actions** workflows for continuous integration, signed release publishing, and automatic GitHub Pages documentation deployment.

## Workflows Overview

| Workflow File | Trigger | Responsibilities |
| --- | --- | --- |
| `.github/workflows/ci.yml` | Push or PR to `main` / `master` / `next`, or manual dispatch | Runs `:userscript` and `:app` unit tests, Android Lint, builds the Debug APK & UserScript JAR artifacts, and verifies the VitePress docs build. |
| `.github/workflows/release.yml` | Pushing a `v*` tag (e.g. `v2.1.0`), or manual `workflow_dispatch` | Three-stage isolated release: `build` (tests + unsigned APK & `:userscript` JARs) → `sign` (calls `zmide/.github` reusable signing workflow for 16KB `zipalign`, `apksigner`, and verification) → `publish` (`SHA256SUMS.txt` + GitHub Release). |
| `.github/workflows/docs.yml` | Changes to `docs/**` or the workflow pushed to `main` / `master` / `next`, or manual dispatch | Builds the static VitePress site with pnpm and deploys directly to GitHub Pages. |

---

## Configuring Android Release Signing Secrets

`release.yml` delegates APK alignment and signing to the `zmide` organization reusable workflow [`zmide/.github/.github/workflows/sign-android.yml@v1`](https://github.com/zmide/.github/blob/main/docs/android-signing.md). Separating `build`, `sign`, and `publish` keeps the keystore completely isolated from Gradle build scripts and release publishing tokens.

By default, secrets are inherited from **`zmide` Organization Secrets** via `secrets: inherit`. To use a repository-specific signing key instead, define the same secret names under **Settings → Secrets and variables → Actions → Repository secrets** (repository secrets automatically take precedence over organization secrets):

| Secret Name | Required | Description |
| --- | --- | --- |
| `ANDROID_KEYSTORE_BASE64` | Yes | Base64-encoded keystore file (`.jks` or `.keystore`) |
| `ANDROID_KEYSTORE_PASSWORD` | Yes | Keystore password |
| `ANDROID_KEY_ALIAS` | Yes | Signing key alias |
| `ANDROID_KEY_PASSWORD` | No | Signing key password (defaults to `ANDROID_KEYSTORE_PASSWORD` when omitted) |

### Generate a Keystore & Export Base64

If you don’t have a release keystore yet, create one with JDK `keytool` (keep a secure offline backup and **never commit it to Git**):

```bash
keytool -genkeypair -v \
  -keystore release.keystore \
  -storetype PKCS12 \
  -keyalg RSA \
  -keysize 2048 \
  -validity 10000 \
  -alias holeconsole
```

Convert the keystore into a single-line Base64 string and paste it into `ANDROID_KEYSTORE_BASE64`:

```bash
# macOS
base64 -i release.keystore | tr -d '\n'

# Linux
base64 -w 0 release.keystore
```

::: info Graceful fallback without signing secrets
Even if neither organization nor repository signing secrets are configured yet, `release.yml` still succeeds: it falls back cleanly and publishes both an installable `HoleConsole-vX.Y.Z-debug.apk` and `HoleConsole-vX.Y.Z-release-unsigned.apk` with a clear note in the release body. When signed, the signing certificate SHA-256 fingerprint is automatically included in the release notes.
:::

---

## Publishing a Release

### Option 1: Push a Git Tag (Recommended)

```bash
git tag v2.1.0
git push origin v2.1.0
```

- Stable tag example: `v2.1.0`
- Pre-release tag examples: `v2.1.0-beta.1`, `v2.1.0-rc.1` (the workflow automatically detects `-` suffixes and marks the release as **Pre-release**)
- The workflow maps semantic versions to a monotonically increasing Android `versionCode` (e.g., `2.1.0-beta.1` < `2.1.0-rc.1` < `2.1.0`) so in-place Android upgrades work smoothly.

### Option 2: Manual Dispatch in GitHub Actions

Open **Actions → Release → Run workflow**, enter the target `tag_name` (e.g. `v2.1.0`), and optionally toggle `prerelease` or `draft`.

---

## Enabling GitHub Pages Documentation

The docs workflow deploys via the official GitHub Pages Actions (no `gh-pages` branch required). For first-time setup:

1. Open **Settings → Pages** in your GitHub repository.
2. Under **Build and deployment → Source**, choose **GitHub Actions**.
3. Push a change under `docs/` or run **Actions → Deploy Docs → Run workflow**.
4. Once deployed, visit `https://<your-username>.github.io/HoleConsoleApp/`.

::: tip Automatic base path & custom domain support
`docs.yml` reads `base_path` from `actions/configure-pages` and injects it via the `DOCS_BASE` environment variable:
- On `<owner>.github.io/HoleConsoleApp/`, assets automatically resolve under `/HoleConsoleApp/`;
- When a custom domain is attached, the base path switches cleanly to `/` without editing VitePress config.
:::

For local setup and Gradle commands, see [Architecture & Local Build](/dev/architecture).
