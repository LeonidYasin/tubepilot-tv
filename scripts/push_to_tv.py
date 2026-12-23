#!/usr/bin/env python3
"""
Discover TubePilot TV on the local Wi-Fi/LAN and optionally push an APK update.

Discovery order:
1. Active UDP 8779 probe (`TUBEPILOT_DISCOVER`) to 255.255.255.255 & 224.0.0.168
   + passive multicast listener window.
2. Fast concurrent /24 subnet HTTP fallback scan on `:8778/api/v1/health`.

Usage:
  python3 scripts/push_to_tv.py --discover
  python3 scripts/push_to_tv.py --apk app/build/outputs/apk/debug/tubepilot-tv-v0.6.0-debug.apk --token <TOKEN>
  python3 scripts/push_to_tv.py --host 192.168.1.42 --apk app/build/outputs/apk/debug/tubepilot-tv-v0.6.0-debug.apk --token <TOKEN>
"""

from __future__ import annotations

import argparse
import concurrent.futures
import hashlib
import ipaddress
import json
import os
import socket
import struct
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
from pathlib import Path
from typing import Dict, List, Optional

DISCOVERY_PORT = 8779
MULTICAST_GROUP = "224.0.0.168"
DISCOVER_PROBE = b"TUBEPILOT_DISCOVER"
DEFAULT_HTTP_PORT = 8778


def get_local_lan_ips() -> List[str]:
    ips: List[str] = []
    try:
        s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        try:
            s.connect(("192.0.2.1", 80))
            ip = s.getsockname()[0]
            if ip and not ip.startswith("127."):
                ips.append(ip)
        finally:
            s.close()
    except OSError:
        pass
    return ips


def udp_discover(timeout: float = 2.6) -> List[Dict]:
    found: Dict[str, Dict] = {}
    sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM, socket.IPPROTO_UDP)
    try:
        sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        sock.setsockopt(socket.SOL_SOCKET, socket.SO_BROADCAST, 1)
        sock.settimeout(0.35)
        try:
            sock.bind(("", DISCOVERY_PORT))
            mreq = struct.pack("4s4s", socket.inet_aton(MULTICAST_GROUP), socket.inet_aton("0.0.0.0"))
            sock.setsockopt(socket.IPPROTO_IP, socket.IP_ADD_MEMBERSHIP, mreq)
        except OSError:
            pass

        for target in ("255.255.255.255", MULTICAST_GROUP):
            try:
                sock.sendto(DISCOVER_PROBE, (target, DISCOVERY_PORT))
            except OSError:
                pass

        deadline = time.monotonic() + timeout
        while time.monotonic() < deadline:
            try:
                data, addr = sock.recvfrom(4096)
            except socket.timeout:
                continue
            except OSError:
                break
            if data == DISCOVER_PROBE:
                continue
            try:
                obj = json.loads(data.decode("utf-8", errors="replace"))
            except json.JSONDecodeError:
                continue
            if obj.get("service") == "tubepilot-tv":
                ip = obj.get("ip") or addr[0]
                obj.setdefault("ip", ip)
                obj["via"] = f"udp:{addr[0]}"
                found[f"{ip}:{obj.get('port', DEFAULT_HTTP_PORT)}"] = obj
    finally:
        sock.close()
    return list(found.values())


def probe_http_health(ip: str, port: int = DEFAULT_HTTP_PORT, timeout: float = 0.65) -> Optional[Dict]:
    url = f"http://{ip}:{port}/api/v1/health"
    req = urllib.request.Request(url, method="GET")
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            if resp.status == 200:
                data = json.loads(resp.read().decode("utf-8", errors="replace"))
                if data.get("service") == "tubepilot-tv" or data.get("app") == "TubePilot TV":
                    data["ip"] = ip
                    data["port"] = port
                    data["via"] = "http_scan"
                    return data
    except Exception:
        return None
    return None


def scan_subnet(port: int = DEFAULT_HTTP_PORT) -> List[Dict]:
    local_ips = get_local_lan_ips()
    if not local_ips:
        return []
    candidates: List[str] = []
    for lip in local_ips:
        try:
            net = ipaddress.IPv4Network(f"{lip}/24", strict=False)
            candidates.extend(str(h) for h in net.hosts() if str(h) != lip)
        except ValueError:
            pass
    results: List[Dict] = []
    with concurrent.futures.ThreadPoolExecutor(max_workers=48) as pool:
        futs = [pool.submit(probe_http_health, ip, port) for ip in candidates]
        for f in concurrent.futures.as_completed(futs):
            res = f.result()
            if res:
                results.append(res)
    return results


def discover_devices(port: int = DEFAULT_HTTP_PORT) -> List[Dict]:
    devices = udp_discover()
    if not devices:
        devices = scan_subnet(port=port)
    return devices


def push_apk(host: str, port: int, apk_path: Path, token: str, install: bool = True) -> Dict:
    data = apk_path.read_bytes()
    sha256_hex = hashlib.sha256(data).hexdigest()
    params = urllib.parse.urlencode(
        {
            "file_name": apk_path.name,
            "sha256": sha256_hex,
            "install": "true" if install else "false",
        }
    )
    url = f"http://{host}:{port}/api/v1/update/apk?{params}"
    headers = {
        "Content-Type": "application/vnd.android.package-archive",
        "Content-Length": str(len(data)),
    }
    if token:
        headers["Authorization"] = f"Bearer {token.strip()}"

    req = urllib.request.Request(url, data=data, headers=headers, method="POST")
    try:
        with urllib.request.urlopen(req, timeout=60) as resp:
            return json.loads(resp.read().decode("utf-8", errors="replace"))
    except urllib.error.HTTPError as exc:
        body = exc.read().decode("utf-8", errors="replace")
        raise RuntimeError(f"HTTP {exc.code}: {body}") from exc


def fetch_update_status(host: str, port: int, token: str) -> Dict:
    headers = {}
    if token:
        headers["Authorization"] = f"Bearer {token.strip()}"
    url = f"http://{host}:{port}/api/v1/update/status"
    req = urllib.request.Request(url, headers=headers, method="GET")
    try:
        with urllib.request.urlopen(req, timeout=10) as resp:
            return json.loads(resp.read().decode("utf-8", errors="replace"))
    except urllib.error.HTTPError as exc:
        body = exc.read().decode("utf-8", errors="replace")
        raise RuntimeError(f"HTTP {exc.code}: {body}") from exc


def main() -> int:
    parser = argparse.ArgumentParser(description="TubePilot TV LAN discovery & Wi-Fi APK updater")
    parser.add_argument("--discover", action="store_true", help="Discover TV boxes on LAN and exit")
    parser.add_argument("--status", action="store_true", help="Query exact last/pending update status from device")
    parser.add_argument("--host", default="", help="Target TV/device IP (optional; auto-discovers if omitted)")
    parser.add_argument("--port", type=int, default=DEFAULT_HTTP_PORT, help="HTTP port (default: 8778)")
    parser.add_argument("--apk", default="", help="Path to APK file to push")
    parser.add_argument("--token", default=os.environ.get("TUBEPILOT_TOKEN", ""), help="Bearer token from Settings (:8778)")
    parser.add_argument("--no-install", action="store_true", help="Verify & stage APK without launching installer")
    args = parser.parse_args()

    if args.discover or (not args.apk and not args.status):
        devs = discover_devices(port=args.port)
        print(json.dumps({"ok": True, "devices": devs}, ensure_ascii=False, indent=2))
        if not args.apk and not args.status:
            return 0 if devs else 1

    target_host = args.host.strip()
    target_port = args.port
    if not target_host:
        devs = discover_devices(port=args.port)
        if not devs:
            print("No TubePilot TV devices discovered on LAN.", file=sys.stderr)
            return 1
        target = devs[0]
        target_host = target.get("ip", "")
        target_port = int(target.get("port", args.port))
        print(f"Auto-selected {target.get('deviceModel', 'TV')} at {target_host}:{target_port} (v{target.get('versionName')})")

    if args.status and not args.apk:
        st = fetch_update_status(target_host, target_port, args.token)
        print(json.dumps(st, ensure_ascii=False, indent=2))
        return 0

    apk_path = Path(args.apk)
    if not apk_path.is_file():
        print(f"APK not found: {apk_path}", file=sys.stderr)
        return 2

    result = push_apk(target_host, target_port, apk_path, args.token, install=not args.no_install)
    print(json.dumps(result, ensure_ascii=False, indent=2))
    status = result.get("status", "")
    reason = result.get("reason", "")
    msg = result.get("message", "")
    if status or msg:
        print(f"[OTA] status={status} reason={reason} launched={result.get('installerLaunched')} notifPosted={result.get('notificationPosted')} :: {msg}", file=sys.stderr)
    return 0 if (result.get("ok") or result.get("verified")) else 1


if __name__ == "__main__":
    raise SystemExit(main())
