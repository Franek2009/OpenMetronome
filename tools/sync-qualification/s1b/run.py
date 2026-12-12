"""Orchestrates only explicitly verified synthetic AVDs in the private namespace."""
import argparse, concurrent.futures, os, re, subprocess, time
from pathlib import Path
P=Path(__file__).resolve().parent
ADB=Path(os.environ['S1_TOOLS_ROOT'])/'android-sdk/platform-tools/adb'
PKG='org.openmetronome.s1b'
PORTS=(43521,43522,43523)
os.environ['ADB_SERVER_SOCKET']='tcp:127.0.0.1:5087'
parser=argparse.ArgumentParser()
parser.add_argument('host',type=int)
parser.add_argument('peer',type=int)
parser.add_argument('label')
parser.add_argument('--direct',nargs=2,metavar=('HOST_BIND','HOST_ADDRESS'))
parser.add_argument('--tls',default='TLSv1.2')
parser.add_argument('--quick',action='store_true')
parser.add_argument('--denied-lan',action='store_true')
args=parser.parse_args()
result=P/'results'/args.label
result.mkdir(exist_ok=True)
assert len(subprocess.check_output(['ip','-o','link','show'],text=True).splitlines())==1,'Not an isolated namespace'
def adb(number,*cmd,**kw):
    return subprocess.run([ADB,'-s',f'emulator-{number}',*map(str,cmd)],capture_output=True,timeout=32,**kw)
def verify(number):
    name=adb(number,'emu','avd','name',check=True).stdout.splitlines()[0].decode()
    version=adb(number,'shell','getprop','ro.build.version.sdk',check=True).stdout.strip().decode()
    assert name==f'OpenMetronomeS1bApi{version}Port{number}'
    assert adb(number,'shell','getprop','ro.kernel.qemu',check=True).stdout.strip()==b'1'
    assert adb(number,'shell','getprop','sys.boot_completed',check=True).stdout.strip()==b'1'
    adb(number,'install','--no-incremental','-r',P/'probe.apk',check=True)
    return version
hostapi=verify(args.host);peerapi=verify(args.peer)
print('HOST/API',args.host,hostapi,'PEER/API',args.peer,peerapi,'via',args.direct or 'private ADB bridge',flush=True)
props={}
if args.direct:
    props[args.host]={'bind':args.direct[0]}
    props[args.peer]={'remote':args.direct[1]}
def action(device,tag,cmd,**parameters):
    params={'action':cmd,'tls':args.tls,'host':'yes' if device==args.host else 'no',**props.get(device,{}),**parameters}
    flat=[v for k,val in params.items() for v in ('-e',k,val)]
    out=adb(device,'shell','am','instrument','-w','-r',*flat,PKG+'/s1a.Runner').stdout.decode()
    (result/f'{tag}-{device}.log').write_text(out)
    return out
def one(dev,tag,cmd,**opts):
    out=action(dev,tag,cmd,**opts)
    assert 'result=PASS' in out,out
    return out
def pair(tag,cmd,host={},peer={}):
    with concurrent.futures.ThreadPoolExecutor(2) as pool:
        a=pool.submit(action,args.host,tag,cmd,**host)
        time.sleep(.28)
        b=pool.submit(action,args.peer,tag,cmd,**peer)
        return a.result(),b.result()
def reset():
    for d in (args.host,args.peer): one(d,'reset','reset')
def status(tag):
    return tuple(re.search(r'state=(\w+)',one(d,tag,'status'))[1] for d in (args.host,args.peer))
def ensure_pass(outputs,record=False):
    for line in outputs:
        assert 'INSTRUMENTATION_CODE: -1' in line and 'result=PASS' in line,line
        if record: assert 'synthetic_record=42' in line and 'pin_checks=1' in line,line
def no_record(outputs):
    assert all('synthetic_record=' not in x for x in outputs),outputs
def qr_prepare(expired=False, **host):
    one(args.host,'qr-prepare','prepareQR',expire='yes' if expired else 'no',**host)
    qr=adb(args.host,'exec-out','run-as',PKG,'cat','files/qr',check=True).stdout
    adb(args.peer,'shell','run-as',PKG,'mkdir','-p','files',check=True)
    temp=adb(args.peer,'shell',f'run-as {PKG} sh -c "cat > files/qr"',input=qr,check=True)
    one(args.peer,'qr-load','loadQR')
    adb(args.host,'shell','run-as',PKG,'rm','files/qr',check=True)
    return qr
try:
    if not args.direct:
        for port in PORTS:
            adb(args.host,'forward','tcp:'+str(port),'tcp:'+str(port),check=True)
            adb(args.peer,'reverse','tcp:'+str(port),'tcp:'+str(port),check=True)
    reset()
    if args.denied_lan:
        assert args.direct, 'LAN permissions must use direct guest networking'
        denied=pair('denied-lan','pair')
        assert all('pake_started' not in x for x in denied), denied
        assert status('denied-lan-state')==('none','none')
        print('TCP blocked before pairing with LAN permission denied',flush=True)
        raise SystemExit(0)
    no_record(pair('unpaired','sync'))
    numeric=pair('numeric','pair')
    ensure_pass(numeric)
    assert status('paired')==('ACTIVE','ACTIVE')
    ensure_pass(pair('reconnect-1','sync'),record=True)
    ensure_pass(pair('reconnect-2','sync'),record=True)
    print('PASS numeric, repeated mTLS and cross-process persistence',flush=True)
    if not args.quick:
        bad=pair('changed-client-key','sync',peer={'alias':'s1b-new-client'})
        no_record(bad);assert all('REJECTED' in x for x in bad)
        bad=pair('changed-host-key','sync',host={'alias':'s1b-new-host'})
        no_record(bad);assert all('REJECTED' in x for x in bad)
        bad=pair('bad-clock','sync',peer={'clockBad':'yes'})
        no_record(bad);assert 'REJECTED' in bad[1]
        one(args.host,'revoke','revoke')
        bad=pair('revoked','sync')
        no_record(bad);assert 'local inactive' in bad[0]
        print('PASS substitution, local clock validation and persisted revocation',flush=True)
        for tag,h,j,states in (
            ('wrong-code',{}, {'code':'000043'},('none','none')),
            ('bootstrap-pin',{'alterPin':'yes'},{},('none','none')),
            ('before-tls',{'breakBeforeTls':'yes'},{'breakBeforeTls':'yes'},('none','none')),
            ('denied',{}, {'deny':'yes'},('none','none')),
            ('commit-lost',{}, {'dropCommit':'yes'},('PREPARED','PREPARED')),
            ('early-data',{}, {'early':'yes'},('none','none')),
            ('last-commit-lost',{}, {'lostLast':'yes'},('ACTIVE','PREPARED')),
        ):
            reset()
            bad=pair(tag,'pair',h,j); no_record(bad)
            assert status(tag+'-after')==states,(tag,bad)
            no_record(pair(tag+'-data-gate','sync'))
            if tag=='wrong-code': assert all('pake_r3_verified' not in x for x in bad)
            if tag=='bootstrap-pin': assert all('pake_r3_verified' in x for x in bad) and 'SPKI rejected' in bad[1]
            if tag=='early-data': assert 'phase/type' in bad[0]
        print('PASS wrong code, changed authenticated pin, restart checkpoints, one-sided consent, missing commit and early record rejection',flush=True)
        for name,d in [('host-budget',args.host),('peer-budget',args.peer)]:
            reset(); one(d,name+'-seed','seedBudget')
            out=pair(name,'pair')
            hit=out[0 if d==args.host else 1]
            assert 'attempt budget before PAKE' in hit and 'pake_started' not in hit
            no_record(out)
        print('PASS budget gate on both sides before R1',flush=True)
    reset()
    qr=qr_prepare()
    ensure_pass(pair('qr','pair',{'mode':'1'},{'mode':'1'}))
    ensure_pass(pair('qr-data','sync'),record=True)
    if not args.quick:
        bad=pair('qr-replay','pair',{'mode':'1'},{'mode':'1'})
        assert 'qr_token_verified' not in bad[0] and 'REJECTED' in bad[0]
        reset(); qr_prepare(expired=True)
        bad=pair('qr-expired','pair',{'mode':'1'},{'mode':'1'})
        assert 'expired invitation' in bad[0]
        expired_leaf={'alias':'s1b-expired','expiredLeaf':'yes'}
        reset(); qr_prepare(**expired_leaf)
        bad=pair('qr-expired-leaf','pair',{'mode':'1',**expired_leaf},{'mode':'1'})
        assert 'CertificateExpiredException' in bad[1] and 'qr_token_verified' not in bad[1]
    print('PASS QR and verified mTLS application record',flush=True)
finally:
    if not args.direct:
        for port in PORTS:
            adb(args.peer,'reverse','--remove','tcp:'+str(port))
            adb(args.host,'forward','--remove','tcp:'+str(port))
