"""Reject any actual socket operation during S2 tests, including subprocesses."""
import sys


def prevent_sockets(event, _):
    if event.startswith("socket."):
        raise RuntimeError(f"S2 network guard refused {event}")


sys.addaudithook(prevent_sockets)
