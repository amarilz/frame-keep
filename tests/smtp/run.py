"""Exercise both TLS modes and the durable video queue against loopback-only SMTP."""
import argparse
import base64
import contextlib
import email.policy
import json
import os
import plistlib
from pathlib import Path
import secrets
import socketserver
import ssl
import subprocess
import tempfile
import time
import threading
from email.parser import BytesParser

ROOT = Path(__file__).resolve().parents[2]
FRAMEWORK = ROOT / "shared/build/bin/iosSimulatorArm64/debugFramework"
ADDRESS = "note@example.test"


def run(*args, **kwargs):
    return subprocess.run(list(map(str, args)), check=True, **kwargs)


class Session(socketserver.StreamRequestHandler):
    def handle(self):
        self.connection.settimeout(20)
        self.wfile.write(b"220 loopback SMTP\r\n")
        self.expect(b"EHLO ")
        if self.server.starttls:
            self.wfile.write(b"250-localhost\r\n250 STARTTLS\r\n")
            self.expect(b"STARTTLS\r\n")
            self.wfile.write(b"220 Ready\r\n")
            self.connection = self.server.tls.wrap_socket(self.connection, server_side=True)
            self.rfile = self.connection.makefile("rb")
            self.wfile = self.connection.makefile("wb", buffering=0)
            self.expect(b"EHLO ")
        self.wfile.write(b"250-localhost\r\n250 AUTH PLAIN\r\n")
        auth = base64.b64encode(f"\0{ADDRESS}\0{self.server.token}".encode())
        self.expect(b"AUTH PLAIN " + auth + b"\r\n")
        self.wfile.write(b"235 OK\r\n")
        for command in ["MAIL FROM", "RCPT TO"]:
            self.expect(f"{command}:<{ADDRESS}>\r\n".encode())
            self.wfile.write(b"250 OK\r\n")
        self.expect(b"DATA\r\n")
        self.wfile.write(b"354 Proceed\r\n")
        lines = []
        while len(lines) < 1000:
            line = self.rfile.readline(2048)
            if line == b".\r\n":
                break
            if not line:
                raise ValueError("Incomplete message")
            lines.append(line)
        else:
            raise ValueError("Oversized fixture message")
        message = BytesParser(policy=email.policy.default).parsebytes(b"".join(lines))
        part, = message.iter_attachments()
        assert message["From"] == message["To"] == ADDRESS
        identifier = str(message["Message-ID"])
        subject = str(message["Subject"])
        assert subject in [f"[Frame Keep] Clip {i} · 00:00–00:01" for i in [1, 2]]
        self.server.subjects.append(subject)
        size = f"Video size: {(len(self.server.video) + 50) // 100 / 10:.1f} KB"
        body = message.get_body().get_content().splitlines()
        transcript = "Nessun parlato rilevato" if "Clip 1" in subject else "Lezione di città"
        assert body == ["Video clip from Frame Keep.", size, "", transcript], (body, size)
        assert part.get_filename() == f"clip_{identifier[1:].split('@')[0]}.mp4"
        assert part.get_content_type() == "video/mp4"
        assert part.get_payload(decode=True) == self.server.video
        self.server.receipts.append(identifier)
        attempt = self.server.receipts.count(identifier)
        if "Clip 1" in subject:
            if not self.server.starttls and attempt <= 2:
                return  # Drop the connection after receiving the complete message.
            if self.server.starttls and attempt == 1:
                self.wfile.write(b"550 Message refused\r\n")
                return
        self.wfile.write(b"250 Accepted\r\n")

    def expect(self, command):
        line = self.rfile.readline(2048)
        valid = line.startswith(command) if command == b"EHLO " else line == command
        if not valid:
            raise ValueError("Unexpected SMTP command")


@contextlib.contextmanager
def timed_test(name):
    print(name, flush=True)
    start = time.monotonic()
    try:
        yield
    except Exception:
        print(f"\tFAILED ({time.monotonic() - start:.2f} s)", flush=True)
        raise
    print(f"\tPASSED ({time.monotonic() - start:.2f} s)", flush=True)


@contextlib.contextmanager
def receiver(tls, token, video, starttls):
    with socketserver.TCPServer(("127.0.0.1", 0), Session) as server:
        server.starttls, server.tls = starttls, tls
        server.token, server.video, server.receipts, server.subjects = token, video, [], []
        if not starttls:
            server.socket = tls.wrap_socket(server.socket, server_side=True)
        thread = threading.Thread(target=server.serve_forever, daemon=True)
        thread.start()
        try:
            yield server
        finally:
            server.shutdown()
            thread.join()


def run_android(config, root):
    apk, = (ROOT / "shared/build/outputs/apk").rglob("*-androidTest.apk")
    adb = ["adb", "-e"]
    run(*adb, "install", "-r", "-t", apk)
    args = dict(config, root=base64.b64encode(root.read_bytes()).decode())
    with contextlib.ExitStack() as cleanup:
        for mode in ["implicit", "starttls"]:
            port = f"tcp:{config[mode]}"
            run(*adb, "reverse", port, port)
            cleanup.callback(run, *adb, "reverse", "--remove", port)
        extras = [v for k, value in args.items() for v in ("-e", k, str(value))]
        package = "com.amarildo.framekeep.shared.test"
        for method in ["savesSyntheticSetting", "sendsVideoWithBothTlsModes"]:
            with timed_test(f"[Android SMTP] SmtpIntegrationTest.{method}"):
                run(*adb, "shell", "am", "force-stop", package)
                result = run(*adb, "shell", "am", "instrument", "-w", *extras, "-e", "class",
                             f"com.amarildo.framekeep.SmtpIntegrationTest#{method}",
                             f"{package}/androidx.test.runner.AndroidJUnitRunner",
                             capture_output=True, text=True, timeout=120)
                if "OK (1 test)" not in result.stdout:
                    raise RuntimeError(result.stdout)


def run_ios(config, root, work):
    sdk = subprocess.check_output(["xcrun", "--sdk", "iphonesimulator", "--show-sdk-path"], text=True).strip()
    bundle_id = "com.amarildo.framekeep.smtp-probe"
    bundle = work / "SmtpProbe.app"
    bundle.mkdir()
    (bundle / "Info.plist").write_bytes(plistlib.dumps({
        "CFBundleIdentifier": bundle_id, "CFBundleExecutable": "probe", "CFBundlePackageType": "APPL",
        "CFBundleVersion": "1", "CFBundleShortVersionString": "1.0", "MinimumOSVersion": "18.5",
        "CFBundleSupportedPlatforms": ["iPhoneSimulator"],
    }))
    identity = "TESTTEAM01." + bundle_id
    entitlements = work / "probe-entitlements.plist"
    entitlements.write_bytes(plistlib.dumps({"application-identifier": identity,
                                             "keychain-access-groups": [identity]}))
    run("xcrun", "--sdk", "iphonesimulator", "swiftc", "-sdk", sdk, "-target", "arm64-apple-ios18.5-simulator",
        "-F", FRAMEWORK, "-framework", "Shared", "-framework", "Security", "-lc++", "-lsqlite3",
        "-Xlinker", "-sectcreate", "-Xlinker", "__TEXT", "-Xlinker", "__entitlements", "-Xlinker", entitlements,
        ROOT / "iosApp/iosApp/AppleSmtpChannel.swift", ROOT / "iosApp/iosApp/KeychainSettings.swift",
        ROOT / "tests/smtp/main.swift", "-o", bundle / "probe")
    run("codesign", "--force", "--sign", "-", bundle)
    device = subprocess.check_output(["xcrun", "simctl", "create", "Frame Keep SMTP",
                                      "com.apple.CoreSimulator.SimDeviceType.iPhone-17"], text=True).strip()
    try:
        run("xcrun", "simctl", "bootstatus", device, "-b", stdout=subprocess.DEVNULL, timeout=240)
        run("xcrun", "simctl", "keychain", device, "add-root-cert", root)
        run("xcrun", "simctl", "install", device, bundle)
        container = subprocess.check_output(["xcrun", "simctl", "get_app_container",
                                             device, bundle_id, "data"], text=True).strip()
        fixture = Path(container) / "Documents/fixture.json"
        fixture.write_text(json.dumps(config))
        for stage in ["save", "send"]:
            with timed_test(f"[iOS SMTP] SmtpProbe.{stage}"):
                run("xcrun", "simctl", "launch", "--console", device, bundle_id, stage, timeout=90)
                if not (fixture.parent / stage).exists():
                    raise RuntimeError(f"iOS fixture did not complete {stage}")
    finally:
        run("xcrun", "simctl", "delete", device)


def main():
    os.chdir(ROOT)
    options = argparse.ArgumentParser(description=__doc__)
    options.add_argument("--platform", choices=["android", "ios", "both"], default="both")
    options.add_argument("--skip-build", action="store_true", help="Use platform artifacts already built by the integration runner")
    args = options.parse_args()
    platforms = ["android", "ios"] if args.platform == "both" else [args.platform]
    tasks = {"android": ":shared:assembleAndroidDeviceTest", "ios": ":shared:linkDebugFrameworkIosSimulatorArm64"}
    if not args.skip_build:
        run("./gradlew", *(tasks[platform] for platform in platforms))
    with tempfile.TemporaryDirectory(prefix="framekeep-smtp-") as directory:
        work = Path(directory)
        cert, key = work / "cert.pem", work / "key.pem"
        run("openssl", "req", "-x509", "-newkey", "rsa:2048", "-nodes", "-days", "1",
            "-subj", "/CN=localhost", "-addext", "subjectAltName=DNS:localhost",
            "-addext", "extendedKeyUsage=serverAuth", "-keyout", key, "-out", cert,
            stderr=subprocess.DEVNULL)
        tls = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
        tls.load_cert_chain(cert, key)
        run("ffmpeg", "-v", "error", "-f", "lavfi", "-i", "color=size=64x64:duration=1:rate=5",
            "-c:v", "libx264", "-pix_fmt", "yuv420p", work / "clip.mp4")
        video = (work / "clip.mp4").read_bytes()
        token = secrets.token_hex(24)
        with receiver(tls, token, video, False) as implicit, receiver(tls, token, video, True) as starttls:
            config = dict(implicit=implicit.server_address[1], starttls=starttls.server_address[1],
                          token=token, video=base64.b64encode(video).decode())
            for platform in platforms:
                if platform == "android":
                    run_android(config, cert)
                else:
                    run_ios(config, cert, work)
                for mode, server in [("implicit", implicit), ("starttls", starttls)]:
                    count = 3 if mode == "implicit" else 2
                    received = server.receipts[-count - 1:]
                    assert len(set(received[:-1])) == 1 and received[-1] != received[0]
                    assert server.subjects[-count - 1:] == ["[Frame Keep] Clip 1 · 00:00–00:01"] * count + ["[Frame Keep] Clip 2 · 00:00–00:01"]
                    print(f"PASS {platform} {mode}: FIFO delivery, retry policy and identical MP4 attachments", flush=True)


if __name__ == "__main__":
    main()
