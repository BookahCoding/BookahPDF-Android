# Handoff

What a new maintainer or session must know that the code does not say.

- **This is a new app, not the BookahPDF editing engine.** That one is a separate project; nothing is shared.
- **Releases:** `tools/release.ps1 -Version X.Y.Z` tests, builds, checks the signature and scans for private data. Add `-Publish -OwnerApproved` only after the owner's yes. The app reads `releases/latest`, so a pre-release is never offered to phones.
- **Signing key:** outside the repository. `android/keystore.properties` (ignored by git) points to it. Without the same key no installed app can update; the certificate's fingerprint is in `android/release-signing-cert.sha256`.
- **Test builds against a local https server** need that server's certificate as a trust anchor. Put it in `android/app/src/release/` only for the test. `tools/release.ps1` refuses to build a release while that folder exists.
- **The viewer is a beta library** (`androidx.pdf` 1.0.0-beta01). On an update recheck: password dialog and its Cancel, find bar colours, page memory, full screen by tapping.
- **Full screen:** the viewer asks for it when the page moves, when it is tapped, and also when its window comes back from a dialog. `ReaderActivity.onImmersive` tells these apart by the last touch.
- **Page memory** stores the page in the middle of the screen, because the viewer scrolls a page to the middle. With the first visible page each reopening slipped back by one.
- **Uploads** use `If-None-Match: *` and a checksum: a file that arrived although the answer was lost is recognised and not sent twice.
