import json
from pathlib import Path
import subprocess
import sys
from tempfile import TemporaryDirectory
import unittest

from independent import COUNT, FRAME, FREE, PAGE, STAGING, TTL, ZERO, mark, wire
from test_presets import config, uid


class Rejection(ValueError):
    pass


class Peer:
    def __init__(self, path, actor, boot="boot", now=100):
        self.path, self.actor = path, actor
        self.process = subprocess.Popen(
            [sys.executable,"-B",str(Path(__file__).with_name("peer_process.py")),str(path),actor,boot,str(now)],
            stdin=subprocess.PIPE,stdout=subprocess.PIPE,text=True,encoding="utf-8",
        )

    def call(self, operation, *args):
        self.process.stdin.write(wire(dict(op=operation,args=args))+"\n")
        self.process.stdin.flush()
        result = self.process.stdout.readline()
        if not result:
            raise EOFError(f"peer ended: {self.process.wait(timeout=5)}")
        msg = json.loads(result)
        if "error" in msg:
            raise Rejection(msg["error"])
        return msg["ok"]

    def receive(self, message, *, authenticated=None, crash=""):
        return self.call("receive", authenticated or message["sender"], wire(message), crash)

    def close(self):
        try:
            self.process.stdin.close()
            self.process.wait(timeout=5)
        except subprocess.TimeoutExpired:
            self.process.kill()
            self.process.wait()
        finally:
            self.process.stdout.close()


class SeparateProcessTest(unittest.TestCase):
    def setUp(self):
        tmp = TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        self.a, self.b = self.open(1), self.open(2)
        self.grant, self.scope = uid(20), uid(21)
        self.records = [uid(100+i) for i in range(PAGE+2)]
        self.enroll(self.a,self.b,self.grant,self.scope,self.records)

    def open(self, number, **options):
        peer = Peer(self.root / f"{number}.db",uid(number),**options)
        self.addCleanup(peer.close)
        return peer

    @staticmethod
    def enroll(a,b,grant,scope,records):
        a.call("enroll",b.actor,grant,scope,records)
        b.call("enroll",a.actor,grant,scope,records)

    def save(self, src, dst, record, name="Preset", bpm=100, sample="", restore=False):
        payload = config(bpm) + (f"\ncustomSampleId={sample}" if sample else "")
        src.call("local",record,name,payload,[src.actor,dst.actor],sample,restore)

    def start(self,a,b,scope=None):
        scope = scope or self.scope
        want=b.call("want",a.actor,self.grant,scope)
        begin=a.receive(want)
        b.receive(begin)
        return begin

    def send_pages(self,a,b,scope=None):
        scope = scope or self.scope
        while True:
            page=a.call("pull",b.actor,self.grant,scope)
            if page["kind"] == "FINISH":
                return page
            a.receive(b.receive(page))

    def sync(self,a,b,scope=None):
        begin=self.start(a,b,scope)
        ack=b.receive(self.send_pages(a,b,scope))
        a.receive(ack)
        return begin

    def test_two_processes_lose_ack_restart_both_and_repeat_finish(self):
        for i, record in enumerate(self.records):
            self.save(self.a,self.b,record,name=f"Fixture {i}")
        self.start(self.a,self.b)
        page=self.a.call("pull",self.b.actor,self.grant,self.scope)
        ack=self.b.receive(page)
        self.assertEqual(self.b.call("show",self.records[0]),[])
        self.a.receive(ack)
        self.assertEqual(self.a.call("inspect")["cursors"],[])
        self.b.close()
        self.b=self.open(2)
        self.a.receive(self.b.receive(page))
        finish=self.send_pages(self.a,self.b)
        with self.assertRaisesRegex(EOFError,"47"):
            self.b.receive(finish,crash="after-commit")
        self.assertEqual(self.a.call("inspect")["cursors"],[])
        self.a.close()
        self.a=self.open(1)
        self.b.close()
        self.b=self.open(2)
        resumed=self.a.call("pull",self.b.actor,self.grant,self.scope)
        self.assertEqual(resumed,finish)
        ack=self.b.receive(resumed)
        self.a.receive(ack)
        self.a.receive(ack)
        self.assertEqual(self.a.call("inspect")["cursors"][0][3],len(self.records))
        self.assertEqual(self.b.call("inspect")["ops"],len(self.records))

    def test_real_interrupt_before_commit_and_recover_unchanged_stage(self):
        record=self.records[0]
        self.save(self.a,self.b,record)
        self.start(self.a,self.b)
        finish=self.send_pages(self.a,self.b)
        with self.assertRaisesRegex(EOFError,"47"):
            self.b.receive(finish,crash="before-commit")
        self.b.close()
        self.b=self.open(2)
        self.assertEqual(self.b.call("show",record),[])
        self.assertEqual(self.b.call("inspect")["cursors"],[])
        self.a.receive(self.b.receive(finish))
        self.assertEqual(len(self.b.call("show",record)),1)

    def test_two_independent_scopes_and_no_global_counts_on_wire(self):
        scope2=uid(22)
        one,two=self.records[:2]
        self.enroll_extra_scope(scope2,[two])
        for i in range(10):
            self.save(self.a,self.b,uid(900+i),name=f"Excluded {i}")
        self.save(self.a,self.b,one)
        self.save(self.a,self.b,two,name="Other")
        initial=self.start(self.a,self.b,scope2)
        self.assertEqual(initial["count"],1)
        page=self.a.call("pull",self.b.actor,self.grant,scope2)
        self.assertEqual(page["entries"][0]["rev"],1)
        self.assertNotIn("counter",wire(page))
        self.assertNotIn("Excluded",wire(page))
        self.a.receive(self.b.receive(page))
        self.a.receive(self.b.receive(self.send_pages(self.a,self.b,scope2)))
        self.assertEqual(len(self.a.call("inspect")["cursors"]),1)
        self.sync(self.a,self.b)
        self.save(self.a,self.b,two,name="Revised")
        delta=self.sync(self.a,self.b,scope2)
        self.assertNotEqual(delta["base"],ZERO)
        self.assertEqual(delta["count"],1)
        self.assertEqual(len(self.a.call("inspect")["cursors"]),2)

    def enroll_extra_scope(self,scope,records):
        self.enroll(self.a,self.b,self.grant,scope,records)

    def test_forged_wrong_channel_and_stale_ack_do_not_advance_cursor(self):
        self.save(self.a,self.b,self.records[0])
        begin=self.start(self.a,self.b)
        page=self.a.call("pull",self.b.actor,self.grant,self.scope)
        checkpoint=self.b.receive(page)
        with self.assertRaisesRegex(Rejection,"PAGE_ACK"):
            self.a.receive(dict(checkpoint,head="wrong"))
        self.a.receive(checkpoint)
        finish=self.send_pages(self.a,self.b)
        receipt=self.b.receive(finish)
        for forged in (dict(receipt,challenge=uid(654)), dict(receipt,anchor="wrong"),
                       dict(receipt,receiver_generation=uid(655))):
            with self.assertRaises(Rejection):
                self.a.receive(forged)
        with self.assertRaisesRegex(Rejection,"identity"):
            self.a.receive(receipt,authenticated=uid(3))
        self.assertEqual(self.a.call("inspect")["cursors"],[])
        self.a.receive(receipt)
        self.save(self.a,self.b,self.records[0],name="Next")
        later=self.start(self.a,self.b)
        self.assertNotEqual(begin["id"],later["id"])
        with self.assertRaisesRegex(Rejection,"stale ACK"):
            self.a.receive(receipt)
        self.assertEqual(self.a.call("inspect")["cursors"][0][3],1)
        self.a.receive(self.b.receive(self.send_pages(self.a,self.b)))

    def test_scope_and_revocation_during_transfer_clear_old_paths(self):
        record=self.records[0]
        self.save(self.a,self.b,record)
        self.start(self.a,self.b)
        page=self.a.call("pull",self.b.actor,self.grant,self.scope)
        self.b.receive(page)
        cancel=self.b.call("cancel",self.a.actor,self.grant,self.scope,False)
        self.a.receive(cancel)
        with self.assertRaises(Rejection):
            self.b.receive(page)
        self.start(self.a,self.b)
        self.a.receive(cancel) # Old cancellation cannot affect the new request.
        self.assertEqual(self.a.call("pull",self.b.actor,self.grant,self.scope)["kind"],"PAGE")
        self.a.call("share",self.b.actor,record,False)
        with self.assertRaisesRegex(Rejection,"outbound"):
            self.a.call("pull",self.b.actor,self.grant,self.scope)
        revoke=self.b.call("cancel",self.a.actor,self.grant,self.scope,True)
        self.a.receive(revoke)
        with self.assertRaisesRegex(Rejection,"revoked"):
            self.a.call("pull",self.b.actor,self.grant,self.scope)
        self.assertEqual(self.b.call("show",record),[])
        self.assertEqual(len(self.a.call("show",record)),1)

    def test_second_request_cannot_replace_active_snapshot_in_same_generation(self):
        record = self.records[0]
        self.save(self.a,self.b,record)
        want = self.b.call("want",self.a.actor,self.grant,self.scope)
        begin = self.a.receive(want)
        with self.assertRaisesRegex(Rejection,"cancel active"):
            self.a.receive(dict(want,request=uid(990)))
        self.assertEqual(self.a.receive(want),begin)
        self.b.receive(begin)
        self.a.receive(self.b.receive(self.send_pages(self.a,self.b)))
        self.assertEqual(self.b.call("show",record)[0]["name"],"Preset")

    def test_receiver_scope_change_rejects_finish_and_old_advertisement(self):
        record=self.records[0]
        self.save(self.a,self.b,record)
        self.sync(self.a,self.b)
        self.save(self.a,self.b,record,name="Pending")
        old=self.b.call("want",self.a.actor,self.grant,self.scope)
        self.b.receive(self.a.receive(old))
        finish=self.send_pages(self.a,self.b)
        self.b.call("share",self.a.actor,record,False)
        with self.assertRaises(Rejection):
            self.b.receive(finish)
        fresh=self.b.call("want",self.a.actor,self.grant,self.scope)
        self.assertEqual(self.a.receive(fresh)["count"],0)
        with self.assertRaisesRegex(Rejection,"rollback"):
            self.a.receive(old)
        self.assertEqual(self.b.call("show",record)[0]["name"],"Preset")

    def test_frame_record_transfer_space_and_expiry_budgets_are_non_destructive(self):
        record=self.records[0]
        self.save(self.a,self.b,record)
        with self.assertRaisesRegex(Rejection,"frame"):
            self.b.call("receive",self.a.actor,"x"*(FRAME+1),"")
        with self.assertRaises(Rejection):
            self.b.call("receive",self.a.actor,"{\"sender\":0}","")
        self.b.call("free",FREE-1)
        with self.assertRaisesRegex(Rejection,"free-space"):
            self.start(self.a,self.b)
        self.b.call("free",10**7)
        for i in range(COUNT):
            self.save(self.a,self.b,record,bpm=20+i)
        want=self.b.call("want",self.a.actor,self.grant,self.scope)
        with self.assertRaisesRegex(Rejection,"record budget"):
            self.a.receive(want)
        self.assertEqual(self.a.call("inspect")["ops"],COUNT+1)
        for n in (22,23):
            self.enroll_extra_scope(uid(n),[record])
        self.b.call("want",self.a.actor,self.grant,uid(22))
        with self.assertRaisesRegex(Rejection,"parallel"):
            self.b.call("want",self.a.actor,self.grant,uid(23))
        self.b.call("time",100+TTL)
        self.b.call("want",self.a.actor,self.grant,uid(23))
        self.assertEqual(self.b.call("inspect")["active"],1)
        self.assertEqual(self.b.call("show",record),[])

    def test_total_staging_budget_and_changed_page_preserve_committed_library(self):
        record = self.records[0]
        self.save(self.a,self.b,record,name="Preserved")
        self.sync(self.a,self.b)
        want=self.b.call("want",self.a.actor,self.grant,self.scope)
        begin=self.a.receive(want)
        begin.update(count=COUNT,pages=COUNT//PAGE,root="unused")
        self.b.receive(begin)
        prior=ZERO
        rejected=False
        accepted=[]
        for index in range(COUNT//PAGE):
            page=dict(kind="PAGE",sender=self.a.actor,target=self.b.actor,grant=self.grant,
                      scope=self.scope,id=begin["id"],index=index,previous=prior,
                      entries=["x"*1820]*PAGE)
            self.assertLess(len(wire(page).encode()),FRAME)
            try:
                self.b.receive(page)
            except Rejection as failure:
                self.assertIn("byte budget",str(failure))
                state = dict(want=want,begin=begin,pages=accepted+[page])
                self.assertGreater(len(wire(state).encode()),STAGING)
                self.assertLessEqual(len(wire(dict(state,pages=accepted)).encode()),STAGING)
                rejected=True
                break
            if index==0:
                with self.assertRaisesRegex(Rejection,"changed replay"):
                    self.b.receive(dict(page,entries=["y"]*PAGE))
            accepted.append(page)
            prior=mark(page)
        self.assertTrue(rejected)
        self.assertEqual(self.b.call("show",record)[0]["name"],"Preserved")
        self.assertEqual(self.b.call("inspect")["cursors"][0][3],1)
        self.b.call("cancel",self.a.actor,self.grant,self.scope,False)
        self.assertEqual(self.b.call("inspect")["active"],0)

    def test_older_full_comparison_cannot_replace_known_scoped_prefix(self):
        record = self.records[0]
        self.save(self.a,self.b,record,name="Preserved")
        self.sync(self.a,self.b)
        want=self.b.call("want",self.a.actor,self.grant,self.scope)
        begin=self.a.receive(want)
        begin.update(base=ZERO,count=0,pages=0,root=ZERO,anchor=ZERO)
        self.b.receive(begin)
        finish=dict(kind="FINISH",sender=self.a.actor,target=self.b.actor,grant=self.grant,
                    scope=self.scope,id=begin["id"],root=ZERO,challenge=uid(990))
        with self.assertRaisesRegex(Rejection,"truncated"):
            self.b.receive(finish)
        self.assertEqual(self.b.call("show",record)[0]["name"],"Preserved")
        self.assertEqual(self.b.call("inspect")["cursors"][0][3],1)

    def test_compacted_history_refuses_unqualified_wire_witness_without_resurrection(self):
        record = self.records[0]
        self.save(self.a,self.b,record)
        self.sync(self.a,self.b)
        self.a.call("delete",record)
        self.sync(self.a,self.b)
        self.assertEqual(self.a.call("compact"),1)
        want=self.b.call("want",self.a.actor,self.grant,self.scope)
        with self.assertRaisesRegex(Rejection,"compacted payload"):
            self.a.receive(want)
        self.assertEqual(self.b.call("show",record),[])
        self.assertEqual(self.b.call("inspect")["cursors"][0][3],2)

    def test_sparse_scopes_new_boot_expiry_and_quarantine(self):
        record=self.records[0]
        self.save(self.a,self.b,record)
        self.start(self.a,self.b)
        page=self.a.call("pull",self.b.actor,self.grant,self.scope)
        self.b.close()
        self.b=self.open(2,boot="different")
        with self.assertRaisesRegex(Rejection,"no inbound"):
            self.b.receive(page)
        self.assertEqual(self.b.call("show",record),[])
        self.a.call("block","uncertain history")
        self.assertEqual(len(self.a.call("show",record)),1)
        with self.assertRaises(Rejection):
            self.a.call("pull",self.b.actor,self.grant,self.scope)

    def test_concurrent_preset_versions_and_custom_sample_stay_correct(self):
        record=self.records[0]
        self.save(self.a,self.b,record,name="Original")
        self.sync(self.a,self.b)
        self.save(self.a,self.b,record,name="Left")
        self.save(self.b,self.a,record,name="Right")
        self.sync(self.a,self.b)
        self.sync(self.b,self.a)
        self.assertEqual({value["name"] for value in self.a.call("show",record)},{"Left","Right"})
        self.save(self.a,self.b,record,name="Reviewed")
        self.sync(self.a,self.b)
        self.save(self.a,self.b,record,name="Private",sample=uid(300))
        self.assertEqual(self.sync(self.a,self.b)["count"],0)
        self.assertEqual(self.b.call("show",record)[0]["name"],"Reviewed")
        self.save(self.a,self.b,record,name="Portable")
        self.sync(self.a,self.b)
        self.assertEqual(self.b.call("show",record)[0]["name"],"Portable")
        self.a.call("delete",record)
        self.sync(self.a,self.b)
        self.assertEqual(self.b.call("show",record),[])
        self.save(self.a,self.b,record,name="Restored",restore=True)
        self.sync(self.a,self.b)
        self.assertEqual(self.b.call("show",record)[0]["name"],"Restored")
