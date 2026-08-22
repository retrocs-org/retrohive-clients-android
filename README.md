# RetroHive for Android

The Android client for a RetroHive instance. Kotlin, Compose. Licence not settled yet.

**Status: sign in, browse, edit, add, scan, photograph, look up.** Twenty screens - the browser
and an entry's detail, editing and creation, the barcode scanner, photographs with their approval
chain, metadata lookup, the value history, notifications, tokens, appearance. Not "browse only"
for a long time now; that line was written when it was.

**It has still never been run on a device or an emulator here**, and several recent rounds were
written on a machine with no JDK 17 and no SDK, so `make test` could not start. Its publish check
is fatal by design for exactly that reason: it refuses rather than pushing something nobody has
built.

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

No local database or sync engine — every screen reads the network directly, unlike the iOS
client's offline-first design. That is a real difference in what the two apps can do with no
signal, and the honest version of "yet" is that nobody has started it.

## Building it

```
make compile   # ./gradlew compileDebugKotlin
make build     # ./gradlew assembleDebug
make run       # boot an emulator, install, launch
```

`BUILD.md` has the toolchain setup — JDK pinning, SDK detection, the emulator image.
