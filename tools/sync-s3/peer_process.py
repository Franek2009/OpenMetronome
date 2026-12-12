"""Private subprocess fixture. One local SQLite file and a line-oriented test RPC."""
import os
from pathlib import Path
import sys

from independent import Endpoint, FRAME, parse, wire
from presets import Codec, PresetLibrary
from replica import ProtocolError

path, actor = Path(sys.argv[1]), sys.argv[2]
boot = sys.argv[3]
clock = [float(sys.argv[4])]
free = [10_000_000]
codec = Codec()
lib = PresetLibrary(path, actor, codec)
engine = Endpoint(lib, path, boot, lambda: clock[0], lambda: free[0])
try:
    while line := sys.stdin.readline(4 * FRAME + 1024):
        if not line.endswith("\n"):
            break
        try:
            import json
            data = json.loads(line)
            op, args = data["op"], data["args"]
            if op == "enroll":
                result = engine.enroll(*args)
            elif op == "local":
                record, name, config, audience, sample, restore = args
                result = lib.save(record,name,config,audience=tuple(audience),sample=sample,
                                  restore=restore,expected=lib.projection(record))
                if not isinstance(result,str):
                    result = None
                engine.refresh()
            elif op == "delete":
                result = lib.remove(args[0],lib.projection(args[0]))
                engine.refresh()
            elif op == "share":
                result = lib.share(*args)
                engine.refresh()
            elif op == "compact":
                result = lib.compact()
            elif op == "block":
                result = lib.pause_for_recovery(*args)
            elif op == "want":
                result = engine.send_want(*args)
            elif op == "pull":
                result = engine.pull(*args)
            elif op == "cancel":
                result = engine.cancel(*args[:3],revoke=args[3])
            elif op == "time":
                clock[0] = args[0]
                result = None
            elif op == "free":
                free[0] = args[0]
                result = None
            elif op == "receive":
                authenticated, raw, crash = args
                if crash == "before-commit":
                    original = lib._seal

                    def cut():
                        original()
                        os._exit(47)

                    lib._seal = cut
                result = engine.receive(authenticated,raw)
                if crash == "after-commit":
                    os._exit(47)
            elif op == "show":
                result = [p.__dict__ for p in lib.local_options(args[0])]
            elif op == "inspect":
                result = dict(cursors=[list(row) for row in lib.db.execute(
                    "SELECT direction,binding,anchor,count FROM s3b_cursor ORDER BY direction,binding")],
                    active=lib.db.execute("SELECT COUNT(*) FROM s3b_active").fetchone()[0],
                    ops=lib.db.execute("SELECT COUNT(*) FROM operations").fetchone()[0])
            else:
                raise ProtocolError("unknown fixture command")
            print(wire(dict(ok=result)),flush=True)
        except (ProtocolError, ValueError, TypeError, KeyError) as problem:
            print(wire(dict(error=str(problem))),flush=True)
finally:
    lib.close()
    codec.close()
