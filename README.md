# android_dumb_apps

Shared feature-phone (keypad-first, small-screen) Android apps and standalone SystemUI themed as **OrangeOS** (flat dark theme, `#FF7A00` primary accent, transparent immersive status bar, `120 dpi` `240×320` tuned typography). Designed to be referenced by multiple LineageOS / AOSP device ports from a single source repository.

## Keypad performance and volume keys

Use the [feature-phone porting standard](docs/FEATURE_PHONE_OPTIMIZATION.md) for the process budget, memory tests, app lifecycle and audio policy on both targets. Run `scripts/profile-keypad.py` for a read-only device snapshot. The volume overlay follows the stream selected by Android and yields to the cover when the flip is shut.

## Modules

- `common` — shared OrangeOS theme, flat softkeys, D-pad/keypad navigation, multi-tap `KeypadEditText`, unified bottom sheets (`KeypadDialogs`: options with `1–9` quick pick, confirm, input, live slider), Switch row component (`MenuActivity.Item.toggle`), lists, and forms
- `launcher` — standby screen (OrangeOS citrus mark, large clock, date, events, D-pad quick shortcuts, `#` long-press Silent/Normal toggle, `Options` → Events / Flashlight torch / Settings / Lock), 3×3 app grid (`1–9` quick launch, move/reorder mode persisted across reboots, reset order, uninstall for non-system apps, `App info` → `KeypadSettings`)
- `settings` — **privileged (`platform`-signed)** complete replacement for stock AOSP Settings (includes `directBootAware` `FallbackHome` and handles all standard `android.settings.*` intents):
  - `Connections`: Airplane mode toggle, Wi-Fi toggle/scan/connect/forget/add hidden network, Bluetooth toggle/rename/live discovery/pair/unpair, Mobile SIM/operator info
  - `Push services`: toggleable dual-channel push (`FCM push (Google)` with heartbeat & Checkin ID reset, `UnifiedPush (ntfy)` with configurable server URL, optional Bearer token, and live round-trip delivery self-test), registered apps management, and `Background whitelist` (Doze exemption for apps using native long connections)
  - `Display`: live brightness slider preview, auto brightness, screen timeout, live font size scale, vibration feedback
  - `Sound`: silent mode, live ringtone/media/alarm/call volume sliders, ringtone/notification/alarm tone pickers with live preview, vibrate & keypad tone toggles
  - `Battery`: level/status, Battery saver toggle, health, temperature, voltage
  - `Storage`: internal & SD card usage + quick jump to `Files`
  - `Date and time`: 24-hour & automatic time switches, 18-zone picker with UTC offsets, manual date/time inputs
  - `Language & input`: native locale picker (`LocalePicker.updateLocale`, CJK ready) + **`T9 keyboard`** settings (active IME toggle, per-language switches for `简体中文 (拼音)`, `English`, `Français`, `Deutsch`, `Español`, `Русский`, `日本語`, plus auto-capitalization, smart word-frequency learning, and key vibration toggles; handles `android.settings.INPUT_METHOD_SETTINGS`)
  - `Applications`: filter (All/User/System), sort (Name/Size), dedicated **`AppDetailsActivity`** (`Open`, `Force stop`, `Uninstall`, `Clear cache`, `Clear data`, concise runtime `Permissions` Switch toggles, APK metadata)
  - `Security`: lock keypad now, screen lock status, device form factor
  - `Developer options` (**unlocked by tapping `Build number` 7 times in `About`**): master toggle, `ADB debugging`, `Stay awake`, animation scales, `Show taps`, `Pointer location`, `Don't keep activities`, memory stats
  - `About`: OrangeOS version, model, Android version, `Build number` (7-tap unlock), kernel, IP, MAC, uptime, storage, memory, battery, `Options` → Reboot / Reboot to Recovery
- `phone` — T9-friendly dialer (`0` long-press `+`, green `CALL` softkey, `Up` / `Options` → `Recent calls` call log with call/SMS/save actions, `Send SMS`, `Save to contacts`, `Clear`)
- `contacts` — merged contacts with T9/pinyin-initial search (`#` quick text search), direct `Options` actions (Call/Message/Edit/New/Search), and pre-filled `phone` creation from dialer
- `messages` — SMS inbox with contact name resolution (`PhoneLookup`), smart timestamps, reader options (Reply/Call/Delete with confirm), and composer with drafts
- `calendar` — month grid (`*`/`#` prev/next month, `0` Today, `Options` → New event / Jump to date / Today / Month nav) with D-pad navigation and event dots
- `clock` — alarm, timer (presets + custom minutes), and stopwatch (`HH:MM:SS`)
- `calculator` — 4-function calculator (`↑+ ↓− ←× →÷`, `#` sign toggle, `%` percentage, 10-entry calculation `History`, clean text operator menu)
- `files` — file manager (`cc.jaxy.oos.files`) with copy/move/paste, internal/SD switcher, text viewer, multi-image viewer (Left/Right browse + delete), folder create/rename/delete/sort, and read-only `ApkFileProvider` handoff
- `camera` — Camera1 + `SurfaceView` app (`cc.jaxy.oos.camera`) with async open, orientation fix, digital zoom (Up/Down), flash cycling (Right), resolution picker, self-timer, and full photo gallery browser (Left/Right + delete)
- `browser` — dual-mode feature-phone browser (`cc.jaxy.oos.browser`, `99 KB` APK): zero-overhead native Start Page (`1–9` quick bookmarks + `0` URL/search bar), full **System WebView** mode with KaiOS/Symbian-style OrangeOS **virtual cursor** (`*` cursor ↔ scroll toggle, `OK` synthetic tap with automatic HTML `<input>` T9/Pinyin IME handoff, `2/8` page jump, `1/3` zoom, built-in ad/tracker blocker, no-image data saver, JS toggle), plus one-key (`5`) **Fast Native Reader Mode** (~`15 MB` RAM pure-text & link extractor) and `http(s)://` `ACTION_VIEW` handling
- `installer` — **privileged (`platform`-signed)** complete replacement for stock `PackageInstaller` (`cc.jaxy.oos.installer`): handles `ACTION_VIEW`/`ACTION_INSTALL_PACKAGE` (`file://` & `content://`), `ACTION_DELETE`/`UNINSTALL_PACKAGE`, and OrangeOS runtime permission prompts (`GrantPermissionsActivity` for `REQUEST_PERMISSIONS`)
- `ime` — built-in lightweight multilingual T9 & Pinyin `InputMethodService` (`cc.jaxy.oos.ime`, `1.1 MB` APK, ~`14 MB` PSS, zero SQLite):
  - 7 built-in binary dictionaries (`ime/scripts/build_dicts.py` → `ime/src/main/assets/dicts/`): `zh.t9p` (412 syllables + 24k `rime-ice` phrases + T9-initials abbreviations), `en`/`fr`/`de`/`es`/`ru` `.t9d` (12k–15k words each from AOSP LatinIME), `ja.t9j` (5k keitai kana→kanji readings from ICU EDICT), plus `abc` multi-tap and `123` numeric modes with LRU user frequency learning
  - Physical-keypad ergonomics: compact 2-row dark/orange candidate & Pinyin syllable strip, live inline composing preview, `1` smart punctuation cycle, `*` 3×3 tabbed Punctuation / Symbols / full-color Emoji picker (`1–9` quick pick, `0` page, `*` tab, recent emojis), `#` cycle enabled languages (long-press quick Mode picker), `BACK` smart backspace/clear, auto-hide on non-editable focus, and `cc.jaxy.oos.action.IME_STATE` sync with `KeypadSystemUI`
- `push` — **privileged (`platform`-signed)** ultra-lightweight single-process dual push daemon (`KeypadPush.apk`, `~37 KB`, package `com.google.android.gms`, zero third-party libraries):
  - **FCM (Google Cloud Messaging)**: native Android Checkin (`/checkin`), single TLS MCS v41 socket (`mtalk.google.com:5228`) with `AlarmManager` heartbeats, `c2dm/register3` proxy (Broadcast + Firebase `Messenger` RPC), minimal `com.google.android.gsf.gservices` `android_id` provider, and restricted privileged Signature Spoofing metadata
  - **UnifiedPush 2.0/3.0 Distributor**: single multiplexed `ntfy` NDJSON stream with configurable server URL, optional Bearer auth token, dynamic receiver enable/disable, and live round-trip delivery self-test
  - Completely stops itself (`0 MB` RAM) when both channels are disabled in `Settings`
- `systemui` — standalone transparent immersive status bar (`28dp`) with live OrangeOS IME mode badge, events/notifications panel with **Quick Controls** sheet (`Wi-Fi`, `Bluetooth`, `Flashlight` torch via Camera2 or sysfs, `Silent mode`, `Settings`, `Clear notifications`), form-factor-aware physical lockscreen (`ro.keypad.form_factor=slider|flip|candybar` + `LID_STATE_CHANGED`), and unified power menu (incl. reboot to recovery)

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

## Flip phones and the cover display

Weeknd uses the same 15 APKs as Argon. Build with the target framework JAR and choose `-PsystemUiApi=29` for Weeknd, or `-PsystemUiApi=27` for Argon. Keep each ROM's APK output in its own directory.

On Weeknd, `ro.keypad.form_factor=flip` selects flip behavior. The system publishes the current lid state as a sticky broadcast. With `ro.keypad.cover_display=weeknd`, SystemUI renders 128 × 160 RGB565 frames. The phone policy broadcasts `cc.jaxy.oos.action.COVER_WAKE` for an external key. The receiver requires the sender to hold DEVICE_POWER. A closed lid, external key, charger transition or new visible notification opens a seven-second glance. The incoming call page omits caller details. Opening the phone dismisses the cover without answering or ending a call.

The device service authenticates the SystemUI UID and checks the Hall sensor. The kernel arbitrates the shared SPI bus and backlights. Keep the service out of recovery. Run `scripts/test-cover.sh` with a local JDK to check the state transitions and notification privacy.

## Notes

- `KeypadSettings`, `KeypadInstaller`, and `KeypadSystemUI` are built as `platform`-signed privileged modules under `/system/priv-app/`.
- Together they completely replace stock `SystemUI`, `TrebuchetGo`, `Settings`, `Camera2`, and `PackageInstaller` with zero remaining stock AOSP UI APKs.

## Minimum Requirements

- JDK 17+, Android SDK 36, Gradle Wrapper (included)
- Min SDK: API 26 (Android 8.0+)
- `systemui`, `settings`, and `installer` require the target ROM's `framework_intermediates/classes.jar` and `platform` signature
