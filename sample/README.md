# Sample app (verification fixture)

This module is **not** an example UI and is not published. It is a minimal View-based
fixture that proves the full chain on a real device: check → download → verify →
`PackageInstaller` session → receipt.

It has three buttons and one status line:

- **check** — fetch the manifest and compare versions
- **download** — download the APK via `DownloadManager`, verify it, then install
  (or stop at `Available` when `autoInstall = false`)
- **retry install** — call `AppUpdate.install()` again after a failure

## Running it

1. Build the app: `./gradlew :sample:assembleDebug`, install the APK on a device.
2. Serve a manifest and an APK somewhere reachable by the device (any static host works).
   The manifest format is described in the [root README](../README.md#清单格式):

   ```json
   {
     "versionCode": 2,
     "versionName": "0.2.0",
     "apkUrl": "https://your.host/app/app-0.2.0.apk",
     "sha256": "<sha256 of the apk>",
     "notes": "fixture build"
   }
   ```

3. Change `MANIFEST_URL` in `MainActivity.kt` to your manifest URL. The default is
   `https://example.com/latest.json`, which does not exist.
4. Install a **newer** build (higher `versionCode`) when testing the install so the
   downgrade check passes. The sample app itself has `applicationId`
   `io.github.x1ao1uo.appupdate.sample` and `versionCode 1`.
5. On Android 8+, allow "install unknown apps" for the sample when prompted
   (`PERMISSION_REQUIRED` → `AppUpdate.openUnknownSourcesSettings`).

## Notes

- The sample uses plain `android.widget` views on purpose; it is a fixture, not a UI
  reference. The library ships no UI.
- Because the APK belongs to the app being updated, the process is killed when the
  package is replaced — this is exactly the path the library's process recovery
  (`configure(context, config)`) is built for. Reopen the app after installing to see
  `Installed` or the reconciled state.
