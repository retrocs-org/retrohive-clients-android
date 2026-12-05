# RetroHive for Android

The Android client for a RetroHive instance. Kotlin, Compose.

GPL v3.0, matching the engine and the web client. iOS is MIT only because the
App Store's distribution terms are not compatible with the GPL; Google Play has
no such conflict, so there was no reason for this one to differ.

**Status: sign in, browse, edit, add, scan, photograph, look up.** Twenty screens - the browser
and an entry's detail, editing and creation, the barcode scanner, photographs with their approval
chain, metadata lookup, the value history, notifications, tokens, appearance. Not "browse only"
for a long time now; that line was written when it was.

Run `make test` for the JVM tests. With an emulator running, use
`./gradlew connectedDebugAndroidTest` to check the debug build’s network policy.

## How it talks to the server

Same shape as the other two clients: sign in once for a token, then every request carries it.

```mermaid
sequenceDiagram
    participant App
    participant S as retrohive-core (the engine)

    App->>S: POST /api/v1/auth/login {username, password}
    S-->>App: {"data": {"token": "..."}}
    App->>App: token kept for the session (ApiClient)

    App->>S: GET /api/v1/items  Authorization: Bearer <token>
    S-->>App: {"data": [...]}
```

## Offline catalogue and drafts

Open the catalogue while online to save an account-specific copy on this device.
Use the account menu’s **Download for offline use** to sync on demand and
optionally cache cover thumbnails. If the server can’t be
reached, you can browse, search, and open saved entries while offline. The
offline banner shows the last sync time. Some photos and related information
still need a connection.

Scanning checks the saved catalogue first. A match opens immediately or
lets you choose between copies. Use **Scan next** to return to the scanner
with the same library and section selected.
An unknown code opens the new-item form with the barcode filled in. If the
instance returns one exact barcode match from metadata search, the form can
also fill in the title.

Open **Pending work** from the account menu to resume item drafts or retry
failed photos. Drafts and picked photos stay on the device until saved,
uploaded, or discarded.

## Building it

```
make compile   # ./gradlew compileDebugKotlin
make build     # ./gradlew assembleDebug
make run       # boot an emulator, install, launch
```

`BUILD.md` has the toolchain setup — JDK pinning, SDK detection, the emulator image.

## Support

RetroHive is free software and stays that way. If it saves you an afternoon of
spreadsheet work, it keeps the coffee going:

[![Support me on Ko-fi](https://ko-fi.com/img/githubbutton_sm.svg)](https://ko-fi.com/R7P325M7NE)

## Releasing

See [RELEASING.md](RELEASING.md).
