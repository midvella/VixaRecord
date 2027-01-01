# VixaRecord distribution

## When a release goes public

Pull requests, pushes to `main` and manual runs of the Android workflow run checks only.
Pushing a stable version tag such as `v1.1.2` also signs and publishes the APK automatically.
Treat a tag push as approval to release. GitHub may still wait for an environment reviewer if you configure one.

| Job | Required checks | Output |
| --- | --- | --- |
| Verify | Unit tests, debug and release Lint, release build, nonempty test results, version and F-Droid metadata | Test reports and unsigned APK |
| Sign | Successful verification, matching APK hash, available signing secrets, valid APK signature and ZIP alignment | Signed APK and SHA-256 checksum |
| Publish | Successful signing, matching signed APK hash and tag still at the tested commit | Public GitHub Release with Turkish and English notes |

Lint errors block publication. Warnings are included in the reports. Device tests are separate from the automated unit tests.

## One-time signing setup

In the GitHub repository, open **Settings → Environments** and create an environment named `release`.
Under deployment branches and tags, allow only release tags matching `v*`. Restrict tag creation and changes to trusted maintainers with a repository ruleset. Use a protected release key and keep an offline backup. Never send the private key or passwords in a message, commit them or put them directly in the workflow.

If a release has already been distributed, reuse its keystore and alias so installed copies can update. For a new application, you can create a key once from a private directory outside the checkout. The following example prompts for passwords.

```sh
keytool -genkeypair -storetype JKS -keystore vixarecord-release.jks \
  -alias vixarecord -keyalg RSA -keysize 3072 -validity 10000
```

Add these **environment secrets** to `release`. The key and passwords are only passed to the signing step. The separate publishing job uses GitHub's built-in token.

| Secret | Value |
| --- | --- |
| `KEYSTORE_BASE64` | The complete JKS or PKCS12 file encoded as a single Base64 line |
| `STORE_PASSWORD` | Keystore password |
| `KEY_ALIAS` | Signing key alias, for example `vixarecord` |
| `KEY_PASSWORD` | Private key password, even if identical to the keystore password |

For example, with GitHub CLI authenticated, the following command sets the binary file secret without printing its contents. You can enter the other three values in the environment settings.

```sh
base64 < vixarecord-release.jks | tr -d '\r\n' | gh secret set KEYSTORE_BASE64 --repo midvella/VixaRecord --env release
```

The repository must permit GitHub Actions and allow the publishing job to request `contents: write`. No personal access token is needed in the workflow.

## Release checklist

1. Increase `versionName` and `versionCode` in `app/build.gradle`. Update the F-Droid build and current version in `distribution/fdroid`. Write both `metadata/tr-TR/changelogs/<versionCode>.txt` and `metadata/en-US/changelogs/<versionCode>.txt`. The workflow uses these as the release notes.
2. Run the local checks below with JDK 21, Android SDK 36 and Build Tools 36.0.0. Test capture, audio sync, screen rotation, pause and resume on a device.
3. Merge the reviewed source and workflow to `main`. Verify the commit and the latest CI result. The example below uses the current app version. Replace the tag for each future release.

```sh
./gradlew :app:test :app:lintDebug :app:lintRelease :app:assembleRelease
GITHUB_REF_TYPE=tag GITHUB_REF_NAME=v1.1.2 python3 distribution/verify.py --ci
```

When ready to publish, run the following on the reviewed commit.

```sh
git tag -a v1.1.2 -m "VixaRecord 1.1.2"
git push origin refs/tags/v1.1.2
```

Check **Actions → VixaRecord Android** for results. A successful run publishes `VixaRecord-v1.1.2.apk` and `SHA256SUMS` on [GitHub Releases](https://github.com/midvella/VixaRecord/releases). Download both into the same directory and run `sha256sum -c SHA256SUMS` to check the APK.

If setup fails, fix the secrets or permissions and rerun the failed jobs. If the upload fails, inspect any unpublished draft before retrying. The workflow does not overwrite a published release. Use a new version and tag for changes after publication.

## Checking a recording

Start a recording in Auto orientation. Expand the notification shade, rotate repeatedly, pause, rotate again and resume. Check that one playable MP4 remains with the original dimensions and only one silent result notification. For single-app capture, leave the app in the background for ten seconds before stopping. Check that the MP4 duration matches the recording timer, excluding pauses.

Record a test with CFR enabled at 24 fps and separate audio tracks. Include a pause and resume. With FFmpeg installed, run the following against the exported file.

```sh
python3 distribution/check_clip.py example.mp4 --fps 24 --audio 2
```

The check examines every video timestamp, counts AAC tracks and compares track end times within 250 ms. Confirm the negotiated rate in the studio. Listen to each track and verify a visible clap by ear. An emulator can produce valid but silent audio tracks.

## F-Droid

The [F-Droid inclusion policy](https://f-droid.org/en/docs/Inclusion_Policy/#quality-control) generally expects six months of active public development. Exceptions include apps with demonstrable users, developers maintaining other apps on F-Droid and event-specific apps. For an early submission, link to any applicable evidence, such as public user feedback or issue reports. Describe how the recorder differs from similar apps, including instant replay and the independent audio tracks.

The recipe in `distribution/fdroid` points to [VixaRecord](https://github.com/midvella/VixaRecord). Once the release tag is public, copy the YAML file to the `metadata` directory of a clean [fdroiddata](https://gitlab.com/fdroid/fdroiddata) checkout. Replace the first build's tag with the full commit hash from `git rev-parse v1.1.2^{commit}` for review. Run the following there with fdroidserver installed.

```sh
fdroid readmeta
fdroid rewritemeta io.github.midvella.vixarecord
fdroid lint io.github.midvella.vixarecord
fdroid checkupdates io.github.midvella.vixarecord
fdroid build --latest io.github.midvella.vixarecord
```

Review the diff and submit a merge request following the [F-Droid guide](https://f-droid.org/en/docs/Submitting_to_F-Droid_Quick_Start_Guide/). Publishing a GitHub Release does not submit this request. Review time varies. The guide estimates 24–48 hours from acceptance into fdroiddata to repository availability when the build succeeds. F-Droid performs its own review and signing. Installations signed by different keys cannot update each other in place. Export important recordings before reinstalling.
