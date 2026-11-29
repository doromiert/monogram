# APK delivery

Read `../AGENTS.md` before working here. Mobile and desktop must reach **100%
feature parity**, including protocol, security and persistence behavior.
The desktop counterpart is `../desktop/`; keep the relevant feature documents
and its parity ledger current. A fixture is not an implemented feature.

After completing a feature or fix, always build a fresh APK from the final source
and provide its path or download link. Compilation and tests alone do not finish
the delivery. Follow the user's current branch and release-publishing instructions.

The published Android identity is `com.negzero.monogram.beta`, including optimized
release builds. Changing build type must not change this ID or the established
signing certificate. Before publishing, run `scripts/check-apk-update.py` against
the previous published APK using SDK build-tools; it checks both APK identities,
verified signers and increasing versionCode. Do not infer compatibility from a
matching certificate alone. Never uninstall the user's app to work around this.

Publish beta APKs with the `afatDebug` build variant used by working0.2.226,
signed with the established private beta key. Do not silently switch delivery to
`release` or `standalone`: build flags can change JNI/reflection behavior and
disable the user's debug features even with an unchanged application ID.

## Auto-updater release contract

The installed updater selects an exact asset filename. Publish arm64 APKs as
`monogram-<version>-arm64.apk` (for example, `monogram-0.2.245-arm64.apk`).
Do not insert feature names, build labels or other suffixes. For other supported
ABIs, use the exact filename selected by `MonogramUpdater.parse`; do not invent
an architecture alias or assume a universal APK will be selected.

The checksum asset must be `<apk-filename>.sha256`, and its contents must name
that same APK filename. Before publishing, inspect the actual uploaded release
JSON with the installed updater's selection rules: matching tag/version, exact
ABI filename and GitHub download URL, `uploaded` state, bounded positive size,
and SHA-256 matching the delivered APK. After publication, verify the public
`/releases/latest` endpoint selects that APK. HTTP200 and a working manual link
alone do not establish that auto-update works. Keep the release discoverable by
the existing updater; currently it ignores GitHub prereleases and drafts even
though the Android app remains Beta.

Keep `com.negzero.monogram.beta`, the established beta signing certificate and
an increasing versionCode. Run `scripts/check-apk-update.py` against the previous
published APK before every new APK publication. Never rename the package, change
the signing key, drop `.beta`, or switch build variants to publish an update.
Any future app-ID/channel migration needs an explicitly implemented migration;
it must not strand installed clients or require uninstalling their app.

If only a release asset was named incorrectly, rename the existing APK asset in
place so its GitHub asset ID, bytes and digest remain unchanged. Do not rebuild
or re-sign the APK to repair metadata. Replace a generated checksum only when its
contents need correction. Preserve the installed app's identity and data.

Before publishing or pushing out any Android update, install the exact final APK
in an Android emulator, launch it, and keep it running for at least 60 seconds.
Monitor its process and crash logs for the entire interval. Any crash blocks
publication: fix the crash, rebuild, and restart the full 60-second check. Unit
tests, compilation and a physical-phone check do not replace this requirement.

For Smack or shrinker changes, also run the packaged-APK Smack regression against
the final optimized APK. It must parse typed discovery, roster, PubSub and MAM
replies, not just initialize classes. A disconnected or idle app surviving for a
minute does not establish that authenticated XMPP works.
