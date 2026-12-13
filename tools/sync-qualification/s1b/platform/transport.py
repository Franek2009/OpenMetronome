#!/usr/bin/env python3
"""Run selected Android-provider and direct-channel checks on named private AVDs."""
import argparse
from concurrent.futures import ThreadPoolExecutor
from contextlib import contextmanager
import ipaddress
import os
from pathlib import Path
import re
import secrets
import subprocess as sp
import time

if not __debug__:
    raise SystemExit("Keep the isolated-emulator guards enabled")

PKG = "org.openmetronome.s1b"
PORTS = {5680: 35, 5682: 36, 5684: 37, 5686: 26, 5688: 37, 5690: 35, 5692: 35}
parser = argparse.ArgumentParser()
parser.add_argument("apk", type=Path)
parser.add_argument("out", type=Path)
parser.add_argument("mode", choices=["provider", "direct", "pin", "candidate"])
parser.add_argument("--port", type=int, choices=PORTS, default=5680)
parser.add_argument("--peer", type=int, choices=[5682, 5688, 5690, 5692], default=5682)
parser.add_argument("--candidate", type=int, choices=[5682, 5688, 5690, 5692])
parser.add_argument("--lab-apk", type=Path)
args = parser.parse_args()
args.out.mkdir(parents=True, exist_ok=True)
assert [line.split()[1] for line in sp.check_output(["ip", "-o", "link", "show"], text=True).splitlines()] == ["lo:"]
assert not sp.check_output(["ip", "route", "show", "default"], text=True)
ADB = Path(os.environ["S1_TOOLS_ROOT"]) / "android-sdk/platform-tools/adb"
os.environ["ADB_SERVER_SOCKET"] = "tcp:127.0.0.1:5089"


def adb(port, *command, timeout=32, check=True):
    return sp.run([ADB, "-s", f"emulator-{port}", *command], text=True,
                  capture_output=True, timeout=timeout, check=check).stdout.strip()


def verify(port):
    name = adb(port, "emu", "avd", "name").splitlines()[0]
    assert name == f"OpenMetronomeS1LabApi{PORTS[port]}Port{port}", name
    assert adb(port, "shell", "getprop", "ro.build.version.sdk") == str(PORTS[port])
    assert adb(port, "shell", "getprop", "ro.kernel.qemu") == "1"
    assert adb(port, "shell", "getprop", "sys.boot_completed") == "1"


def install(port):
    verify(port)
    adb(port, "install", "-r", str(args.apk.resolve()))
    if PORTS[port] == 37:
        adb(port, "shell", "pm", "grant", PKG, "android.permission.ACCESS_LOCAL_NETWORK")


def action(port, label, cmd, **opts):
    values = {"action": cmd, **opts}
    flat = [part for key, value in values.items() for part in ("-e", key, value)]
    result = adb(port, "shell", "am", "instrument", "-w", "-r", *flat, f"{PKG}/s1a.Runner", check=False)
    (args.out / f"{label}-{port}.log").write_text(result + "\n")
    return result


def success(result):
    assert "result=PASS" in result and "INSTRUMENTATION_CODE: -1" in result, result


def provider(port):
    install(port)
    success(action(port, "deadline", "reviewDeadlines"))
    result = action(port, "corruption", "reviewCorruption", tls="TLSv1.2")
    success(result)
    assert "positive_record=1 damaged_record=REJECTED damaged_ACK=0" in result
    for tls in ("TLSv1.2", "TLSv1.3"):
        if tls.endswith("1.3") and PORTS[port] < 29:
            continue
        result = action(port, "cache-" + tls, "reviewCachedTls", tls=tls)
        success(result)
        print(f"API {PORTS[port]} {tls} {re.search('cached_resume=.*', result)[0]}", flush=True)
    success(action(port, "budget-reset", "reset"))
    result = action(port, "budget-cold", "reviewBudget")
    success(result)
    assert "admitted=5 durable_invite=5 durable_global=5" in result
    adb(port, "shell", "am", "force-stop", PKG)
    result = action(port, "budget-restart", "reviewBudget", expected="0")
    success(result)
    assert "admitted=0 durable_invite=5 durable_global=5" in result
    print(f"API {PORTS[port]} deadline/frame and durable PAKE budget PASS", flush=True)


def address(port):
    address = re.search(r" inet (10\.0\.2\.\d+)/24 ",
                        adb(port, "shell", "ip", "-4", "-o", "address", "show", "dev", "wlan0"))
    assert address, f"wlan0 is outside the qualified LAN at {port}"
    return str(ipaddress.IPv4Address(address[1]))


def state(port, label):
    result = action(port, label, "status")
    success(result)
    return re.search(r"state=(\w+)", result)[1], int(re.search(r"accepted=(\d+)", result)[1])


def until(test):
    deadline = time.monotonic() + 10
    while time.monotonic() < deadline:
        value = test()
        if value:
            return value
        time.sleep(0.15)
    raise RuntimeError("wait for a synthetic Android checkpoint expired")


@contextmanager
def temporary_pin(port):
    verify(port)
    adb(port, "shell", "locksettings", "verify")
    pin = str(secrets.randbelow(900000) + 100000)
    key = "lock_screen_lock_after_timeout"
    prior = adb(port, "shell", "settings", "get", "secure", key)
    assert "Pin set" in adb(port, "shell", "locksettings", "set-pin", pin)
    try:
        adb(port, "shell", "settings", "put", "secure", key, "0")
        yield
    finally:
        if prior == "null":
            adb(port, "shell", "settings", "delete", "secure", key)
        else:
            assert prior.isdigit()
            adb(port, "shell", "settings", "put", "secure", key, prior)
        adb(port, "shell", "input", "keyevent", "KEYCODE_WAKEUP")
        assert "Lock credential cleared" in adb(port, "shell", "locksettings", "clear", "--old", pin)
        adb(port, "shell", "wm", "dismiss-keyguard")


def direct():
    a, b = 5680, args.peer
    for port in (a, b):
        install(port)
        if args.mode == "direct":
            success(action(port, "recovery-reset", "reset"))
        else:
            assert state(port, "pin-active-control")[0] == "ACTIVE"
            if port == a:
                evidence = (args.out / f"pin-active-control-{port}.log").read_text()
                assert "safety=STOPPED" in evidence, "use a fresh authorized test fixture for PIN"
    host_ip, peer_ip = address(a), address(b)
    assert host_ip != peer_ip

    def host(label, cmd, **opts):
        return action(a, label, cmd, host="yes", bind=host_ip, tls="TLSv1.3", **opts)

    def peer(label, cmd, **opts):
        return action(b, label, cmd, host="no", remote=host_ip, tls="TLSv1.3", **opts)

    def run_pair(label, cmd, b_opts=None):
        with ThreadPoolExecutor(2) as pool:
            left = pool.submit(host, label, cmd)
            time.sleep(.35)
            right = pool.submit(peer, label, cmd, **(b_opts or {}))
            return left.result(), right.result()

    if args.mode == "direct":
        run_pair("incomplete", "pair", {"lostLast":"yes"})
        for port in (a,b):
            adb(port, "shell", "am", "force-stop", PKG)
        assert state(a,"incomplete-reopened") == ("ACTIVE", 0)
        assert state(b,"incomplete-reopened") == ("PREPARED", 0)
        failed = run_pair("incomplete-closed", "sync")
        assert all("REJECTED" in result and "synthetic_record=" not in result for result in failed)
        for result in run_pair("explicit-repair", "pair"):
            success(result)
        for result in run_pair("explicit-repair-data", "sync"):
            success(result)
            assert "synthetic_record=42" in result and "pin_checks=1" in result
        print("Explicit re-pair after asymmetric persistence and process restart PASS", flush=True)

    def pid(port):
        return adb(port, "shell", "pidof", PKG, check=False)

    def trace(port, process):
        return adb(port, "logcat", "-d", "--pid", process, "-s", "S1bGate:I")

    with temporary_pin(a):
        with ThreadPoolExecutor(2) as pool:
            left = pool.submit(host,"pin-lock","live")
            hp = until(lambda: pid(a))
            until(lambda: "listen" in trace(a,hp))
            right = pool.submit(peer,"pin-lock","live")
            cp = until(lambda: pid(b))
            until(lambda: "received_ack 1" in trace(b,cp))
            adb(a, "shell", "input", "keyevent", "KEYCODE_SLEEP")
            results = (left.result(),right.result())
            adb(a, "shell", "input", "keyevent", "KEYCODE_WAKEUP")
            lock = adb(a,"shell","dumpsys","trust")
            relevant = "\n".join(line for line in lock.splitlines() if
                                 "deviceLocked" in line or "Device locked" in line)
            (args.out / "pin-lock-state.txt").write_text(relevant+"\n")
            assert re.search(r"deviceLocked=(?:true|1)\b|Device locked: true", relevant, re.I), relevant
        a_log,b_log = trace(a,hp), trace(b,cp)
        (args.out / "pin-lock-host-trace.log").write_text(a_log+"\n")
        (args.out / "pin-lock-peer-trace.log").write_text(b_log+"\n")
        closed = re.search(r"gate_closed (screen-off|background)",a_log)
        assert closed and "ack_admitted" not in a_log[closed.end():], a_log
        assert all("REJECTED" in result and "test did not close" not in result for result in results)
        maximum = max(map(int,re.findall(r"received_ack (\d+)", b_log)))
        status, persisted = state(a,"pin-lock-persisted")
        assert status == "ACTIVE" and maximum <= persisted <= maximum + 1
    print("Verified PIN lock closed active direct mTLS and stopped ACK and writes PASS", flush=True)


def candidate():
    a, b, foreign = 5680, args.peer, args.candidate
    assert foreign and foreign != b and args.lab_apk
    for port in (a,b,foreign):
        install(port)
    assert state(a,"candidate-control-host")[0] == state(b,"candidate-control-peer")[0] == "ACTIVE"
    for port in (b,foreign):
        adb(port, "install", "-r", str(args.lab_apk.resolve()))
        if PORTS[port] == 37:
            adb(port, "shell", "pm", "grant", "org.openmetronome.s1blab", "android.permission.ACCESS_LOCAL_NETWORK")
    endpoint = address(foreign)
    assert endpoint not in (address(a),address(b))
    fixture = "lab-candidate-" + secrets.token_hex(4)

    def discovery(port, mode):
        result = adb(port, "shell", "am", "instrument", "-w", "-r", "-e", "mode", mode,
                     "-e", "candidate", "yes", "-e", "fixture", fixture, "-e", "address", endpoint,
                     "org.openmetronome.s1blab/lab.LanProbe", check=False)
        (args.out / f"candidate-{mode}-{port}.log").write_text(result+"\n")
        return result

    with ThreadPoolExecutor(3) as pool:
        ad = pool.submit(discovery,foreign,"announce")
        time.sleep(.8)
        found = discovery(b,"discover")
        assert "result=nsd-resolved" in found and "INSTRUMENTATION_CODE: -1" in found
        assert "result=nsd-registered" in ad.result()
        listener = pool.submit(action,foreign,"candidate-tls-host","reviewUnknownCandidate",
                               host="yes", bind=endpoint, tls="TLSv1.3", alias="s1b-unpaired-test-candidate")
        def candidate_process():
            process = adb(foreign,"shell","pidof",PKG,check=False)
            if process and "listen 43523" in adb(foreign,"logcat","-d","--pid",process,"-s","S1bGate:I"):
                return process
        until(candidate_process)
        result = action(b,"candidate-tls-peer","sync",host="no",remote=endpoint,tls="TLSv1.3")
        assert "REJECTED" in result and "SPKI rejected" in result and "synthetic_record=" not in result, result
        served = listener.result()
        assert "synthetic_record=" not in served and "unexpected" not in served, served
    assert state(b,"candidate-peer-still-active")[0] == "ACTIVE"
    print("Synthetic DNS-SD candidate resolved, unpinned TLS identity rejected PASS", flush=True)


if args.mode == "provider":
    provider(args.port)
elif args.mode in ("direct", "pin"):
    direct()
else:
    candidate()
