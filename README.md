# android_dumb_apps

Shared feature-phone (keypad-first, small-screen) Android apps and standalone SystemUI designed to be referenced by multiple LineageOS / AOSP device ports from a single source repository.

## Modules

- `common` — shared theme, softkeys, D-pad/keypad navigation, multi-tap `KeypadEditText`, dialogs, lists, and forms
- `launcher` — standby screen (hero clock, events, D-pad quick shortcuts) + 3×3 app grid (`1–9` quick launch)
- `settings` — compact Connections (Wi-Fi/BT toggles), Display, Sound, shortcuts, and About (model, Android, kernel, IP)
- `phone` — T9-friendly dialer (`0` long-press `+`, `CALL` key)
- `contacts` — merged contacts with T9/pinyin-initial search and local editing
- `messages` — SMS inbox, reader, composer with drafts
- `calendar` — month grid with D-pad day/week navigation and event dots
- `clock` — alarm, timer, and stopwatch
- `calculator` — 4-function calculator (`↑+ ↓− ←× →÷`, `#` sign toggle)
- `systemui` — standalone status bar, events panel, keyguard (keypad lock + PIN/password/pattern), and power menu (incl. reboot to recovery)

## Integrating into any LineageOS / AOSP project

Keep ONE checkout of `android_dumb_apps` (for example `~/project/android_dumb_apps`) and point each device build at it with `ANDROID_DUMB_APPS_DIR` (or symlink it):

1. Build unsigned APKs against your target device's framework jar:
   ```bash
   ANDROID_HOME="$HOME/Android/Sdk" \
     ~/project/android_dumb_apps/scripts/build-apks.sh \
     --framework "$OUT_DIR/target/common/obj/JAVA_LIBRARIES/framework_intermediates/classes.jar" \
     --out "$PWD/out/keypad-apks"
   ```
   (For standalone app-only integration without replacing SystemUI, pass `--modules launcher,settings,phone,contacts,messages,calendar,clock,calculator`.)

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
   $(call inherit-product, $(ANDROID_DUMB_APPS_DIR)/lineageos/dumb_apps.mk)
   endif
   ```
   *(If `ANDROID_DUMB_APPS_DIR` is outside `$(TOPDIR)`, use `include $(ANDROID_DUMB_APPS_DIR)/lineageos/dumb_apps.mk` directly — `dumb_apps.mk` uses `PRODUCT_PACKAGES` and `BUILD_PREBUILT`, so it works cleanly with external absolute paths and never copies APKs or XML into the device tree.)*

## Minimum Requirements

- JDK 17+, Android SDK 36, Gradle Wrapper (included)
- Min SDK: API 26 (Android 8.0+)
- SystemUI requires the target ROM's `framework_intermediates/classes.jar` and `platform` signature
