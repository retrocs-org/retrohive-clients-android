# Building and running it

## Android Studio

**Gradle 8.9**, pinned in `gradle/wrapper/gradle-wrapper.properties`. The
Android Gradle Plugin is 8.7.3, which is the first version that compiles against
SDK 35 - and 35 is what Google Play requires any upload to target. Each step is
forced by the one before it.

The wrapper is committed - `gradlew`, `gradlew.bat` and
`gradle/wrapper/gradle-wrapper.jar` - so a fresh clone builds with exactly that
version. `make wrapper` rewrites it with the system Gradle if it is ever missing
or pinned to something else; the Makefile's `GRADLE_VERSION` is the number that
decides, so editing the properties file by hand is undone on the next build.

1. **Open** this folder. Studio will fetch the Gradle wrapper and the dependencies on first
   sync — a few minutes once.
2. **Run**, with any emulator or a phone in developer mode.

Requires JDK 17, which recent Studio bundles. `minSdk` is 26.

## From the command line

Three separate questions, and it is worth knowing which one you are asking.

**Does it compile?** No device, no emulator, nothing running:

```
./gradlew compileDebugKotlin     # the Kotlin only, and the quickest answer
./gradlew assembleDebug          # the whole APK, including resources and the manifest
./gradlew test                   # the unit tests
```

`compileDebugKotlin` fails on Kotlin; `assembleDebug` additionally fails on anything wrong with
resources or the manifest — the theme and the AndroidX flag both failed there, not in the
compiler. Run the second when the first passes.

**Does it run on an emulator?**

```
emulator -avd retrohive &       # or start one from Studio's Device Manager
adb devices                      # wait for it to appear as `emulator-5554  device`
./gradlew installDebug
adb shell am start -n org.retrocs.retrohive/org.retrocs.retrohive.ui.IconVivid
```

That last line names **`IconVivid`, not `MainActivity`**, and it will not work with the obvious
name. The launcher entry is an `activity-alias` — one per app icon, exactly one enabled — and
`MainActivity` itself is `exported="false"` with no LAUNCHER filter, because with both the app
would appear twice in the drawer. `adb shell monkey -p org.retrocs.retrohive 1` starts it without
needing to know that.

**The keyboard does not work in the emulator.** An AVD made with `avdmanager create avd` and no
device profile has the hardware keyboard switched off, so typing goes nowhere and only the
on-screen keys work:

```
echo 'hw.keyboard=yes' >> ~/.android/avd/retrohive.avd/config.ini
```

Then close the emulator and start it again — the file is read at boot. Studio's Device Manager
sets this for you, which is why AVDs made there do not have the problem.

**Samsung: Auto Blocker first.** On One UI 6.1 and later this is on by default and blocks
everything below — adb over USB, wireless debugging, and installing an APK by tapping it. The
symptom is not an error but silence: `adb devices` lists nothing, wireless debugging refuses to
start, and a downloaded APK will not open.

**Settings › Security and privacy › Auto Blocker.** Turn it off, or clear the two switches
inside it: *Block software updates by USB cable* (which despite its name is what blocks adb) and
*Block app installs from unknown sources*. Wireless debugging needs it off entirely — it has no
exemption of its own.

Worth turning back on afterwards. It is a sensible default for a phone nobody is developing
against.

**Over wifi, when the cable is the problem.** Android 11 and later can be debugged without one,
which sidesteps charge-only cables and USB modes entirely.

On a Samsung the developer options are one level deeper than stock: **Settings › About phone ›
Software information**, tap **Build number** seven times, enter your PIN. Then **Settings ›
Developer options › Wireless debugging**, on, and *Allow* on the network.

Tap the **Wireless debugging** row itself and choose **Pair device with pairing code**. Leave
that screen open — it shows an address and a six-digit code:

```
make pair ADDR=192.168.1.20:37419     # then type the six-digit code
make connect ADDR=192.168.1.20:41003  # the OTHER port, from the main screen
make install
```

The two ports differ, which is what catches most people: the pairing dialogue shows one, the
Wireless debugging screen behind it shows another. Pairing is once per phone; connecting is once
per session, and again after the phone reboots.

**`protocol fault (couldn't read status message)`** during pairing means one of three things,
and the first is much the most likely: the port and the code change every time that dialogue is
opened, so a stale pair fails exactly like this — close it, open it again, use the new pair, and
type the code promptly. Second, an adb server started by a different adb binary; `make pair`
restarts the server itself now. Third, Auto Blocker.

Both devices have to be on the same network **and able to reach each other** — a guest SSID or
a network with client isolation will pair and then fail to connect.

**Getting it onto a phone without adb.** A debug APK is a complete app, signed with the debug
key, and every Android will install it once "install unknown apps" is allowed for whatever opened
it. So if `adb` cannot see the phone — a charge-only cable and a USB mode set to charging are the
two usual reasons, and neither has anything to do with the build:

A Mac cannot AirDrop to an Android. [LocalSend](https://localsend.org) is the closest thing that
crosses platforms — same local network, no account, no cloud:

```
brew install --cask localsend      # and the same app on the phone
make apk                           # builds and reveals the file in Finder
```

Drag the revealed file onto LocalSend and accept it on the phone. Both ends need to be on the
same network and allowed through the firewall; macOS asks the first time.

`make serve` is the fallback when LocalSend is not an option: it puts the APK on a URL to open
in the phone's browser, and stops with ctrl-c.

Android asks once for permission to install from whatever opened the file. On a Samsung that
permission is refused outright while Auto Blocker is on.

**Does it run on your phone?**

1. On the phone: **Settings › About phone**, tap **Build number** seven times, then
   **Settings › System › Developer options › USB debugging**.
2. Plug it in and answer **Allow USB debugging** on the phone itself. Without that answer `adb`
   sees the device as `unauthorized` and every command fails with nothing useful said.
3. Then:

```
adb devices                      # the phone, by serial
./gradlew installDebug
```

With an emulator running as well, Gradle installs to both. To pick one:

```
adb -s <serial> install -r app/build/outputs/apk/debug/app-debug.apk
```

`adb logcat --pid=$(adb shell pidof -s org.retrocs.retrohive)` shows what the app is saying, which
is where a crash on a real phone explains itself.

## Signing in from the emulator

The emulator has its own network. A public address works as it does in a browser:

```
https://retrohive.example
```

### Against a server on your own machine

Run the debug app with `make run`, then enter `http://10.0.2.2:8080`
at sign-in for a local RetroHive server listening on port 8080. The Android
emulator maps `10.0.2.2` to the host machine. Use development credentials and
test data because this connection uses HTTP. The debug build allows HTTP for
this address only. The release build requires an HTTPS address.

## Repeatable Android checks

GitHub Actions runs JVM tests, lint, a debug build, and the Android 34 emulator
checks. To run locally with a disposable emulator already booted:

```sh
./gradlew test lintDebug assembleDebug connectedDebugAndroidTest
python3 tools/android_smoke.py --disposable-emulator
```

The smoke script resets the app’s data on the emulator. It uses a loopback
fixture server and an included launcher image to check sign-in, offline
download, scan routing, draft resumption, and retry after a failed photo upload.

Before release, run the following on a physical Android phone with a test library:

1. Grant camera access. Scan a known printed barcode and verify that the right
   item opens. Tap **Scan next**, then scan an unknown code and verify the
   barcode is filled in on the new-item form.
2. Save an item with **Add & scan next** and confirm the scanner returns to the
   same library and section. Try a barcode shared by multiple copies.
3. Download for offline use, enable airplane mode, and reopen the app. Search
   for an item and scan its barcode from the saved catalogue.
4. Save an edit draft, pick a photo while offline, and try to upload it. Restart
   the app, recover both from **Pending work**, reconnect, and finish the upload.
   Check the caption and photo type on the test instance.

## Releases

`make release` runs `compile`, `test` and `build`, then packages the source and
the debug APK with SHA-256 checksums - see `RELEASING.md`. It is also the
quickest way to know the whole tree compiles: it stops at the first failure.

## Play Console builds

```sh
make bump-build      # Play refuses a versionCode it has seen
make bundle          # dist/android/retrohive-<version>-<build>.aab, release-signed
```

The upload key lives outside the repository. Make it once:

```sh
mkdir -p ~/.retrohive
keytool -genkeypair -v -keystore ~/.retrohive/upload.jks -alias upload \
    -keyalg RSA -keysize 4096 -validity 10000
```

and describe it in `~/.retrohive/android-signing.properties` (or set
`RETROHIVE_SIGNING` to another path):

```properties
storeFile=/Users/you/.retrohive/upload.jks
storePassword=...
keyAlias=upload
keyPassword=...
```

With Play App Signing - the default for new apps - Google re-signs for devices
and this key only proves an upload came from you; a lost one can be reset from
the Play Console. Back it up anyway. Without the properties file nothing
changes: debug builds and `make release` never need it.
