# android_dumb_apps

Shared feature-phone (keypad-first, small-screen) Android apps and standalone SystemUI themed as **OrangeOS** (flat dark theme, `#FF7A00` primary accent, transparent immersive status bar, `120 dpi` `240×320` tuned typography). Designed to be referenced by multiple LineageOS / AOSP device ports from a single source repository.

## Modules

- `common` — shared OrangeOS theme, flat softkeys, D-pad/keypad navigation, multi-tap `KeypadEditText`, unified bottom sheets (`KeypadDialogs`: options with `1–9` quick pick, confirm, input, live slider), Switch row component (`MenuActivity.Item.toggle`), lists, and forms
- `launcher` — standby screen (OrangeOS citrus mark, large clock, date, events, D-pad quick shortcuts), 3×3 app grid (`1–9` quick launch, move/reorder mode persisted across reboots, uninstall for non-system apps, `App info` → `KeypadSettings`)
- `settings` — **privileged (`platform`-signed)** feature-phone settings with **zero redirects to stock AOSP Settings**:
  - `Connections`: Wi-Fi toggle/scan/connect/forget/add hidden network, Bluetooth toggle/live discovery/pair/unpair, Mobile SIM/operator info
  - `Display`: live brightness slider preview, screen timeout
  - `Sound`: live ringtone/media/alarm volume sliders, vibrate toggles
  - `Date and time`: 24-hour & automatic time switches, native time zone picker, manual date/time inputs
  - `Language`: native locale picker (`LocalePicker.updateLocale`)
  - `Applications`: full app list + dedicated **`AppDetailsActivity`** (`org.argon.keypad.action.APP_DETAILS`) with hero card, `Open`, `Force stop`, `Uninstall`, live runtime `Permissions` Switch toggles, APK size, package name, SDK levels, install/update timestamps
  - `Security`: lock keypad now, screen lock status, `ADB debugging` switch, device form factor
  - `About`: OrangeOS version, model, Android version, build, kernel, IP, storage, memory, battery
- `phone` — T9-friendly dialer (`0` long-press `+`, `CALL` key)
- `contacts` — merged contacts with T9/pinyin-initial search and local editing
- `messages` — SMS inbox, reader, composer with drafts
- `calendar` — month grid with D-pad day/week navigation and event dots
- `clock` — alarm, timer, and stopwatch
- `calculator` — 4-function calculator (`↑+ ↓− ←× →÷`, `#` sign toggle)
- `files` — file manager (`org.argon.keypad.files`) with text/image viewers, folder create/rename/delete/sort, and read-only `ApkFileProvider` handoff to `installer`
- `camera` — Camera1 + `SurfaceView` app (`org.argon.keypad.camera`) with orientation fix, flash cycling, resolution picker, self-timer, and last-photo preview/delete
- `installer` — **privileged (`platform`-signed)** package installer/uninstaller (`org.argon.keypad.installer`) using `PackageInstaller.Session` (handles `ACTION_VIEW` for `file://`/`content://`, `ACTION_INSTALL_PACKAGE` for `content://` only so `PackageManagerService.getRequiredInstallerLPr()` stays satisfied, and `ACTION_DELETE`/`UNINSTALL_PACKAGE` at `priority="100"`)
- `systemui` — standalone transparent immersive status bar (`28dp`), events panel, form-factor-aware physical lockscreen (`ro.keypad.form_factor=slider|flip|candybar` + `LID_STATE_CHANGED`), and unified power menu (incl. reboot to recovery)

## Integrating into any LineageOS / AOSP project

Keep ONE checkout of `android_dumb_apps` (for example `~/project/android_dumb_apps`) and point each device build at it with `ANDROID_DUMB_APPS_DIR` (or symlink it):

1. Build unsigned APKs against your target device's framework jar:
   ```bash
   ANDROID_HOME="$HOME/Android/Sdk" \
     ~/project/android_dumb_apps/scripts/build-apks.sh \
     --framework "$OUT_DIR/target/common/obj/JAVA_LIBRARIES/framework_intermediates/classes.jar" \
     --out "$PWD/out/keypad-apks"
   ```
   (For standalone app-only integration without replacing SystemUI, pass `--modules launcher,settings,phone,contacts,messages,calendar,clock,calculator,files,camera`.)

2. Export `ANDROID_DUMB_APPS_DIR` and `ANDROID_DUMB_APPS_APK_DIR` during your Android build:
   ```bash
   export ANDROID_DUMB_APPS_DIR="$HOME/project/android_dumb_apps"
   export ANDROID_DUMB_APPS_APK_DIR="$PWD/out/keypad-apks"
   ```

3. In `device/<vendor>/<device>/Android.mk` (or `keypad/Android.mk`):
   ```makefile
   ifneq ($(strip $(ANDROID_DUMB_APPS_DIR)),)
   include $(ANDROID_DUMB_APPS_DIR)/lineageos/Android.mk
   endif
   ```

4. In your product makefile (e.g. `argon_go.mk`):
   ```makefile
   ifneq ($(strip $(ANDROID_DUMB_APPS_APK_DIR)),)
   include $(ANDROID_DUMB_APPS_DIR)/lineageos/dumb_apps.mk
   endif
   ```
   *(Works cleanly with external absolute paths outside `$(TOPDIR)` and never copies APKs or sources into the device tree.)*

## Notes

- `KeypadSettings`, `KeypadInstaller`, and `KeypadSystemUI` are built as `platform`-signed privileged modules under `/system/priv-app/`.
- Keep stock `com.android.packageinstaller` installed alongside `KeypadInstaller` so `ACTION_REQUEST_PERMISSIONS` dialogs keep working and `getRequiredInstallerLPr()` sees exactly one `ACTION_INSTALL_PACKAGE` + `file://` handler.

## Minimum Requirements

- JDK 17+, Android SDK 36, Gradle Wrapper (included)
- Min SDK: API 26 (Android 8.0+)
- `systemui`, `settings`, and `installer` require the target ROM's `framework_intermediates/classes.jar` and `platform` signature
