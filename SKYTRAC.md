# BT Scanner SKYTRAC

A build of [Fabi019/hid-barcode-scanner](https://github.com/Fabi019/hid-barcode-scanner) (v2.3.3, GPL-3.0)
used at SKYTRAC Systems Ltd to scan product labels into PC tools. All credit for the app goes to its
author; this repo adds two things and keeps them apart so they are easy to follow or offer back.

## 1. Send codes together in reading order (Settings > Scanner)

With **Multi-code detection** and **Auto-send** on, **Send codes together in reading order** locks each
code once it has been read in 2 frames, so moving the phone or a blurred frame doesn't lose it ("Locked
n of N" shows at the top of the camera view). When **Codes per group** codes are locked, it sends them all
at once, top to bottom along the label (following the barcodes' own direction, so the phone can be turned
any way), once per label. Codes never in view together are put in order through the others (A above B,
B above C: A before C). Locked codes are dropped after 1.5 s with nothing read, or when two new codes
appear (another label). Nothing more is sent until the label has been out of view for 1.5 s or a
different label fills the view. The locked values are listed under the hint. With **Auto-send off**, a
complete label waits in a "Label ready" card with **Send** and **Clear** instead of being sent. To never
send the same label twice, turn on Duplicate handling (Session).

Code: `utils/CodeGroup.kt`, `CameraViewModel.onBarcodeResult`, tests in `CodeGroupTest.kt`.
This part is plain app code and could be offered to the original project.

## 2. SKYTRAC build with in-app updates (not for the original project)

| Build | ID | Name | Updates |
|---|---|---|---|
| GitHub (`skytrac` build type, shrunk, permanent key) | `dev.fabik.bluetoothhid.skytrac` | BT Scanner SKYTRAC | Settings > About > Check for updates |
| PC (`debug`, or `skytrac` without the key) | `dev.fabik.bluetoothhid.skytrac.dev` | BT Scanner SKYTRAC DEV | none |

Both install beside the official app. Differences from the official app, all in
`app/src/skytrac/AndroidManifest.xml` and the `skytrac`/`debug` blocks of `app/build.gradle.kts`:

- own ID and name; the file provider is named after the ID; long-press launcher shortcuts removed;
- the plugin permission (`RECEIVE_SCANS`) is not defined, so plugins are not supported;
- **INTERNET** and **REQUEST_INSTALL_PACKAGES**, used only when "Check for updates" is tapped.
  The original app has no network access.

### How updates work

1. Every push to `main` runs `.github/workflows/skytrac.yml`: unit tests, the `skytrac` APK signed with
   the permanent key, a check of its ID and key, then it replaces the release
   **`bt-scanner-skytrac-latest`** (asset `BT-Scanner-SKYTRAC.apk`, build number in the title,
   key fingerprint in the notes). Build number = run number + 100.
2. In the app, **Check for updates** reads that release (public, no token), and if its build is newer,
   downloads the APK, checks it is this app signed with the same key, and opens Android's installer.
   Long-press opens the release page to download by hand.

The workflow needs repository secrets `SKYTRAC_KEYSTORE_B64` and `SKYTRAC_KEYSTORE_PASSWORD`.
The key is never in the repo. One key for all builds: a new key means one uninstall on every phone.

## Lineage

- Idea / problem: Josh MacKay (send codes together; updates like Leaf Watcher; public, no token)
- Built with Claude
- Derived from: Fabi019/hid-barcode-scanner v2.3.3 (the app); Leaf Watcher v0.47 `Updater.kt` and
  `android.yml` (update check, rolling release, signing check)

## Licence

GPL-3.0, as the original (see `LICENSE`).
