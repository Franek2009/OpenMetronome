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
parser.add_argument("mode", choices=["provider", "direct", "pin", "candidate", "dev-chain", "dev-owner", "dev-live"])
parser.add_argument("--port", type=int, choices=PORTS, default=5680)
parser.add_argument("--peer", type=int, choices=[5682, 5688, 5690, 5692], default=5682)
parser.add_argument("--candidate", type=int, choices=[5682, 5688, 5690, 5692])
parser.add_argument("--lab-apk", type=Path)
parser.add_argument("--cut", choices=["network", "permission"], help="rerun one active-channel case in dev-live")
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


def rejected(result):
    assert "result=REJECTED" in result and "synthetic_record=" not in result, result


def trace(port, process):
    return adb(port, "logcat", "-d", "--pid", process, "-s", "S1bGate:I")


def listening(port, checkpoint):
    def ready():
        process = adb(port, "shell", "pidof", PKG, check=False)
        return process if process and checkpoint in trace(port, process) else None
    return until(ready)


def pair_devices(host, peer, label, peer_options=None, host_options=None):
    with ThreadPoolExecutor(2) as pool:
        a = pool.submit(action, host, label, "pair", host="yes", bind=address(host), **(host_options or {}))
        b = pool.submit(action, peer, label, "pair", host="no", remote=address(host), **(peer_options or {}))
        return a.result(), b.result()


def dev_owner():
    a, _, b = 5680, 5682, 5690
    for port in (a, b):
        install(port)
        success(action(port, "owner-reset", "reset"))
    success(action(a, "expiry-live", "reviewExpiry"))
    assert "prepared_timer_removed" in (args.out / f"expiry-live-{a}.log").read_text()
    incomplete = pair_devices(a, b, "expiry-prepared", {"lostLast":"yes", "reviewShortPrepared":"yes"})
    assert "ACTIVE" in incomplete[0] and "PREPARED" in incomplete[1] and "ACTIVE" not in incomplete[1]
    adb(b, "shell", "am", "force-stop", PKG)
    time.sleep(2.6)
    result = action(b, "expiry-restart", "status")
    success(result)
    assert "expired_prepared_removed" in result and "state=none" in result
    assert state(a, "expiry-other-side")[0] == "ACTIVE"
    for port in (a, b):
        success(action(port, "budget-reset", "reset"))
        result = action(port, "owner", "reviewOwner")
        success(result)
        assert "second_owner_rejected" in result
        result = action(port, "budget-cold", "reviewBudget")
        success(result)
        assert "admitted=5 durable_invite=5 durable_global=5" in result
        adb(port, "shell", "am", "force-stop", PKG)
        result = action(port, "budget-restart", "reviewBudget", expected="0")
        success(result)
        assert "admitted=0 durable_invite=5 durable_global=5" in result
    print("Automatic live and restart expiry; exclusive owner and persisted PAKE budget PASS", flush=True)


def dev_live():
    a, b, fixture = 5680, 5682, 5690
    near = "android.permission.NEARBY_WIFI_DEVICES"
    for port in (a, b, fixture):
        install(port)
        success(action(port, "live-reset", "reset"))
    compat = "\n".join(line for line in adb(b,"shell","dumpsys","platform_compat").splitlines()
                       if "RESTRICT_LOCAL_NETWORK" in line)
    (args.out / "api36-compat.txt").write_text(compat+"\n")
    assert re.search(r"org\.openmetronome\.s1b=true", compat), compat
    adb(b, "shell", "pm", "grant", PKG, near)
    if not args.cut:
        for result in pair_devices(a, b, "live-pair"):
            success(result)
        options = dict(host="no", remote=address(a), tls="TLSv1.3")
        with ThreadPoolExecutor(3) as pool:
            host = pool.submit(action, a, "capacity-host", "live", host="yes", bind=address(a))
            hp = listening(a, "listen 43523")
            idle = pool.submit(action, fixture, "capacity-idle", "reviewHoldFixture", remote=address(a))
            until(lambda: "handshake_tcp_admitted" in trace(a,hp))
            second = pool.submit(action, b, "capacity-second", "sync", **options)
            rejected(host.result())
            idle_result = idle.result()
            # A forced TCP close may be EOF or a reset. The fixture records either as closure.
            success(idle_result)
            assert "idle_tcp_closed" in idle_result
            denied = second.result()
            rejected(denied)
        proof = trace(a,hp)
        (args.out / "capacity-trace.log").write_text(proof+"\n")
        assert proof.count("handshake_tcp_admitted") == 1 and "data_ready" not in proof
        assert state(a,"capacity-persisted") == ("ACTIVE",0)
        print("One pending TLS handshake; second connection admitted zero records PASS", flush=True)

    def cut(label, host, peer, close_environment, host_opts=None, peer_opts=None):
        # A previous fail-closed run keeps ARMED. Each case creates a new synthetic relationship.
        for port in (host, peer):
            success(action(port,label+"-fixture-reset","reset"))
        for result in pair_devices(host, peer, label+"-pair"):
            success(result)
        host_ip = address(host)
        try:
            with ThreadPoolExecutor(2) as pool:
                left = pool.submit(action,host,label,"live",host="yes",bind=host_ip,**(host_opts or {}))
                hp = listening(host, "listen 43523")
                right = pool.submit(action,peer,label,"live",host="no",remote=host_ip,**(peer_opts or {}))
                cp = listening(peer, "received_ack 1")
                close_environment()
                if label == "network-loss":
                    def wifi_disabled():
                        network = adb(host,"shell","cmd","wifi","status")
                        return network if "Wifi is disabled" in network else None
                    (args.out / "wifi-disabled.txt").write_text(until(wifi_disabled)+"\n")
                results = left.result(), right.result()
        finally:
            if label == "network-loss":
                adb(host, "shell", "svc", "wifi", "enable")
                try:
                    until(lambda: "inet 10.0.2." in adb(host,"shell","ip","-4","-o","address","show","dev","wlan0"))
                except RuntimeError:
                    # A clean emulator does not always reassociate automatically after Wi-Fi is enabled.
                    adb(host,"shell","cmd","wifi","connect-network","AndroidWifi","open")
                    until(lambda: "inet 10.0.2." in adb(host,"shell","ip","-4","-o","address","show","dev","wlan0"))
        logs = trace(host,hp), trace(peer,cp)
        for side, log in zip(("host","peer"), logs):
            (args.out / f"{label}-{side}-trace.log").write_text(log+"\n")
        for result in results:
            assert "test did not close active channel" not in result and "result=PASS" not in result
        death = adb(host,"shell","pidof",PKG,check=False) != hp
        maximum = max(map(int,re.findall(r"received_ack (\d+)",logs[1])))
        assert state(host,label+"-persisted")[1] in (maximum, maximum+1)
        assert "safety=ARMED" in (args.out / f"{label}-persisted-{host}.log").read_text()
        expected_close = "lan-permission-lost" if label == "permission-loss" else "network-lost|transport-ended"
        changed = re.search(r"gate_closed (" + expected_close + r")",logs[0])
        if changed:
            assert "ack_admitted" not in logs[0][changed.end():]
        else:
            assert label == "permission-loss" and death and "Process crashed." in results[0], results[0]
        if label == "permission-loss":
            permission = adb(host,"shell","dumpsys","package",PKG)
            proof = [line.strip() for line in permission.splitlines() if near + ": granted=" in line]
            (args.out / "permission-revoked.txt").write_text("\n".join(proof)+"\n")
            assert any("granted=false" in line for line in proof)
        print(label + " during active mTLS stopped ACK and retained durable restart fence PASS", flush=True)

    if args.cut != "permission":
        cut("network-loss",a,b,lambda: adb(a,"shell","svc","wifi","disable"))
    if args.cut != "network":
        try:
            cut("permission-loss",b,a,lambda: adb(b,"shell","pm","revoke",PKG,near),
                {"watchPermission":near})
            reopened = action(b,"permission-denied-reconnect","sync",host="yes",bind=address(b))
            rejected(reopened)
            assert "network recovery required or disabled" in reopened
        finally:
            adb(b, "shell", "pm", "grant", PKG, near)


def candidate(chain=False):
    a, b, foreign = 5680, args.peer, args.candidate
    assert foreign and foreign != b and args.lab_apk
    for port in (a,b,foreign):
        install(port)
    if chain:
        for port in (a, b, foreign):
            success(action(port, "chain-reset", "reset"))
        for result in pair_devices(a, b, "chain-pair"):
            success(result)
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
        if chain:
            host_ip = address(a)
            for label, damage in (("relay-control","no"), ("relay-integrity","yes")):
                receiver = pool.submit(action,a,label,"sync",host="yes",bind=host_ip,
                                       tls="TLSv1.2",reviewCount="yes")
                listening(a,"listen 43523")
                relay = pool.submit(action,foreign,label,"reviewLanFixture",bind=endpoint,
                                    remote=host_ip,damage=damage)
                listening(foreign,"relay_ready")
                client = action(b,label,"sync",host="no",remote=endpoint,tls="TLSv1.2")
                sender, relay_result = receiver.result(), relay.result()
                success(relay_result)
                assert f"damage_injected={str(damage == 'yes').lower()}" in relay_result
                if damage == "no":
                    for result in (sender,client):
                        success(result)
                        assert "pin_checks=1" in result and "synthetic_record=42" in result
                else:
                    for result in (sender,client):
                        rejected(result)
                    assert "pin_checks=1" in sender and "pin_checks=1" in client
                assert state(a,label+"-durable") == ("ACTIVE",1)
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
    if chain:
        assert state(a,"chain-final") == ("ACTIVE",1)
        # Revoke the current grant and try again with the same previously accepted certificates.
        success(action(b,"chain-revoke","revoke"))
        rejected(action(b,"chain-revoked-connect","sync",remote=address(a),tls="TLSv1.2"))
        print("Resolved DNS-SD, Conscrypt relay integrity, pin substitution and grant recheck PASS", flush=True)
    else:
        print("Synthetic DNS-SD candidate resolved, unpinned TLS identity rejected PASS", flush=True)


if args.mode == "provider":
    provider(args.port)
elif args.mode in ("direct", "pin"):
    direct()
elif args.mode == "dev-owner":
    dev_owner()
elif args.mode == "dev-live":
    dev_live()
else:
    candidate(chain=args.mode == "dev-chain")
