"""Regenerate semantic vectors with the unchanged S2 Python reference model."""
import json
from pathlib import Path
import sys
from uuid import UUID

sys.path.insert(0,str(Path(__file__).resolve().parents[1] / "sync-s2"))
from replica import Operation, Replica


def uid(n):
    return str(UUID(int=n))


a,b,record = uid(1),uid(2),uid(101)
create = (a,1,"create","Origin",{})
delete = (a,2,"delete",None,{a:1})
edit = (b,1,"edit","Offline",{a:1})
restore = (a,3,"restore","Reviewed",{a:2,b:1})
cases = [
    ("base",[create]),
    ("pending",[edit]),
    ("parallel edits",[create,(a,2,"edit","Local",{a:1}),edit]),
    ("tombstone",[create,delete]),
    ("offline conflict",[create,delete,edit]),
    ("no implicit resurrection",[create,delete,(b,1,"edit","Stale",{a:2})]),
    ("reviewed restore",[create,delete,edit,restore]),
    ("new concurrent delete",[create,delete,edit,restore,(b,2,"delete",None,{b:1,a:2})]),
]
data = []
for name, events in cases:
    ops = [Operation(author,counter,record,(a,b),kind,value,tuple(sorted(base.items())))
           for author,counter,kind,value,base in events]
    resolved = Replica.resolve(ops)
    status = "pending" if resolved.pending else resolved.status
    data.append(dict(name=name,events=events,status=status,
                     visible=sorted(op.value for op in resolved.heads if op.value is not None)
                     if status in {"visible","edit-conflict"} else []))
print(json.dumps(data,ensure_ascii=False,indent=2))
