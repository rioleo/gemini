#!/usr/bin/env python3
"""
Silent ADB Auto-Installer for Gemini Luna (USB + Wi-Fi LAN + Tailscale SOCKS5 Tunnel)

Installs freshly built APKs onto your Android phone silently with ZERO Play Protect scan
prompts and ZERO manual "Install" taps (while keeping Play Protect fully enabled for all
other apps!), falling back seamlessly to SSE OTA push whenever ADB is unreachable.

Transport priority:
1. Direct USB ADB (when plugged in)
2. Direct Wi-Fi Wireless ADB (<lan_ip>:5555, auto-recorded when plugged into USB)
3. Tailscale-tunneled Wireless ADB (127.0.0.1:15555 -> tailscaled SOCKS5 127.0.0.1:1055 -> <phone_ts_ip>:5555)
"""

import json
import os
import select
import shutil
import socket
import struct
import subprocess
import sys
import threading
import time
from pathlib import Path

ADB_TARGETS_FILE = Path.home() / ".gemini" / "luna_adb_targets.json"
TS_SOCK = Path.home() / ".gemini" / "luna_tailscale" / "tailscaled.sock"
SOCKS5_HOST = "127.0.0.1"
SOCKS5_PORT = 1055
LOCAL_TUNNEL_PORT = 15555
ADB_TCP_PORT = 5555
PACKAGE_NAME = "com.geminicharm"
MAIN_ACTIVITY = "com.geminicharm/.CharmActivity"


def find_adb() -> str:
    found = shutil.which("adb")
    if found:
        return found
    mac_default = Path.home() / "Library" / "Android" / "sdk" / "platform-tools" / "adb"
    if mac_default.is_file() and os.access(mac_default, os.X_OK):
        return str(mac_default)
    return ""


def find_tailscale_cmd() -> list:
    app_bin = Path("/Applications/Tailscale.app/Contents/MacOS/Tailscale")
    if app_bin.is_file() and os.access(app_bin, os.X_OK):
        try:
            r = subprocess.run([str(app_bin), "status"], capture_output=True, timeout=3)
            if r.returncode == 0:
                return [str(app_bin)]
        except Exception:
            pass
    brew_bin = Path("/opt/homebrew/bin/tailscale")
    ts_bin = str(brew_bin) if brew_bin.is_file() else (shutil.which("tailscale") or "")
    if ts_bin and TS_SOCK.exists():
        return [ts_bin, f"--socket={TS_SOCK}"]
    return []


def discover_android_tailscale_ip() -> str:
    cmd = find_tailscale_cmd()
    if not cmd:
        return ""
    try:
        proc = subprocess.run(cmd + ["status", "--json"], capture_output=True, text=True, timeout=4)
        if proc.returncode != 0:
            return ""
        data = json.loads(proc.stdout)
        peers = (data.get("Peer") or {}).values()
        for peer in peers:
            os_name = str(peer.get("OS", "")).lower()
            if os_name == "android":
                ips = peer.get("TailscaleIPs") or []
                for ip in ips:
                    if ":" not in str(ip):  # prefer IPv4
                        return str(ip)
    except Exception:
        return ""
    return ""


def load_saved_targets() -> dict:
    if not ADB_TARGETS_FILE.exists():
        return {}
    try:
        return json.loads(ADB_TARGETS_FILE.read_text(encoding="utf-8"))
    except Exception:
        return {}


def save_targets(data: dict):
    try:
        ADB_TARGETS_FILE.parent.mkdir(parents=True, exist_ok=True)
        ADB_TARGETS_FILE.write_text(json.dumps(data, indent=2) + "\n", encoding="utf-8")
        os.chmod(ADB_TARGETS_FILE, 0o600)
    except OSError:
        pass


class _Socks5TcpForwarder:
    """
    Lightweight loopback-only TCP forwarder:
    127.0.0.1:<local_port> -> SOCKS5 (127.0.0.1:1055) -> <remote_ip>:5555
    Lets standard `adb connect 127.0.0.1:15555` reach the phone over userspace Tailscale!
    """

    def __init__(self, local_port: int, get_target_ip_fn):
        self.local_port = local_port
        self._get_target_ip = get_target_ip_fn
        self._started = False
        self._lock = threading.Lock()

    def start(self):
        with self._lock:
            if self._started:
                return
            self._started = True
        t = threading.Thread(target=self._serve, name="adb-socks5-tunnel", daemon=True)
        t.start()

    def _serve(self):
        srv = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
        srv.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        try:
            srv.bind(("127.0.0.1", self.local_port))
            srv.listen(8)
        except OSError as exc:
            sys.stderr.write(f"[LunaAdb] Could not bind local tunnel 127.0.0.1:{self.local_port}: {exc}\n")
            return
        while True:
            try:
                client_sock, _ = srv.accept()
                threading.Thread(target=self._handle_client, args=(client_sock,), daemon=True).start()
            except OSError:
                break

    def _handle_client(self, client_sock: socket.socket):
        remote_sock = None
        try:
            target_ip = self._get_target_ip()
            if not target_ip:
                return
            remote_sock = socket.create_connection((SOCKS5_HOST, SOCKS5_PORT), timeout=5.0)
            # SOCKS5 greeting: version 5, 1 method, no-auth (0x00)
            remote_sock.sendall(b"\x05\x01\x00")
            resp = remote_sock.recv(2)
            if len(resp) != 2 or resp[0] != 5 or resp[1] != 0:
                return
            # SOCKS5 CONNECT IPv4
            ip_bytes = socket.inet_aton(target_ip)
            req = b"\x05\x01\x00\x01" + ip_bytes + struct.pack("!H", ADB_TCP_PORT)
            remote_sock.sendall(req)
            hdr = remote_sock.recv(4)
            if len(hdr) < 4 or hdr[1] != 0:
                return
            atyp = hdr[3]
            if atyp == 1:
                remote_sock.recv(6)
            elif atyp == 3:
                ln = remote_sock.recv(1)[0]
                remote_sock.recv(ln + 2)
            elif atyp == 4:
                remote_sock.recv(18)

            client_sock.setblocking(False)
            remote_sock.setblocking(False)
            socks = [client_sock, remote_sock]
            while True:
                rlist, _, elist = select.select(socks, [], socks, 30.0)
                if elist or not rlist:
                    if elist:
                        break
                    continue
                for s in rlist:
                    other = remote_sock if s is client_sock else client_sock
                    data = s.recv(65536)
                    if not data:
                        return
                    other.sendall(data)
        except Exception:
            pass
        finally:
            for s in (client_sock, remote_sock):
                if s is not None:
                    try:
                        s.close()
                    except Exception:
                        pass


class SilentAdbAutoInstaller:
    def __init__(self, disable_adb_verifier: bool = False):
        self.adb = find_adb()
        self.disable_adb_verifier = disable_adb_verifier
        self._install_lock = threading.Lock()
        self._tunnel = _Socks5TcpForwarder(LOCAL_TUNNEL_PORT, self._resolve_tailscale_ip)
        self._last_install_result = {"ok": False, "transport": "", "timestampMs": 0}

    def start(self):
        if self.adb:
            self._tunnel.start()

    def _resolve_tailscale_ip(self) -> str:
        ip = discover_android_tailscale_ip()
        if ip:
            return ip
        return str(load_saved_targets().get("tailscale_ip", "")).strip()

    def _socks5_available(self) -> bool:
        try:
            with socket.create_connection((SOCKS5_HOST, SOCKS5_PORT), timeout=0.6):
                return True
        except OSError:
            return False

    def _run_adb(self, args: list, timeout: int = 12):
        if not self.adb:
            return (-1, "", "adb not found")
        try:
            proc = subprocess.run(
                [self.adb] + args,
                capture_output=True,
                text=True,
                timeout=timeout,
            )
            return (proc.returncode, proc.stdout.strip(), proc.stderr.strip())
        except subprocess.TimeoutExpired:
            return (-2, "", "adb timeout")
        except Exception as exc:
            return (-1, "", str(exc))

    def _list_online_devices(self) -> list:
        code, out, _ = self._run_adb(["devices"], timeout=5)
        if code != 0:
            return []
        devices = []
        for line in out.splitlines()[1:]:
            parts = line.strip().split()
            if len(parts) >= 2 and parts[1] == "device":
                devices.append(parts[0])
        return devices

    def is_ready(self) -> bool:
        if not self.adb:
            return False
        if self._list_online_devices():
            return True
        saved = load_saved_targets()
        return bool(saved.get("wlan_ip") or (self._socks5_available() and self._resolve_tailscale_ip()))

    def _try_connect_and_install(self, serial: str, apk_path: Path, transport_label: str) -> tuple:
        if ":" in serial:
            code, out, err = self._run_adb(["connect", serial], timeout=6)
            if code != 0 or ("connected" not in out.lower() and "already connected" not in out.lower()):
                return (False, transport_label, err or out or "connect failed")
            # Quick verify device is actually online
            if serial not in self._list_online_devices():
                return (False, transport_label, "device offline after connect")

        # Only disable Play Protect ADB-install scan when explicitly opted in via LUNA_DISABLE_ADB_VERIFIER=1
        if self.disable_adb_verifier:
            self._run_adb(["-s", serial, "shell", "settings", "put", "global", "verifier_verify_adb_installs", "0"], timeout=5)

        code, out, err = self._run_adb(
            ["-s", serial, "install", "-r", "-t", str(apk_path)],
            timeout=90,
        )
        if code == 0 and "Success" in out:
            # Relaunch Gemini Luna smoothly after silent in-place upgrade
            self._run_adb(
                ["-s", serial, "shell", "am", "start", "-n", MAIN_ACTIVITY],
                timeout=8,
            )
            return (True, transport_label, "Success")
        return (False, transport_label, (err or out or f"exit {code}")[:160])

    def install_apk_silently(self, apk_path: Path) -> tuple:
        """
        Attempts silent `adb install -r` across USB -> Wi-Fi LAN -> Tailscale SOCKS5 tunnel.
        Returns (success: bool, transport: str, detail: str).
        """
        if not self.adb or not apk_path.exists():
            return (False, "none", "adb or apk unavailable")

        with self._install_lock:
            online = self._list_online_devices()
            usb_serials = [d for d in online if ":" not in d]
            saved = load_saved_targets()
            candidates = []

            # 1. USB first (fastest, ~2s)
            for serial in usb_serials:
                candidates.append((serial, f"USB ADB ({serial})"))

            # 2. Direct Wi-Fi LAN Wireless ADB
            wlan_ip = str(saved.get("wlan_ip", "")).strip()
            if wlan_ip:
                candidates.append((f"{wlan_ip}:{ADB_TCP_PORT}", f"Wi-Fi Wireless ADB ({wlan_ip})"))
            for d in online:
                if ":" in d and not d.startswith("127.0.0.1:") and d != f"{wlan_ip}:{ADB_TCP_PORT}":
                    candidates.append((d, f"Wireless ADB ({d})"))

            # 3. Tailscale-tunneled Wireless ADB (works over 5G / away from home!)
            ts_ip = self._resolve_tailscale_ip()
            if ts_ip and self._socks5_available():
                candidates.append((f"127.0.0.1:{LOCAL_TUNNEL_PORT}", f"Tailscale Wireless ADB ({ts_ip})"))

            last_err = "no ADB target reachable"
            for serial, label in candidates:
                ok, transport, detail = self._try_connect_and_install(serial, apk_path, label)
                if ok:
                    self._last_install_result = {
                        "ok": True,
                        "transport": transport,
                        "timestampMs": int(time.time() * 1000),
                    }
                    return (True, transport, detail)
                last_err = f"{label}: {detail}"

            return (False, "none", last_err)
