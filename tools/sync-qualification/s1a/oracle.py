"""Independent RFC 8236 arithmetic and fixed test fixtures for the proposed BC profile."""
from pathlib import Path
import hashlib, hmac, re
root = Path(__file__).resolve().parent
section = (root/'deps/JPAKEPrimeOrderGroups.java').read_text().split('NIST_3072 =',1)[1]
p,q,g = (int(''.join(re.findall(r'"([0-9A-F]+)"', x)),16)
         for x in re.findall(r'new BigInteger\((.*?), 16\)',section,re.S))
assert p.bit_length()==3072 and q.bit_length()==256 and pow(g,q,p)==1
def hd(x): return hashlib.sha256(x).digest()
def be(n): return n.to_bytes(max(1,(n.bit_length()+7)//8),'big')
def part(x): return len(x).to_bytes(4,'big')+x
def cb(x):
    if isinstance(x,list): return bytes([128+len(x)])+b''.join(map(cb,x))
    if isinstance(x,str):
        x=x.encode(); return bytes([96+len(x)])+x
    if isinstance(x,bytes):
        return (bytes([64+len(x)]) if len(x)<24 else bytes([88,len(x)]))+x
    return bytes([x]) if x<24 else bytes([25])+x.to_bytes(2,'big')
def zk(base, x, v, pid):
    gv,gx=pow(base,v,p),pow(base,x,p)
    h=int.from_bytes(hd(b''.join(part(be(n)) for n in (base,gv,gx))+part(pid)),'big',signed=True)
    return gv,(v-x*h)%q
lines=[]
for i,pw in enumerate((b'000000',b'000042',b'654321')):
    context=cb(['org.openmetronome/pair',1,'test',3,bytes([i])*16,bytes([1])*32,bytes([2])*32,
                bytes([3])*32,bytes([4])*32,4242])
    ids=[('omsync-jpake-v1:'+role+':'+hd(context).hex()).encode() for role in 'JH']
    exps=[12345678901234567*(n+1)+i for n in range(4)]
    shares=[pow(g,x,p) for x in exps]
    secret=int.from_bytes(pw,'big')%q
    a,b,c,d=exps
    base1=shares[0]*shares[2]*shares[3]%p
    base2=shares[2]*shares[0]*shares[1]%p
    r2=[pow(base1,b*secret%q,p),pow(base2,d*secret%q,p)]
    shared=pow(g,(a+c)*b*d*secret%q,p)
    assert shared==pow(r2[1]*pow(shares[3],-b*secret%q,p)%p,b,p)
    assert shared==pow(r2[0]*pow(shares[1],-d*secret%q,p)%p,d,p)
    key=hd(be(shared)+b'JPAKE_KC')
    def mac(j,k,sh):
        return hmac.digest(key,b'KC_1_U'+ids[j]+ids[k]+b''.join(map(be,sh)),'sha256')
    tags=(mac(0,1,shares),mac(1,0,shares[2:]+shares[:2]))
    values=[context,pw,*ids,*map(be,exps),*map(be,shares),*map(be,r2),be(shared),*tags]
    for j in range(4): values.extend(map(be,zk(g,exps[j],1234+j,ids[j//2])))
    values.extend(map(be,zk(base1,b*secret%q,5678,ids[0])))
    values.extend(map(be,zk(base2,d*secret%q,5679,ids[1])))
    lines.append(' '.join(x.hex() for x in values))
(root/'vectors.txt').write_text('\n'.join(lines)+'\n')
