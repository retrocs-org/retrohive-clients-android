#!/usr/bin/env python3
"""Exercise RetroHive against a loopback fixture on a disposable Android 34 emulator."""

import argparse
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
from pathlib import Path
import re
import subprocess
from threading import Thread
import time
from urllib.parse import parse_qs, urlparse
from xml.etree import ElementTree

ROOT = Path(__file__).resolve().parents[1]
PACKAGE = "org.retrocs.retrohive"
IMAGE = ROOT / "app/src/main/res/mipmap-xxxhdpi/ic_launcher.png"
DEVICE_IMAGE = "/sdcard/DCIM/RetroHiveSmoke.png"
LIBRARY = {"id": 1, "name": "Demo Library", "access": "owner"}
PLATFORM = {"id": 3, "name": "Amiga", "slug": "amiga"}
CATEGORY = {"id": 4, "name": "Games", "slug": "games", "platform_id": 3}
USER = {"id": 1, "username": "smoke", "display_name": "Smoke Member", "is_admin": False}
ITEM = {
    "id": 20, "title": "Superfrog", "domain": "software", "status": "owned",
    "barcode": "1234567890123", "platform": PLATFORM, "library": LIBRARY,
    "category": CATEGORY, "can_edit": True,
}


class Fixture(BaseHTTPRequestHandler):
    def respond(self, data, status=200):
        self.payload({"data": data}, status)

    def payload(self, body, status=200):
        self.send_response(status)
        self.send_header("Content-Type", "application/json")
        self.end_headers()
        self.wfile.write(json.dumps(body).encode())

    def do_POST(self):
        body = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
        if self.path == "/api/v1/auth/login":
            assert body["username"] == "smoke"
            self.respond({"token": "smoke-test-token", "user": USER})
        elif self.path == "/api/v1/items":
            self.server.created.append(body)
            self.respond({**ITEM, **body, "id": 21}, 201)
        elif self.path == "/api/v1/items/20/images":
            self.server.uploads.append(body)
            if len(self.server.uploads) == 1:
                self.payload({"error": {"message": "Simulated upload failure"}}, 503)
            else:
                self.respond([{"id": 5, "kind": "box_front"}], 201)
        else:
            self.respond({}, 404)

    def do_GET(self):
        url = urlparse(self.path)
        query = parse_qs(url.query)
        path = url.path.removeprefix("/api/v1")
        if path == "/cover.png":
            image = IMAGE.read_bytes()
            self.send_response(200)
            self.send_header("Content-Type", "image/png")
            self.send_header("Cache-Control", "public, max-age=3600")
            self.end_headers()
            self.wfile.write(image)
        elif path == "/sync":
            full = not bool(query.get("since"))
            self.respond({"server_time": "2026-01-01T00:00:00Z", "full_sync": full,
                          "libraries": [LIBRARY], "platforms": [PLATFORM],
                          "items": [ITEM] if full else [], "deleted": {"items": []}})
        elif path == "/profile":
            self.respond(USER)
        elif path == "/libraries":
            self.respond([LIBRARY])
        elif path == "/platforms":
            self.respond([PLATFORM])
        elif path == "/categories":
            self.respond([CATEGORY])
        elif path == "/items":
            self.respond([ITEM])
        elif path == "/items/20":
            self.respond(ITEM)
        elif path.startswith("/barcode/"):
            code = path.rsplit("/", 1)[-1]
            self.server.barcode_calls.append(code)
            self.respond({"barcode": code, "items": [ITEM] if code == ITEM["barcode"] else []})
        elif path == "/metadata/search":
            code = query.get("q", [""])[0].removeprefix("barcode:")
            self.respond([{"title": "Verified title", "barcode": code}])
        else:
            self.respond([])


def adb(*args, capture=False):
    return subprocess.run(
        ["adb", "-e", *args], check=True, timeout=30,
        stdout=subprocess.PIPE if capture else None,
    ).stdout


def shell(*args, capture=False):
    return adb("shell", *args, capture=capture)


def nodes():
    shell("rm", "-f", "/sdcard/retrohive-smoke.xml")
    shell("uiautomator", "dump", "/sdcard/retrohive-smoke.xml", capture=True)
    return list(ElementTree.fromstring(shell("cat", "/sdcard/retrohive-smoke.xml", capture=True)).iter("node"))


def labels(node):
    return node.get("text") or "", node.get("content-desc") or ""


def wait_for(predicate, description):
    displayed = []
    deadline = time.monotonic() + 35
    while time.monotonic() < deadline:
        try:
            displayed = nodes()
        except (subprocess.CalledProcessError, ElementTree.ParseError):
            continue
        for node in displayed:
            if predicate(node):
                return node
    raise AssertionError(f"Missing {description}. Visible labels: {[labels(node) for node in displayed]}")


def visible(label):
    return wait_for(lambda node: label in labels(node), label)


def tap(node):
    left, top, right, bottom = map(int, re.findall(r"\d+", node.get("bounds")))
    shell("input", "tap", str((left + right) // 2), str((top + bottom) // 2))


def click(label):
    tap(visible(label))


def enter(label, value):
    click(label)
    shell("input", "text", value.replace(" ", "%s"))
    shell("input", "keyevent", "4")


def launch():
    shell("am", "force-stop", PACKAGE)
    shell("am", "start", "-W", "-n", f"{PACKAGE}/.ui.IconVivid")


def scan(code):
    for node in nodes():
        if labels(node)[0] in {"Don’t allow", "Don't allow"}:
            tap(node)
            break
    click("Type code")
    enter("Barcode", code)
    click("Use barcode")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--disposable-emulator", action="store_true", required=True,
                        help="Allow resetting RetroHive app data on the selected emulator")
    parser.parse_args()
    assert shell("getprop", "ro.kernel.qemu", capture=True).strip() == b"1", "An emulator is required"
    server = ThreadingHTTPServer(("127.0.0.1", 0), Fixture)
    server.uploads = []
    server.barcode_calls = []
    server.created = []
    ITEM["cover"] = {"thumb": f"http://10.0.2.2:{server.server_port}/cover.png"}
    Thread(target=server.serve_forever, daemon=True).start()
    try:
        apk = ROOT / "app/build/outputs/apk/debug/app-debug.apk"
        adb("install", "-r", str(apk))
        shell("pm", "clear", PACKAGE)
        shell("input", "keyevent", "82")
        launch()
        enter("Address", f"http://10.0.2.2:{server.server_port}")
        enter("Username", "smoke")
        enter("Password", "fixture-password")
        click("Sign in")
        visible(ITEM["title"])

        click("SM")
        click("Download for offline use")
        click("Cache cover thumbnails for Demo Library")
        click("Download")
        visible("Catalogue saved. Cached 1 cover thumbnail.")
        click("Back")

        click("Scan a barcode")
        scan(ITEM["barcode"])
        visible("Scan next")
        assert ITEM["barcode"] not in server.barcode_calls, "Saved barcode contacted the lookup endpoint"
        click("Scan next")
        scan("9876543210123")
        visible("Verified title")
        launch()
        click("SM")
        click("Pending work")
        click("Verified title")
        visible("9876543210123")
        click("Choose one")
        click("Games")
        click("Add & scan next")
        visible("Type code")
        assert len(server.created) == 1 and server.created[0]["library_id"] == 1
        assert server.created[0]["barcode"] == "9876543210123"
        launch()

        adb("push", str(IMAGE), DEVICE_IMAGE)
        shell("am", "broadcast", "-a", "android.intent.action.MEDIA_SCANNER_SCAN_FILE",
              "-d", f"file://{DEVICE_IMAGE}")
        click(ITEM["title"])
        click("Photos")
        click("Add a photo")
        tap(wait_for(lambda node: labels(node)[1].startswith("Photo taken"), "photo picker fixture"))
        enter("Caption", "Saved caption")
        click("Upload photo")
        visible("Retry upload")
        launch()
        click("SM")
        click("Pending work")
        click("Failed photo upload")
        visible("Saved caption")
        click("Retry upload")
        visible("Add a photo")
        assert len(server.uploads) == 2, "Expected the original upload and one retry"
        assert server.uploads[0] == server.uploads[1], "Retry changed the photo or its metadata"

        server.shutdown()
        server.server_close()
        launch()
        wait_for(lambda node: labels(node)[0].startswith("Offline catalogue"), "offline banner")
        click("Search everything")
        shell("input", "text", "unmatched")
        shell("input", "keyevent", "66")
        assert all(labels(node)[0] != ITEM["title"] for node in nodes()), "Search kept an unmatched row"
        click("Clear")
        click("Search everything")
        shell("input", "text", "frog")
        shell("input", "keyevent", "66")
        click(ITEM["title"])
        visible("Offline · Saved entry")
        print("Android smoke checks passed")
    finally:
        server.shutdown()
        server.server_close()


if __name__ == "__main__":
    main()
