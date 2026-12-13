"""Defensive checks against synthetic fixtures on named private AVDs."""
import argparse
import contextlib
import os
from pathlib import Path
import re
import subprocess
import time
from concurrent.futures import ThreadPoolExecutor

ROOT = Path(__file__).resolve().parent
ADB = Path(os.environ["S1_TOOLS_ROOT"]) / "android-sdk/platform-tools/adb"
PKG = "org.openmetronome.s1b"
PORTS = (43521, 43522, 43523)
os.environ["ADB_SERVER_SOCKET"] = "tcp:127.0.0.1:5087"

parser = argparse.ArgumentParser()
parser.add_argument("host", type=int)
parser.add_argument("client", type=int)
parser.add_argument("label")
parser.add_argument("cases", nargs="+")
parser.add_argument("--direct")
parser.add_argument("--tls", default="TLSv1.3")
options = parser.parse_args()
outdir = ROOT / "results" / options.label
outdir.mkdir(parents=True, exist_ok=True)
host, client = options.host, options.client
assert subprocess.check_output(["ip", "-o", "link", "show"], text=True).splitlines()[0].split()[1] == "lo:"
assert len(subprocess.check_output(["ip", "-o", "link", "show"], text=True).splitlines()) == 1

def adb(device, *args, check=True, **kwargs):
    return subprocess.run([ADB, "-s", f"emulator-{device}", *args], check=check,
                          timeout=32, capture_output=True, text=True, **kwargs).stdout

for device in (host, client):
    api = adb(device, "shell", "getprop", "ro.build.version.sdk").strip()
    assert adb(device, "emu", "avd", "name").splitlines()[0] == f"OpenMetronomeS1bApi{api}Port{device}"
    assert adb(device, "shell", "getprop", "ro.kernel.qemu").strip() == "1"
    assert adb(device, "shell", "getprop", "sys.boot_completed").strip() == "1"
    adb(device, "install", "--no-incremental", "-r", str(ROOT / "probe.apk"))

def instrument(device, case, action, **params):
    args = {"host": "yes" if device == host else "no", "action": action,
            "tls": options.tls, **params}
    if options.direct:
        args["bind" if device == host else "remote"] = options.direct
    flat = [part for key, value in args.items() for part in ("-e", key, value)]
    result = adb(device, "shell", "am", "instrument", "-w", "-r", *flat,
                 f"{PKG}/s1a.Runner", check=False)
    (outdir / f"{case}-{device}.log").write_text(result)
    return result

def state(device, case):
    result = instrument(device, case, "status")
    return re.search(r"state=(\w+)", result)[1], int(re.search(r"accepted=(\d+)", result)[1])

def pid(device):
    return adb(device, "shell", "pidof", PKG, check=False).strip()

def logs(device, process, tag):
    return adb(device, "logcat", "-d", "--pid", process, "-s", f"{tag}:I")

def until(test):
    deadline = time.monotonic() + 8
    while time.monotonic() < deadline:
        value = test()
        if value:
            return value
        time.sleep(.15)
    raise AssertionError("timed out waiting for positive Android probe checkpoint")

@contextlib.contextmanager
def bridge():
    try:
        if not options.direct:
            for port in PORTS:
                adb(host, "forward", f"tcp:{port}", f"tcp:{port}")
                adb(client, "reverse", f"tcp:{port}", f"tcp:{port}")
        yield
    finally:
        if not options.direct:
            for port in PORTS:
                adb(client, "reverse", "--remove", f"tcp:{port}", check=False)
                adb(host, "forward", "--remove", f"tcp:{port}", check=False)

def pair(pool, case, action, host_options=None, client_options=None):
    h = pool.submit(instrument, host, case, action, **(host_options or {}))
    time.sleep(.35)
    c = pool.submit(instrument, client, case, action, **(client_options or {}))
    return h, c

def close_case(pool, case):
    adb(host, "shell", "input", "keyevent", "KEYCODE_WAKEUP")
    adb(host, "shell", "wm", "dismiss-keyguard")
    adb(host, "shell", "run-as", PKG, "rm", "-f", "files/close-gate")
    controls = {"sync-off-write-fail": {"failDisable":"yes"},
                "revoke-write-fail": {"failRevoke":"yes"}}
    h = pool.submit(instrument, host, case, "live", **controls.get(case, {}))
    hp = until(lambda: pid(host))
    until(lambda: "listen" in logs(host, hp, "S1bGate"))
    c = pool.submit(instrument, client, case, "live")
    cp = until(lambda: pid(client))
    until(lambda: "received_ack 1" in logs(client, cp, "S1bGate"))
    if case in {"peer-revoked", "sync-off", "sync-off-write-fail", "revoke-write-fail"}:
        signal = {"sync-off-write-fail":"sync-off", "revoke-write-fail":"peer-revoked"}.get(case, case)
        adb(host, "shell", f"run-as {PKG} sh -c 'mkdir -p files && echo {signal} > files/close-gate'")
    elif case == "background":
        adb(host, "shell", "input", "keyevent", "KEYCODE_HOME")
    elif case == "screen-off":
        adb(host, "shell", "input", "keyevent", "KEYCODE_SLEEP")
        (outdir / "power.txt").write_text("\n".join(line for line in
            adb(host, "shell", "dumpsys", "power").splitlines() if "mWakefulness=" in line))
    elif case == "network-lost":
        adb(host, "shell", "svc", "wifi", "disable")
    elif case == "lan-permission-revoked":
        adb(host, "shell", "pm", "revoke", PKG, "android.permission.ACCESS_LOCAL_NETWORK")
    host_result, client_result = h.result(timeout=22), c.result(timeout=22)
    host_trace, client_trace = logs(host, hp, "S1bGate"), logs(client, cp, "S1bGate")
    (outdir / f"{case}-host-trace.log").write_text(host_trace)
    (outdir / f"{case}-client-trace.log").write_text(client_trace)
    assert ("result=REJECTED" in host_result or case=="lan-permission-revoked"), host_result
    assert "result=REJECTED" in client_result and "test did not close" not in client_result, client_result
    if case == "network-lost":
        adb(host, "shell", "svc", "wifi", "enable")
    if case=="lan-permission-revoked":
        assert not pid(host), "host process still running after permission revocation"
    observed, count = state(host, case+"-persisted")
    assert count>0
    assert all(int(n)<=count for n in re.findall(r"received_ack (\d+)", client_trace))
    closed = re.search(r"gate_closed ([a-z-]+)", host_trace)
    if case!="lan-permission-revoked":
        assert closed and " ack_admitted " not in host_trace[closed.end():], host_trace
        expected = {"screen-off": {"screen-off", "background"}, "sync-off-write-fail":{"sync-off"},
                    "revoke-write-fail":{"peer-revoked"}}.get(case, {case})
        assert closed[1] in expected, host_trace
    assert observed == ("REVOKED" if case == "peer-revoked" else "ACTIVE")
    print(case, "PASS", "persisted=", count, flush=True)

boundaries = {"before-prepared":"none", "after-prepared":"PREPARED",
              "after-send-commit":"PREPARED", "before-active":"PREPARED", "after-active":"ACTIVE"}

failed = False
with bridge(), ThreadPoolExecutor(2) as pool:
    for case in options.cases:
        try:
            if case in boundaries:
                for device in (host, client):
                    instrument(device, case+"-reset", "reset")
                h, c = pair(pool, case, "pair",
                            {"checkpoint":case}, {"checkpoint":"after-send-commit"} if case=="after-active" else {})
                hp = until(lambda: pid(host))
                until(lambda: case in logs(host, hp, "S1bCheckpoint"))
                (outdir / f"{case}-kill-marker.log").write_text(logs(host, hp, "S1bCheckpoint"))
                adb(host, "shell", "am", "force-stop", PKG)
                if case=="after-active":
                    adb(client, "shell", "am", "force-stop", PKG)
                h.result(timeout=15); c.result(timeout=15)
                hs, cs = state(host, case+"-after")[0], state(client, case+"-after")[0]
                assert hs==boundaries[case] and (hs,cs)!=("ACTIVE","ACTIVE"), (hs,cs)
                attempted=tuple(f.result(timeout=20) for f in pair(pool,case+"-gate","sync"))
                assert all("synthetic_record=" not in log and "result=REJECTED" in log for log in attempted), attempted
                print(case,"PASS",hs,cs,flush=True)
            elif case in {"lan-allowed","lan-blocked"}:
                for device in (host, client):
                    instrument(device,case+"-reset","reset")
                result=tuple(f.result(timeout=20) for f in pair(pool,case,"pair"))
                if case=="lan-allowed":
                    assert all("result=PASS" in log and "pin_checks=1" in log for log in result), result
                else:
                    assert all("result=REJECTED" in log and "pake_started" not in log for log in result), result
                print(case,"PASS",flush=True)
            else:
                for device in (host, client):
                    instrument(device,case+"-reset","reset")
                result = tuple(f.result(timeout=20) for f in pair(pool,case+"-pair","pair"))
                assert all("result=PASS" in log for log in result), result
                if case=="same-process":
                    result=tuple(f.result(timeout=20) for f in pair(pool,case,"sameProcess"))
                    assert all(log.count("pin_checks=1")==2 and log.count("synthetic_record=42")==2
                               and "result=PASS" in log for log in result), result
                    print(case,"PASS",flush=True)
                    continue
                close_case(pool,case)
                if case in {"peer-revoked","sync-off","sync-off-write-fail","revoke-write-fail"}:
                    observed=instrument(host,case+"-cold-status","status")
                    expected={"peer-revoked":"REVOKED","sync-off":"DISABLED",
                              "sync-off-write-fail":"ARMED","revoke-write-fail":"ARMED"}[case]
                    assert f"safety={expected}" in observed, observed
                    rejected=tuple(f.result(timeout=20) for f in pair(pool,case+"-reconnect","sync"))
                    assert "network recovery required or disabled" in rejected[0]
                    assert all("synthetic_record=" not in log for log in rejected)
                    print(case,"restart-listener-denied PASS",flush=True)
        except Exception as failure:
            failed = True
            print(case, "FAIL", repr(failure), flush=True)

if failed:
    raise SystemExit(1)
