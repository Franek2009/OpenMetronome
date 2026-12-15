#!/usr/bin/env python3
"""Exercise the synthetic Android replication fixture on two private AVDs."""

import argparse
from concurrent.futures import ThreadPoolExecutor
import os
from pathlib import Path
import re
import secrets
import subprocess
import time

PACKAGE = "org.openmetronome.dev.sync.debug"
RUNNER = PACKAGE + ".test/org.openmetronome.OpenMetronomeTestRunner"
NEARBY = "android.permission.NEARBY_WIFI_DEVICES"
HOST = 5680
PEER = 5682


def check(ok, reason):
    if not ok:
        raise RuntimeError(reason)


class Lab:
    def __init__(self, out):
        self.adb_bin = Path(os.environ["ANDROID_HOME"]) / "platform-tools/adb"
        self.env = dict(os.environ, ADB_SERVER_SOCKET="tcp:127.0.0.1:5089")
        self.out = out
        self.out.mkdir(parents=True, exist_ok=True)
        self.guard()

    def adb(self, who, *args, timeout=70):
        result = subprocess.run([self.adb_bin, "-s", f"emulator-{who}", *args], env=self.env,
                                capture_output=True, text=True, timeout=timeout, check=True)
        return result.stdout.strip()

    def guard(self):
        names = subprocess.check_output(["ip", "-o", "link", "show"], text=True).splitlines()
        check([line.split()[1] for line in names] == ["lo:"], "Use the private emulator namespace")
        check(not subprocess.check_output(["ip", "route", "show", "default"], text=True), "Unexpected default route")
        for port, api in ((HOST, 35), (PEER, 36)):
            check(self.adb(port, "emu", "avd", "name").splitlines()[0] == f"OpenMetronomeS1LabApi{api}Port{port}",
                  "Unknown emulator")
            check(self.adb(port, "shell", "getprop", "ro.kernel.qemu") == "1", "Expected a virtual device")
            check(self.adb(port, "shell", "getprop", "ro.build.version.sdk") == str(api), "Unexpected Android SDK")
            check(self.adb(port, "shell", "getprop", "sys.boot_completed") == "1", "Wait for boot")
        for port, ip in ((HOST, "10.0.2.16"), (PEER, "10.0.2.17")):
            check(f" inet {ip}/24 " in self.adb(port, "shell", "ip", "-o", "-4", "address", "show", "wlan0"),
                  "Unexpected private WLAN address")

    def instrument(self, port, log, action, **opts):
        config = {"class": "s1a.ReplicationNetworkTest", "syncNetworkAction": action,
                  "allowAudio": "false", "allowHaptics": "false",
                  "host": "yes" if port == HOST else "no", "bind": "10.0.2.16" if port == HOST else "10.0.2.17", "remote": "10.0.2.16", **opts}
        extras = [part for key, value in config.items() for part in ("-e", key, value)]
        # Never reproduce the instrumentation command in failures because it may contain a PAKE code.
        try:
            result = self.adb(port, "shell", "am", "instrument", "-w", "-r", *extras, RUNNER)
        except (subprocess.CalledProcessError, subprocess.TimeoutExpired) as failure:
            raise RuntimeError(f"{port}: {log}: instrumentation invocation failed") from None
        (self.out / f"{log}-{port}.log").write_text(result + "\n")
        return result

    @staticmethod
    def passed(result, *expected):
        check("result=PASS" in result and "OK (1 test)" in result and
              all(word in result for word in expected), result)

    @staticmethod
    def rejected(result):
        check("result=REJECTED" in result and "commit_ack_sent" not in result, result)

    def bilateral(self, log, action, **opts):
        with ThreadPoolExecutor(2) as pool:
            host = pool.submit(self.instrument, HOST, log, action, **opts)
            peer = pool.submit(self.instrument, PEER, log, action, **opts)
            return host.result(), peer.result()

    def pair(self, log):
        code = f"{secrets.randbelow(1_000_000):06d}"
        for result in self.bilateral(log, "pairReplica", consent="yes", code=code):
            self.passed(result, "pake_r3_verified", "pin_checks=1", "PREPARED", "ACTIVE")

    def report(self, log, records, sender_cursor, receiver_cursor):
        a = self.instrument(HOST, log, "reportReplica")
        b = self.instrument(PEER, log, "reportReplica")
        self.passed(a, "records=25 revisions=25 matching=25", f"cursor={sender_cursor} ")
        self.passed(b, f"records={records} revisions={records} matching={records}", f"cursor={receiver_cursor} ")
        return a, b

    def permission_gate(self):
        compat = self.adb(PEER, "shell", "dumpsys", "platform_compat")
        scope = [line for line in compat.splitlines() if "RESTRICT_LOCAL_NETWORK" in line]
        (self.out / "api36-compat.txt").write_text("\n".join(scope) + "\n")
        check(any(f"{PACKAGE}=true" in line for line in scope), "Enable the API 36 opt-in on the test package")

    def cut_during_commit(self):
        self.pair("new-grant-before-cut")
        with ThreadPoolExecutor(2) as pool:
            host = pool.submit(self.instrument, HOST, "permission-cut", "transferReplica", trial="cut-commit")
            peer = pool.submit(self.instrument, PEER, "permission-cut", "transferReplica", trial="cut-commit")
            end = time.monotonic() + 16
            while time.monotonic() < end:
                try:
                    process = self.adb(PEER, "shell", "pidof", PACKAGE)
                except subprocess.CalledProcessError:
                    process = ""
                if process:
                    trace = self.adb(PEER, "logcat", "-d", "--pid", process, "-s", "S1bReplica:I", "S1bGate:I")
                    if "room_before_commit" in trace:
                        (self.out / "before-permission-loss.log").write_text(trace + "\n")
                        break
                time.sleep(.15)
            else:
                raise RuntimeError("The receiver did not enter the real Room COMMIT")
            self.adb(PEER, "shell", "pm", "revoke", PACKAGE, NEARBY)
            sent, received = host.result(), peer.result()
        self.rejected(sent)
        check("Process crashed." in received or "result=REJECTED" in received, received)
        check("commit_ack_sent" not in received, received)
        a,b = self.report("after-interrupted-commit", records=0, sender_cursor=0, receiver_cursor=0)
        check("outbound_pending=true" in a and "receipt=false safety=ARMED" in b, b)
        denied = self.instrument(PEER, "no-reopen-permission", "transferReplica", trial="retry")
        self.rejected(denied)
        check("LAN permission unavailable" in denied, denied)
        self.adb(PEER, "shell", "pm", "grant", PACKAGE, NEARBY)
        denied = self.instrument(PEER, "no-reopen-after-permission-grant", "transferReplica", trial="retry")
        self.rejected(denied)
        check("network recovery required or disabled" in denied, denied)
        print("PASS API 36 revocation inside Room caused rollback and fail-closed restart", flush=True)

    def run(self):
        self.permission_gate()
        for result in self.bilateral("unpaired", "transferReplica"):
            self.rejected(result)
            check("data gate local inactive" in result, result)
        self.pair("numeric-pair")
        sender, receiver = self.bilateral("drop-commit-ack", "transferReplica", trial="omit-receipt", tls="TLSv1.2")
        self.passed(sender, "pin_checks=1", "commit_ack_lost")
        self.passed(receiver, "pin_checks=1", "receiver_committed_without_ack")
        a,b = self.report("after-lost-ack", records=25, sender_cursor=0, receiver_cursor=25)
        check("outbound_pending=true" in a and "receipt=true" in b, (a,b))
        for port in (HOST, PEER):
            self.adb(port, "shell", "am", "force-stop", PACKAGE)
        sender, receiver = self.bilateral("retry-commit", "transferReplica", trial="retry")
        self.passed(sender, "tls=TLSv1.3 pin_checks=1", "commit_ack_accepted")
        self.passed(receiver, "tls=TLSv1.3 pin_checks=1", "commit_ack_sent")
        a,b = self.report("after-retry", records=25, sender_cursor=25, receiver_cursor=25)
        check("outbound_pending=false" in a and "receipt=true" in a and "receipt=true" in b, (a,b))
        print("PASS API 35 → 36 Room COMMIT, dropped TLS receipt, process restart, authenticated replay", flush=True)
        self.cut_during_commit()


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("out", type=Path)
    args = parser.parse_args()
    Lab(args.out).run()


if __name__ == "__main__":
    main()
