#!/usr/bin/env python3
"""Qualify direct synthetic TCP and DNS-SD on the private AVD network."""
import argparse
import ipaddress
import os
from pathlib import Path
import re
import subprocess as sp
import time
from contextlib import contextmanager

if not __debug__:
    raise SystemExit("Keep the isolated-emulator guards enabled")

PKG = "org.openmetronome.s1blab"
MAP = {5680: 35, 5682: 36, 5684: 37, 5686: 26, 5688: 37, 5690: 35}
APPR = "android.permission.ACCESS_LOCAL_NETWORK"
NEAR = "android.permission.NEARBY_WIFI_DEVICES"
parser = argparse.ArgumentParser()
parser.add_argument("apk", type=Path)
parser.add_argument("out", type=Path)
parser.add_argument("mode", choices=["topology", "permissions36", "resume36", "permissions37", "api26"])
parser.add_argument("--api37-port", type=int, choices=[5684, 5688], default=5684)
parser.add_argument("--third-port", type=int, choices=[5684, 5688, 5690], default=5684)
parser.add_argument("--reuse-installed", action="store_true")
args = parser.parse_args()
args.out.mkdir(parents=True, exist_ok=True)
assert [line.split()[1] for line in sp.check_output(["ip", "-o", "link", "show"], text=True).splitlines()] == ["lo:"]
assert not sp.check_output(["ip", "route", "show", "default"], text=True)
ADB = Path(os.environ["S1_TOOLS_ROOT"]) / "android-sdk/platform-tools/adb"
os.environ["ADB_SERVER_SOCKET"] = "tcp:127.0.0.1:5089"


def adb(port, *command, timeout=20):
    return sp.check_output([ADB, "-s", f"emulator-{port}", *command], text=True,
                           stderr=sp.STDOUT, timeout=timeout).strip()


def owned(port):
    name = adb(port, "emu", "avd", "name").splitlines()[0]
    assert name == f"OpenMetronomeS1LabApi{MAP[port]}Port{port}", name
    assert adb(port, "shell", "getprop", "ro.build.version.sdk") == str(MAP[port])
    assert adb(port, "shell", "getprop", "ro.kernel.qemu") == "1"
    assert adb(port, "shell", "getprop", "sys.boot_completed") == "1"


def wifi(port):
    raw = adb(port, "shell", "ip", "-4", "-o", "address", "show", "dev", "wlan0")
    status = adb(port, "shell", "ip", "-br", "address", "show", "dev", "wlan0")
    (args.out / f"wifi-{port}.txt").write_text(status + "\n" + raw + "\n")
    match = re.search(r" inet (\d+\.\d+\.\d+\.\d+/\d+) ", raw)
    return ipaddress.IPv4Interface(match.group(1)) if match else None


@contextmanager
def process(port, mode, label, fixture, address=None, blocked=False):
    command = [ADB, "-s", f"emulator-{port}", "shell", "am", "instrument", "-w", "-r",
               "-e", "mode", mode, "-e", "fixture", fixture]
    if address is not None:
        command += ["-e", "address", str(address)]
    if blocked:
        command += ["-e", "expect", "blocked"]
    command += [f"{PKG}/lab.LanProbe"]
    path = args.out / f"{label}.log"
    with path.open("w") as log:
        proc = sp.Popen(command, stdout=log, stderr=sp.STDOUT)
        try:
            yield proc, path
        finally:
            if proc.poll() is None:
                proc.terminate()
                proc.wait(timeout=5)


def ready(proc, path):
    stop = time.monotonic() + 10
    while time.monotonic() < stop:
        if "lab=READY" in path.read_text():
            return
        if proc.poll() is not None:
            break
        time.sleep(0.1)
    raise RuntimeError(f"No listener readiness in {path.name}")


def expect(proc, path, value):
    assert proc.wait(timeout=14) == 0
    log = path.read_text()
    assert "INSTRUMENTATION_CODE: -1" in log and "result=" + value in log, log


def tcp(host, peer, destination, label, blocked=False):
    fixture = "lab-" + label
    with process(host, "listen", label + "-host", fixture, destination, blocked) as (server, server_log):
        ready(server, server_log)
        with process(peer, "connect", label + "-peer", fixture, destination, blocked) as (client, client_log):
            expect(client, client_log, "tcp-blocked-" if blocked else "tcp-exchanged")
        expect(server, server_log, "tcp-no-inbound" if blocked else "tcp-exchanged")
    print(f"{label} PASS", flush=True)


def nsd(host, peers, destination, label, blocked=False):
    fixture = "lab-" + label
    with process(host, "announce", label + "-host", fixture) as (server, server_log):
        ready(server, server_log)
        from contextlib import ExitStack
        with ExitStack() as stack:
            active = [stack.enter_context(process(peer, "discover", f"{label}-{peer}", fixture, destination, blocked))
                      for peer in peers]
            for client, client_log in active:
                expect(client, client_log, "nsd-blocked-" if blocked else "nsd-resolved")
        expect(server, server_log, "nsd-registered")
    print(f"{label} PASS", flush=True)


def installed(ports):
    for port in ports:
        owned(port)
        if args.reuse_installed:
            assert adb(port,"shell","pm","path",PKG).startswith("package:")
        else:
            adb(port, "install", "-r", str(args.apk.resolve()))
    for port in ports:
        if MAP[port] == 37:
            adb(port, "shell", "pm", "grant", PKG, APPR)


def permissions37():
    a, c = 5680, args.api37_port
    installed((a,c))
    ips = {port: wifi(port) for port in (a,c)}
    assert all(ips.values())
    tcp(a, c, ips[a].ip, "api37-connected-control")
    adb(c, "shell", "pm", "revoke", PKG, APPR)
    tcp(a, c, ips[a].ip, "api37-out-denied", blocked=True)
    tcp(c, a, ips[c].ip, "api37-in-denied", blocked=True)
    nsd(a, [c], ips[a].ip, "api37-nsd-denied", blocked=True)
    adb(c, "shell", "pm", "grant", PKG, APPR)
    tcp(a, c, ips[a].ip, "api37-out-restored")
    tcp(c, a, ips[c].ip, "api37-in-restored")
    nsd(a, [c], ips[a].ip, "api37-nsd-restored")

def permissions36():
    a, b = 5680, 5682
    for port in (a,b):
        owned(port)
    ips = {port: wifi(port) for port in (a,b)}
    assert all(ips.values())
    tcp(a, b, ips[a].ip, "api36-before-opt-in")
    adb(b, "shell", "am", "compat", "enable", "RESTRICT_LOCAL_NETWORK", PKG)
    adb(b, "reboot")
    check36(a, b, ips[a].ip)


def check36(a, b, peer):
    end = time.monotonic() + 95
    while True:
        try:
            owned(b)
            post = wifi(b)
            if post:
                break
        except (sp.CalledProcessError, sp.TimeoutExpired, AssertionError, IndexError):
            pass
        if time.monotonic() > end:
            raise RuntimeError("API 36 Wi-Fi failed to recover after the compat reboot")
        time.sleep(2)

    (args.out / "api36-compat.txt").write_text(
        "\n".join(line for line in adb(b, "shell", "dumpsys", "platform_compat").splitlines()
                  if "RESTRICT_LOCAL_NETWORK" in line) + "\n")
    assert re.search(r"org\.openmetronome\.s1blab=true",
                     (args.out / "api36-compat.txt").read_text())
    tcp(a, b, peer, "api36-out-denied", blocked=True)
    tcp(b, a, post.ip, "api36-in-denied", blocked=True)
    # Framework-side NSD should remain permitted with Android 16 opt-in.
    nsd(a, [b], peer, "api36-nsd-with-opt-in")
    adb(b, "shell", "pm", "grant", PKG, NEAR)
    tcp(a, b, peer, "api36-out-restored")
    tcp(b, a, post.ip, "api36-in-restored")


if args.mode == "topology":
    ports = (5680, 5682, args.third_port)
    installed(ports)
    interfaces = {port: wifi(port) for port in ports}
    assert all(interfaces.values()), interfaces
    assert len({i.ip for i in interfaces.values()}) == 3, interfaces
    assert len({i.network for i in interfaces.values()}) == 1, interfaces
    for host in ports:
        peers = [p for p in ports if p != host]
        for peer in peers:
            tcp(host, peer, interfaces[host].ip, f"tcp-{host}-{peer}")
        nsd(host, peers, interfaces[host].ip, f"nsd-{host}")
elif args.mode == "permissions36":
    permissions36()
elif args.mode == "resume36":
    owned(5680)
    owned(5682)
    configuration = adb(5682, "shell", "cmd", "wifi", "list-scan-results")
    assert any(line.split()[:1] == ["02:15:b2:00:00:01"] and "AndroidWifi" in line.split()
               for line in configuration.splitlines())
    adb(5682, "shell", "cmd", "wifi", "connect-network", "AndroidWifi", "open")
    peer = wifi(5680)
    assert peer
    check36(5680, 5682, peer.ip)
elif args.mode == "permissions37":
    permissions37()
else:
    a, b = 5680, 5686
    installed((a, b))
    forward, reverse = wifi(a), wifi(b)
    assert forward and reverse, (forward, reverse)
    if forward.network != reverse.network:
        (args.out / "api26-boundary.txt").write_text(
            f"API 35 {forward}; API 26 {reverse}\n" +
            adb(b, "shell", "ip", "route", "get", str(forward.ip)) + "\n")
        raise SystemExit("BLOCKED: API 26 Wi-Fi is not attached to the shared LAN")
    tcp(a, b, forward.ip, "api26-out")
    tcp(b, a, reverse.ip, "api26-in")
    nsd(a, [b], forward.ip, "api26-discovers")
    nsd(b, [a], reverse.ip, "api26-announces")
