# Releasing

Releases are tagged `v<major>.<minor>.<patch>` and contain one signed APK per app (two for Veil), a `.sha256` file per APK and `SHA256SUMS-v<version>.txt`. All apps share the version. Never reuse a published version number.

The commands below work in Bash and Fish. Official releases are signed with the existing suite key in `~/.local/share/i2p-suite/signing`; never create a new key for them.

1. **Set the version.** Updates `version.properties` and every download link in the READMEs.

   ```
   bash -ec 'cd "$HOME/i2p-android-development/i2p-android"; tools/set-version.sh 1.0.1'
   ```

2. **Describe the release** in a new `## 1.0.1` section at the top of `CHANGELOG.md`.

3. **Build and sign.**

   ```
   bash -ec 'cd "$HOME/i2p-android-development/i2p-android"; tools/build.sh'
   ```

   The script asks for the signing password, refuses any certificate other than the pinned one, checks each APK's package, `versionName` and `versionCode`, and copies the APKs and checksum files to Downloads.

4. **Test on a device.** Install the new APKs over the previous release and run through the acceptance checks for each app before publishing anything.

5. **Push the source and tag.**

   ```
   bash -ec 'cd "$HOME/i2p-android-development/i2p-android"; tools/publish.sh'
   ```

   Preflight stops if the branch differs from upstream, the tag already exists locally or on GitHub, the changelog or README links are missing, staged files include signing material or APKs, or `git diff --cached --check` reports whitespace errors. It then shows the staged change summary and asks before it commits, pushes `main`, creates the annotated tag and pushes the tag. It writes `release-notes-v1.0.1.md` to Downloads. Pushing uses your normal Git credentials.

   If any step fails, stop and inspect with `git status -sb`, `git --no-pager log -3 --oneline` and `git ls-remote --heads --tags origin`. Resume only the step that is missing; never recreate or move a tag, and never force-push.

6. **Create the GitHub release** in the browser at the link the script prints. Select the pushed tag, paste the release notes, upload the APKs, their `.sha256` files and `SHA256SUMS-v1.0.1.txt`, mark it as latest and publish.

7. **Verify the published files.**

   ```
   bash -ec 'cd "$HOME/i2p-android-development/i2p-android"; tools/verify-release.sh'
   ```

   Downloads every published APK, checks that it is signed with the official certificate and identical to your local copy, and checks the checksum file.

The README links point at the release assets, so they work as soon as the files are uploaded.

## Documentation-only changes

Commit and push documentation changes without a new version or tag. Do not move existing tags to include them.

## Updating dependencies

After changing a version in `gradle/libs.versions.toml`, regenerate the checksums and review the difference before committing:

```
./gradlew --write-verification-metadata sha256 testDebugUnitTest assembleRelease
git --no-pager diff gradle/verification-metadata.xml
```

## Version codes

`versionCode = major × 1 000 000 + minor × 1 000 + patch`. Each part must stay below 1000.
