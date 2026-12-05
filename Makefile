# The three things worth typing.
#
# Everything here shells out to the Android SDK and Gradle. `make help` lists it
# all; README.md has how to install the toolchain on a Mac.

# Where this file lives, so none of it depends on where you are standing.
#
# `make -C /path/to/retrohive-clients-android test` works because -C changes directory
# first; `make -f /path/to/retrohive-clients-android/Makefile test` does not, because -f
# does not. Anchoring to the Makefile's own location makes both work.
ROOT := $(patsubst %/,%,$(dir $(abspath $(lastword $(MAKEFILE_LIST)))))

GRADLEW := $(ROOT)/gradlew
PACKAGE := org.retrocs.retrohive

# How to start the app.
#
# Each app icon is an activity-alias and exactly one is enabled; MainActivity
# itself is exported="false" with no LAUNCHER filter, because with both the app
# would appear twice in the drawer.
#
# Naming an alias directly is what this used to do, and it breaks the moment
# somebody picks a different icon: choosing one disables the other three, so
# `am start -n ....ui.IconVivid` then fails with "Activity class does not exist"
# on a device where the app is installed and working. The icon a person chose
# last is not something a build script can know.
#
# Asking the system to resolve the launcher intent instead - `monkey` sends the
# same one the drawer sends - lets whichever alias is enabled answer, which is
# exactly the question being asked.
LAUNCH := shell monkey -p $(PACKAGE) -c android.intent.category.LAUNCHER 1

# Which DNS the emulator asks.
#
# An emulator does not use the host's resolver. It runs its own, which forwards
# to whatever the host had configured *when it booted* and otherwise falls back
# to a public server - so a name that only exists on your own network resolves on
# a phone and fails in the emulator, with "No address associated with hostname"
# on an app that is working perfectly.
#
# Set DNS to your router or local resolver to fix that:
#
#     make run DNS=192.168.1.1
#
# Left empty the emulator behaves as before, because most instances are on a name
# the whole internet can see.
DNS ?=
EMULATOR_DNS := $(if $(DNS),-dns-server $(DNS),)

# Which emulator to boot. Empty means the first one defined, which is the common
# case. Name one when there are several:
#
#   make run AVD=pixel8
AVD ?=

# Gradle pinned by the wrapper, and this is the number that decides it.
#
# `make wrapper` re-pins to exactly this version, so it is the one that matters -
# editing gradle-wrapper.properties by hand is undone on the next run. That is
# what happened when the plugin moved: the properties file said 8.9, this said
# 8.7, and every build failed with "Minimum supported Gradle version is 8.9.
# Current version is 8.7" while the file on disk plainly said 8.9.
#
# 8.9 because the Android plugin is 8.7.3, which requires it; 8.7.3 because
# compileSdk 35 requires it; 35 because Google Play requires it of any upload.
# Each step is forced by the one before it.
#
# Not 9.x: AGP 8.7 does not run on Gradle 9, whatever the system Gradle happens
# to be - which is why the wrapper exists rather than calling `gradle` directly.
GRADLE_VERSION := 8.9
GRADLE_SHA256 := d725d707bfabd4dfdc958c624003b3c80accc03f7037b5122c4b1d0ef15cecab

# Java 17, found rather than assumed.
#
# The build sets jvmTarget 17 and the Android plugin is 8.7.3, which does not
# understand a newer JDK. When Gradle picks up whatever `java` happens to be on
# the path - Homebrew installs 26 now - the failure is the single line
#
#     * What went wrong:
#     26.0.1
#
# which names the version and nothing else, and reads like a corrupted message
# rather than "this JDK is too new". Pinning it here means the shell's JAVA_HOME
# does not decide whether the build works.
# Where the Android SDK is, found rather than required.
#
# Gradle wants ANDROID_HOME or a sdk.dir line in local.properties, and neither is
# in this repository on purpose: local.properties names one machine's paths and
# is in the forbidden list the publish script checks. So the shell used to decide
# whether the build worked, and the failure is
#
#     SDK location not found. Define a valid SDK location with an ANDROID_HOME
#     environment variable or by setting the sdk.dir path ...
#
# The two usual homes are Homebrew's command-line tools and the one Android
# Studio installs into. Whichever exists wins; an ANDROID_HOME already set is
# left alone, because somebody who set it meant it.
SDK_CANDIDATES := $(ANDROID_HOME) $(ANDROID_SDK_ROOT) \
                  /opt/homebrew/share/android-commandlinetools \
                  $(HOME)/Library/Android/sdk
SDK := $(firstword $(foreach d,$(SDK_CANDIDATES),$(wildcard $(d)/platform-tools)))
ifneq ($(strip $(SDK)),)
export ANDROID_HOME := $(patsubst %/platform-tools,%,$(SDK))
endif

# The tools, by full path when the SDK is known.
#
# These were called by bare name, so a shell without $ANDROID_HOME/platform-tools
# on its PATH got "command not found: adb" from a Makefile that had just worked
# out where the SDK is. Finding the SDK and then not using it is worse than not
# finding it.
ADB      := $(if $(wildcard $(ANDROID_HOME)/platform-tools/adb),$(ANDROID_HOME)/platform-tools/adb,adb)
EMULATOR := $(if $(wildcard $(ANDROID_HOME)/emulator/emulator),$(ANDROID_HOME)/emulator/emulator,emulator)
AVDMANAGER := $(if $(wildcard $(ANDROID_HOME)/cmdline-tools/latest/bin/avdmanager),$(ANDROID_HOME)/cmdline-tools/latest/bin/avdmanager,avdmanager)
SDKMANAGER := $(if $(wildcard $(ANDROID_HOME)/cmdline-tools/latest/bin/sdkmanager),$(ANDROID_HOME)/cmdline-tools/latest/bin/sdkmanager,sdkmanager)

# The emulator `make avd` builds.
#
# The ABI follows the machine rather than being written down. An x86_64 image on
# an Apple Silicon Mac installs, creates an AVD, and then fails to boot - which
# is a slow way to find out, because the download is over a gigabyte.
AVD_NAME  := retrohive
AVD_API   := 34
AVD_ABI   := $(if $(filter arm64,$(shell uname -m)),arm64-v8a,x86_64)
AVD_IMAGE := system-images;android-$(AVD_API);google_apis;$(AVD_ABI)

# Overridable so this is testable without a JDK installed at all.
JAVA_HOME_TOOL ?= /usr/libexec/java_home
JAVA_17 := $(shell $(JAVA_HOME_TOOL) -v 17 2>/dev/null)
ifneq ($(strip $(JAVA_17)),)
export JAVA_HOME := $(JAVA_17)
endif

.PHONY: help java sdk wrapper compile build device apk serve test run install devices emulators dns-check dns-off hosts avd avd-delete avd-recreate pair connect clean bundle signing

## What each of these is for
help:
	@echo
	@echo "  Compiling — no device needed"
	@echo "    make compile             the Kotlin only, and the quickest answer"
	@echo "    make build               the whole APK: resources and manifest too"
	@echo "    make test                the unit tests"
	@echo
	@echo "  Emulator"
	@echo "    make run                 boot an emulator, install, launch"
	@echo "    make run AVD=pixel8      a particular one"
	@echo "    make emulators           what is defined"
	@echo "    make dns-check HOST=x    what the emulator resolves, and why not"
	@echo "    make dns-off             turn Private DNS off on the emulator"
	@echo "    make hosts HOST=x IP=y   point a name straight at an address"
	@echo "    make avd                 make one, if it is not there already"
	@echo "    make avd-recreate        throw it away and make it again"
	@echo
	@echo "  Phone"
	@echo "    make device              build for a phone; does not install"
	@echo "    make install             build and put it on whatever is plugged in"
	@echo "    make apk                 show the APK, to send to a phone without adb"
	@echo "    make serve               put the APK on a URL this phone can open"
	@echo "    make devices             what adb can see"
	@echo "    make pair ADDR=ip:port   wifi, from the pairing dialogue"
	@echo "    make connect ADDR=ip:port  wifi, from the Wireless debugging screen"
	@echo
	@echo "  Play"
	@echo "    make bundle              a release-signed AAB for the Play Console (see BUILD.md)"
	@echo
	@echo "  Both"
	@echo "    make wrapper             write gradlew, if it is missing"
	@echo "    make java                check the JDK is one the build accepts"
	@echo "    make sdk                 check the Android SDK can be found"
	@echo "    make clean"
	@echo

## Write the Gradle wrapper, and re-pin it when it points at the wrong version
##
## Needed once on a fresh checkout where the wrapper was not committed. It has to
## run inside the project: `gradle wrapper` anywhere else says "does not contain
## a Gradle build" and offers to create a new project, which is not wanted.
##
## The version is checked, not just the file.
##
## This used to accept any gradlew that existed. A wrapper left pointing at
## Gradle 9 then ran, failed on something unrelated-looking - "Could not create
## problems-report directory" - and got re-pinned to 8.7 by the fallback below.
## The second run worked, against a `build/` directory the first one had written.
## What came back was the module's own classes missing from the test compile,
## sixteen unresolved references, and nothing pointing at Gradle at all.
##
## So a mismatch re-pins *and* removes the build directories. Output from two
## Gradle versions in one tree is not something to reuse.
##
## The build directories go before the system Gradle runs, not only on a
## mismatch. Writing the wrapper is the one command here that runs under whatever
## Gradle is installed - 9.6.1 on this machine - and it failed with
##
##     Could not create problems-report directory .../build/reports/problems
##
## against a `build/` an older Gradle had left. That message is about a report
## nobody asked for and says nothing about the wrapper, so it went past as noise
## while looking like the real failure.
##
## Its output is swallowed and the result is checked instead: the wrapper either
## exists and names the right version afterwards, or it does not. If it does not,
## the command is run again with its output shown - the only time those pages are
## worth reading is when they are the answer.
wrapper:
	@props=$(ROOT)/gradle/wrapper/gradle-wrapper.properties; \
	if [ -x "$(GRADLEW)" ] && grep -Fqx "distributionSha256Sum=$(GRADLE_SHA256)" "$$props" && grep -q "gradle-$(GRADLE_VERSION)-" "$$props" 2>/dev/null; then \
	    echo "  gradlew is already here, pinned to $(GRADLE_VERSION)"; \
	elif command -v gradle >/dev/null 2>&1; then \
	    if [ -x "$(GRADLEW)" ]; then \
	        echo "  gradlew points at another Gradle - re-pinning"; \
	    fi; \
	    rm -rf $(ROOT)/build $(ROOT)/app/build $(ROOT)/.gradle; \
	    if [ -d "$(ROOT)/BUILD" ]; then rm -rf "$(ROOT)/BUILD"; fi; \
	    echo "  writing the wrapper with the system Gradle ($$(gradle --version 2>/dev/null | sed -n 's/^Gradle //p' | head -1))"; \
	    (cd $(ROOT) && gradle wrapper --gradle-version $(GRADLE_VERSION) --gradle-distribution-sha256-sum $(GRADLE_SHA256) >/dev/null 2>&1); \
	    if [ ! -f "$(GRADLEW)" ] || ! grep -Fqx "distributionSha256Sum=$(GRADLE_SHA256)" "$$props" || ! grep -q "gradle-$(GRADLE_VERSION)-" "$$props" 2>/dev/null; then \
	        echo "  the wrapper was not written. What the system Gradle said:" >&2; \
	        (cd $(ROOT) && gradle wrapper --gradle-version $(GRADLE_VERSION) --gradle-distribution-sha256-sum $(GRADLE_SHA256) 2>&1 | tail -20) >&2; \
	        exit 1; \
	    fi; \
	    chmod +x $(GRADLEW); \
	    echo "  wrapper written, pinned to Gradle $(GRADLE_VERSION)"; \
	else \
	    echo "  gradle is not installed: brew install gradle" >&2; exit 1; \
	fi

## Java 17 has to be there
##
## Checked once rather than left to fail inside Gradle, where the message is a
## version number on its own.
java:
	@if [ -z "$(JAVA_17)" ]; then \
	    echo "  no JDK 17. The Android plugin here does not run on a newer one:" >&2; \
	    echo "    brew install --cask temurin@17" >&2; \
	    $(JAVA_HOME_TOOL) -V 2>&1 | head -5 | sed 's/^/    /' >&2; \
	    exit 1; \
	fi

## The SDK has to be findable
sdk:
	@if [ -z "$(ANDROID_HOME)" ]; then \
	    echo "  no Android SDK found. Looked in:" >&2; \
	    for d in $(SDK_CANDIDATES); do echo "    $$d" >&2; done; \
	    echo "  install it, or set ANDROID_HOME:" >&2; \
	    echo "    brew install --cask android-commandlinetools" >&2; \
	    exit 1; \
	fi

## Does the Kotlin compile
compile: java sdk wrapper
	cd $(ROOT) && ./gradlew compileDebugKotlin

## Does the whole APK build
##
## Separate from `compile` because they fail in different places: resources and
## the manifest are only read here, and both of the first two failures this
## project ever had were of that kind rather than Kotlin.
build: java sdk wrapper
	cd $(ROOT) && ./gradlew assembleDebug

## Build for a phone
##
## The same word the iOS Makefile uses, and the same meaning: it builds and does
## not install. There is nothing extra to do here - an Android debug build is
## already signed with the debug key and needs no team id - so this is `build`
## with a line at the end saying what comes next, because typing `device` and
## getting a silent success is how somebody stands there wondering.
device: build
	@echo
	@echo "  Built. It is not on the phone yet:"
	@echo "      make install"
	@echo

## Show the built APK, for getting it onto a phone without adb
##
## A debug APK is a complete, installable app - it is signed with the debug key,
## which every Android accepts once "install unknown apps" is allowed for
## whatever opened it. So when adb cannot see the phone at all, and the cable or
## the USB mode is the problem rather than anything about the build, this is the
## way round it: AirDrop it, mail it, put it on a share, and tap it on the phone.
apk: build
	@apk=$(ROOT)/app/build/outputs/apk/debug/app-debug.apk; \
	if [ ! -f "$$apk" ]; then echo "  no APK at $$apk" >&2; exit 1; fi; \
	echo; \
	echo "  $$apk"; \
	echo "  $$(du -h "$$apk" | cut -f1), built $$(date -r "$$apk" '+%H:%M')"; \
	echo; \
	echo "  LocalSend is the least awkward way across: brew install --cask localsend,"; \
	echo "  the same app on the phone, and drag this file onto it. Failing that,"; \
	echo "  make serve puts it on a URL instead."; \
	echo; \
	echo "  Android asks once for permission to install from whatever app opened"; \
	echo "  it - LocalSend, the browser, Files. On a Samsung that permission is"; \
	echo "  refused outright while Auto Blocker is on."; \
	echo; \
	[ "$$(uname)" = "Darwin" ] && open -R "$$apk" >/dev/null 2>&1 || true

## Pair with a phone over wifi
##
##   make pair ADDR=192.168.1.20:37419      the pairing screen's address
##
## Two different ports, which is the thing that catches people: the pairing
## dialogue shows one, and the main Wireless debugging screen shows another for
## connecting. Pairing is once per phone; connecting is once per session.
pair:
	@if [ -z "$(ADDR)" ]; then \
	    echo "  make pair ADDR=<ip>:<port>   - from 'Pair device with pairing code'" >&2; \
	    exit 1; \
	fi
	@# The server is stopped first on purpose.
	@#
	@# "protocol fault (couldn't read status message)" is what adb says when a
	@# server started by a different adb binary is already running - Android
	@# Studio ships its own - and it says the same thing for a pairing session
	@# that has expired. Restarting costs a second and removes one of the two.
	@$(ADB) kill-server >/dev/null 2>&1 || true
	@$(ADB) pair $(ADDR) || { \
	    echo >&2; \
	    echo "  Pairing failed. The usual reasons, in order:" >&2; \
	    echo "    1. The port and code change every time that dialogue opens." >&2; \
	    echo "       Close it, open it again, and use the new pair." >&2; \
	    echo "    2. Auto Blocker on a Samsung: Settings > Security and privacy." >&2; \
	    echo "    3. The phone is on a network this Mac cannot reach - a guest" >&2; \
	    echo "       SSID or client isolation pairs and then fails." >&2; \
	    echo >&2; \
	    echo "  adb here is $(ADB)" >&2; \
	    $(ADB) version 2>&1 | head -2 | sed 's/^/    /' >&2; \
	    exit 1; \
	}

## Connect to a phone already paired
##
##   make connect ADDR=192.168.1.20:41003   the Wireless debugging screen's address
connect:
	@if [ -z "$(ADDR)" ]; then \
	    echo "  make connect ADDR=<ip>:<port>   - from the Wireless debugging screen" >&2; \
	    echo "  not the pairing port; they are different" >&2; \
	    exit 1; \
	fi
	$(ADB) connect $(ADDR)
	@$(ADB) devices -l

## Serve the APK over the network, to download on a phone
##
## Because a Mac cannot AirDrop to an Android, and the alternatives are a cloud
## account or a cable that is already not working. This puts the APK on a URL on
## the local network; open it in the phone's browser and tap the download.
##
## Stops with ctrl-c. Nothing else in the directory is served: the APK is copied
## somewhere empty first, so this is not a way to accidentally publish a source
## tree.
serve: build
	@apk=$(ROOT)/app/build/outputs/apk/debug/app-debug.apk; \
	dir=$$(mktemp -d); cp "$$apk" "$$dir/retrohive.apk"; \
	ip=$$(ipconfig getifaddr en0 2>/dev/null || ipconfig getifaddr en1 2>/dev/null); \
	if [ -z "$$ip" ]; then echo "  could not work out this Mac's address" >&2; exit 1; fi; \
	echo; \
	echo "  On the phone, open:  http://$$ip:8000/retrohive.apk"; \
	echo; \
	echo "  Android will ask once for permission to install from the browser."; \
	echo "  On a Samsung that permission is refused outright while Auto Blocker"; \
	echo "  is on: Settings > Security and privacy > Auto Blocker."; \
	echo; \
	echo "  ctrl-c when the download has finished."; \
	echo; \
	cd "$$dir" && python3 -m http.server 8000

## The unit tests
test: java sdk wrapper
	cd $(ROOT) && ./gradlew test

## Make the emulator this project runs on
##
## Idempotent: an AVD that is already there is left alone. `make avd-recreate`
## is the one that throws it away first, for an emulator that has got into a
## state rather than one that is merely old.
##
## The system image is installed if it is missing, which is a download of over a
## gigabyte - said out loud before it starts rather than discovered by watching a
## progress bar.
##
## `avdmanager create` asks whether you want a custom hardware profile and waits
## for an answer. Piping `no` is how you tell it not to; without it the target
## hangs on a prompt that scrolls past in make's output.
avd: sdk java
	@if $(AVDMANAGER) list avd 2>/dev/null | grep -q "Name: $(AVD_NAME)$$"; then \
	    echo "  $(AVD_NAME) already exists. make avd-recreate replaces it."; \
	else \
	    if ! $(SDKMANAGER) --list_installed 2>/dev/null | grep -q "$(AVD_IMAGE)"; then \
	        echo "  installing $(AVD_IMAGE) - this is a large download"; \
	        yes | $(SDKMANAGER) --install "$(AVD_IMAGE)" >/dev/null || exit 1; \
	    fi; \
	    echo "  creating $(AVD_NAME) on $(AVD_ABI)"; \
	    echo no | $(AVDMANAGER) create avd -n "$(AVD_NAME)" -k "$(AVD_IMAGE)" >/dev/null || exit 1; \
	    cfg="$$HOME/.android/avd/$(AVD_NAME).avd/config.ini"; \
	    if grep -q '^hw\.keyboard=' "$$cfg" 2>/dev/null; then \
	        sed -i.bak 's/^hw\.keyboard=.*/hw.keyboard=yes/' "$$cfg" && rm -f "$$cfg.bak"; \
	    else \
	        printf 'hw.keyboard=yes\n' >> "$$cfg"; \
	    fi; \
	    echo "  $(AVD_NAME) created, with the hardware keyboard on"; \
	fi

## Throw the emulator away
##
## Refuses while it is running: deleting an AVD underneath a booted emulator
## leaves a process with no configuration and a directory half removed.
avd-delete:
	@if $(ADB) devices | grep -q '^emulator-.*device$$'; then \
	    echo "  an emulator is running. Close it first." >&2; exit 1; \
	fi
	@$(AVDMANAGER) delete avd -n "$(AVD_NAME)" 2>/dev/null \
	  && echo "  $(AVD_NAME) deleted" \
	  || echo "  $(AVD_NAME) was not there"

## Throw it away and make it again
##
## For an emulator that has got into a state - a wedged snapshot, a filesystem
## somebody filled - rather than one that is simply out of date.
avd-recreate: avd-delete avd

## What emulators are defined
## What the emulator can resolve
##
## `-dns-server` is passed at boot and is meant to fix a name that only your own
## network publishes. When it does not, the next question is which of three
## things is in the way, and guessing at that from the outside wastes an evening:
##
##   * the emulator never got the flag - it was already running, and the flag is
##     read at boot only;
##   * it got the flag and the resolver is unreachable from inside the NAT;
##   * it can reach the resolver and Private DNS is overriding it. Android 9 and
##     later default that to Automatic, which tries DNS-over-TLS to a public
##     server - and a public server has never heard of your LAN name.
##
## This prints what the emulator itself says, which tells the three apart.
##
##     make dns-check HOST=retrohive.noh.nu
HOST ?= example.com
dns-check:
	@echo "  private DNS mode (off is what a LAN name needs):"
	@$(ADB) shell settings get global private_dns_mode 2>/dev/null || echo "    could not read it"
	@echo "  resolving $(HOST) from inside the emulator:"
	@$(ADB) shell ping -c 1 -W 2 $(HOST) 2>&1 | head -2 || true
	@echo
	@echo "  if Private DNS is 'opportunistic' or 'hostname', turn it off with:"
	@echo "      make dns-off"

## Turn Private DNS off on the emulator
##
## Android tries DNS-over-TLS by default, which cannot resolve a name only your
## own network publishes - the public resolver it talks to has never heard of it.
## Off is the setting an emulator on a private network wants.
dns-off:
	@$(ADB) shell settings put global private_dns_mode off
	@echo "  private DNS off; the app may need restarting"

## Point a name at an address on the emulator directly
##
## The last resort, and the one that does not depend on any resolver: write the
## name into the emulator's own hosts file. Works on a standard AVD, which is
## rootable; a Google Play image is not, and there `make dns-off` is the answer.
##
##     make hosts HOST=retrohive.noh.nu IP=172.16.1.1
hosts:
	@if [ -z "$(HOST)" ] || [ -z "$(IP)" ]; then \
	    echo "  usage: make hosts HOST=name IP=address" >&2; exit 1; \
	fi
	@$(ADB) root >/dev/null 2>&1 || true
	@$(ADB) remount >/dev/null 2>&1 || true
	@$(ADB) shell "grep -q ' $(HOST)$$' /etc/hosts || echo '$(IP) $(HOST)' >> /etc/hosts" \
	    && echo "  $(HOST) -> $(IP) on the emulator" \
	    || echo "  could not write /etc/hosts - a Google Play image is not rootable" >&2

emulators:
	@$(EMULATOR) -list-avds 2>/dev/null || \
	  echo "  emulator is not on PATH: add \$$ANDROID_HOME/emulator to it"

## What adb can see
devices:
	@$(ADB) devices -l 2>/dev/null || echo "  adb is not on PATH: add \$$ANDROID_HOME/platform-tools"

## Boot an emulator, install, and launch
##
## Waits for the device rather than assuming: an emulator takes half a minute to
## become useful, and `install` against one that is still booting fails with a
## message about the device being offline.
##
## Uses $(EMULATOR) and $(ADB) rather than the bare names. This called `emulator`
## and `adb` directly and sent their errors to /dev/null; on a machine where the
## SDK is installed but its emulator directory is not on PATH - the normal state,
## since nothing puts it there - the listing failed silently and the empty result
## was reported as "no emulator defined".
##
## The hardware keyboard is switched on rather than complained about. An AVD made
## by avdmanager has it off, so the Mac's keys reach nothing. The line is replaced
## when it is there and appended when it is not: appending unconditionally leaves
## `hw.keyboard=no` above the new line and the emulator reads the first.
##
## No comments inside the recipe. A `@#` line is only a comment when it is its
## own recipe line - inside a backslash-continued command it is handed to the
## shell, which answers "@#: command not found" and stops. That is what happened
## to the last version of this file.
run: build
	@avd="$(AVD)"; \
	if [ -z "$$avd" ]; then avd=$$($(EMULATOR) -list-avds 2>/dev/null | head -1); fi; \
	if [ -z "$$avd" ]; then \
	    if ! $(EMULATOR) -version >/dev/null 2>&1; then \
	        echo "  the emulator binary could not be run: $(EMULATOR)" >&2; \
	        echo "  \$$ANDROID_HOME is $(if $(ANDROID_HOME),$(ANDROID_HOME),unset)" >&2; \
	        echo "  install it, or point ANDROID_HOME at the SDK:" >&2; \
	        echo "    sdkmanager --install 'emulator'" >&2; \
	    else \
	        echo "  the emulator runs, and has no AVD defined:" >&2; \
	        echo "    make avd" >&2; \
	    fi; \
	    exit 1; \
	fi; \
	cfg="$$HOME/.android/avd/$$avd.avd/config.ini"; \
	if [ -f "$$cfg" ] && ! grep -q '^hw\.keyboard=yes' "$$cfg"; then \
	    if grep -q '^hw\.keyboard=' "$$cfg"; then \
	        sed -i.bak 's/^hw\.keyboard=.*/hw.keyboard=yes/' "$$cfg" && rm -f "$$cfg.bak"; \
	    else \
	        printf 'hw.keyboard=yes\n' >> "$$cfg"; \
	    fi; \
	    echo "  turned the hardware keyboard on for $$avd"; \
	    if $(ADB) devices | grep -q '^emulator-.*device$$'; then \
	        echo "  it is read at boot, so close the running emulator and run this again" >&2; \
	    fi; \
	fi; \
	if ! $(ADB) devices | grep -q '^emulator-.*device$$'; then \
	    echo "  booting $$avd"; \
	    ($(EMULATOR) -avd "$$avd" $(EMULATOR_DNS) >/dev/null 2>&1 &) ; \
	    $(ADB) wait-for-device; \
	    until [ "$$($(ADB) shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = "1" ]; do \
	        sleep 2; \
	    done; \
	else \
	    echo "  an emulator is already running"; \
	fi; \
	cd $(ROOT) && ./gradlew installDebug && \
	$(ADB) $(LAUNCH) >/dev/null

## Install onto a plugged-in phone
##
## Separate from `run`, which is about an emulator. With both attached Gradle
## installs to both; name one with SERIAL to be certain:
##
##   make install SERIAL=1A2B3C4D
install: build
	@# Checked here rather than left to Gradle, which says "No connected
	@# devices!" and nothing about why - and the why is almost always the
	@# authorisation prompt on the phone, which is easy to miss and does not
	@# come back on its own.
	@if [ -z "$(SERIAL)" ] && ! $(ADB) devices | grep -qE '	device$$'; then \
	    echo "  adb cannot see a device. What it does see:" >&2; \
	    $(ADB) devices -l 2>&1 | sed 's/^/    /' >&2; \
	    echo >&2; \
	    if $(ADB) devices | grep -q 'unauthorized'; then \
	        echo "  The phone is attached but has not been trusted. Unlock it and" >&2; \
	        echo "  answer 'Allow USB debugging'. If no prompt appears:" >&2; \
	        echo "    Developer options > Revoke USB debugging authorisations" >&2; \
	        echo "    then unplug and plug in again." >&2; \
	    else \
	        echo "  On the phone: Settings > About phone, tap Build number seven" >&2; \
	        echo "  times, then Settings > System > Developer options > USB debugging." >&2; \
	        echo "  A charge-only cable will not do it either." >&2; \
	        echo "  Then: adb kill-server && adb devices" >&2; \
	    fi; \
	    exit 1; \
	fi
	@if [ -n "$(SERIAL)" ]; then \
	    $(ADB) -s $(SERIAL) install -r $(ROOT)/app/build/outputs/apk/debug/app-debug.apk && \
	    $(ADB) -s $(SERIAL) $(LAUNCH) >/dev/null; \
	else \
	    cd $(ROOT) && ./gradlew installDebug && $(ADB) $(LAUNCH) >/dev/null; \
	fi

clean:
	cd $(ROOT) && ./gradlew clean 2>/dev/null || true
	rm -rf $(ROOT)/app/build $(ROOT)/build $(ROOT)/.gradle
	@# A directory called BUILD is Gradle's output under a case-insensitive
	@# filesystem, not the build number. Removed by name so a tree that has one
	@# recovers; the number lives in BUILDNUMBER and is never touched here.
	@if [ -d "$(ROOT)/BUILD" ]; then rm -rf "$(ROOT)/BUILD"; echo "  removed a stray BUILD directory"; fi

## A release-signed bundle for the Play Console
##
## Signed with the upload key named in a properties file outside the repository
## (app/build.gradle.kts says which keys it holds). Play re-signs for devices
## with its own app signing key; this one only proves the upload is yours.
##
## The AAB is copied to dist/android with the version and build number in its
## name. versionCode comes from BUILDNUMBER and Play refuses one it has seen, so
## `make bump-build` first.
SIGNING ?= $(or $(RETROHIVE_SIGNING),$(HOME)/.retrohive/android-signing.properties)
VERSION_NAME := $(shell cat $(ROOT)/VERSION 2>/dev/null)
BUILD_NO     := $(shell cat $(ROOT)/BUILDNUMBER 2>/dev/null)

signing:
	@test -f "$(SIGNING)" || { \
	    echo "  No signing file at $(SIGNING)." >&2; \
	    echo "  Make an upload key once, outside this repository:" >&2; \
	    echo "    mkdir -p ~/.retrohive && keytool -genkeypair -v -keystore ~/.retrohive/upload.jks \\" >&2; \
	    echo "        -alias upload -keyalg RSA -keysize 4096 -validity 10000" >&2; \
	    echo "  then write $(SIGNING) with storeFile, storePassword, keyAlias, keyPassword." >&2; \
	    exit 1; }
	@for k in storeFile storePassword keyAlias keyPassword; do \
	    grep -q "^$$k=" "$(SIGNING)" || { echo "  $(SIGNING) has no $$k=" >&2; exit 1; }; \
	done

bundle: java sdk wrapper signing
	cd $(ROOT) && RETROHIVE_SIGNING="$(SIGNING)" ./gradlew bundleRelease
	@mkdir -p $(ROOT)/dist/android
	@out=$(ROOT)/dist/android/retrohive-$(VERSION_NAME)-$(BUILD_NO).aab; \
	cp $(ROOT)/app/build/outputs/bundle/release/app-release.aab "$$out"; \
	echo; echo "  $$out"; \
	echo "  Upload it in the Play Console under Test and release."

include tools/release.mk
