package s1a;

import java.io.ByteArrayOutputStream;
import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Random;
import org.bouncycastle.crypto.CryptoException;
import org.bouncycastle.crypto.agreement.jpake.*;
import org.bouncycastle.crypto.digests.SHA256Digest;

public final class Probe {
    static final JPAKEPrimeOrderGroup GROUP = JPAKEPrimeOrderGroups.NIST_3072;
    static final BigInteger P=GROUP.getP(), Q=GROUP.getQ(), G=GROUP.getG();
    static final String J="J", H="H";
    static int checks;
    interface Trial { void run() throws Exception; }

    static void require(boolean valid) {
        if (!valid) throw new IllegalArgumentException("Invalid frame, value or state");
    }

    static void check(boolean valid, String label) {
        if (!valid) throw new AssertionError(label);
        checks++;
    }

    static void reject(String label, Trial trial) throws Exception {
        try { trial.run(); }
        catch (IllegalArgumentException | IllegalStateException | CryptoException expected) { checks++; return; }
        throw new AssertionError("Unexpected acceptance: "+label);
    }

    static byte[] hash(byte[] b) throws Exception { return MessageDigest.getInstance("SHA-256").digest(b); }
    static String hex(byte[] b) {
        StringBuilder out=new StringBuilder();
        for (byte x : b) out.append(Character.forDigit((x&255)>>>4,16)).append(Character.forDigit(x&15,16));
        return out.toString();
    }

    static byte[] unhex(String s) {
        byte[] out=new byte[s.length()/2];
        for (int i=0;i<out.length;i++) out[i]=(byte)Integer.parseInt(s.substring(2*i,2*i+2),16);
        return out;
    }

    static byte[] fixed(BigInteger value,int width,boolean signed) {
        require(signed ? value.bitLength() < width*8 : value.signum()>=0 && value.bitLength()<=width*8);
        byte[] bytes=value.toByteArray();
        int skip=bytes.length==width+1 ? 1:0;
        byte[] result=new byte[width];
        if (signed && value.signum()<0) Arrays.fill(result,(byte)255);
        System.arraycopy(bytes,skip,result,width-bytes.length+skip,bytes.length-skip);
        return result;
    }

    static void head(ByteArrayOutputStream b,int major,int n) {
        require(n>=0 && n<=65535);
        if(n<24) b.write(major+n);
        else if(n<=255){b.write(major+24);b.write(n);}
        else {b.write(major+25);b.write(n>>>8);b.write(n);}
    }

    static byte[] encode(Object... fields) {
        ByteArrayOutputStream b=new ByteArrayOutputStream();
        head(b,128,fields.length);
        for(Object value:fields) {
            if(value instanceof Integer) head(b,0,(Integer)value);
            else {
                byte[] bytes=value instanceof String ? ((String)value).getBytes(StandardCharsets.US_ASCII):(byte[])value;
                head(b,value instanceof String?96:64,bytes.length);
                b.write(bytes,0,bytes.length);
            }
        }
        return b.toByteArray();
    }

    static byte[] bytes(int n,int value) {
        byte[] b=new byte[n]; Arrays.fill(b,(byte)value);return b;
    }

    static Object[] context(int sample) {
        return new Object[]{"org.openmetronome/pair",1,"test",3,bytes(16,sample),bytes(32,1),
            bytes(32,2),bytes(32,3),bytes(32,4),4242};
    }

    static String id(String role,Object[] context) throws Exception {
        return "omsync-jpake-v1:"+role+":"+hex(hash(encode(context)));
    }

    static int read(ByteBuffer b) { require(b.hasRemaining());return b.get()&255; }
    static int size(ByteBuffer b,int major) {
        int initial=read(b);
        require((initial&224)==major);
        int n=initial&31;
        if(n<24)return n;
        if(n==24){int x=read(b);require(x>=24);return x;}
        require(n==25);
        int x=read(b)*256+read(b);require(x>=256);return x;
    }

    static byte[] field(ByteBuffer b,int major,int n) {
        require(size(b,major)==n && b.remaining()>=n);
        byte[] value=new byte[n];b.get(value);return value;
    }

    static byte[] frame(byte[] body) {
        return ByteBuffer.allocate(body.length+4).putInt(body.length).put(body).array();
    }

    static BigInteger[] proof(ByteBuffer b) {
        require(size(b,128)==2);
        return new BigInteger[]{element(b),scalar(b)};
    }

    static BigInteger element(ByteBuffer b) {
        BigInteger n=new BigInteger(1,field(b,64,384));
        require(n.signum()>0 && n.compareTo(P)<0);return n;
    }

    static BigInteger scalar(ByteBuffer b) {
        BigInteger n=new BigInteger(1,field(b,64,32));require(n.compareTo(Q)<0);return n;
    }

    static Object decode(byte[] input,int type,byte[] sid,String expected) {
        require(input.length>=4 && input.length<=4100);
        ByteBuffer b=ByteBuffer.wrap(input);
        require(b.getInt()==b.remaining());
        require(size(b,128)==(type==9?8:type==10?6:5));
        require(size(b,0)==1 && size(b,0)==type);
        require(Arrays.equals(field(b,64,16),sid));
        byte[] who=expected.getBytes(StandardCharsets.US_ASCII);
        require(Arrays.equals(field(b,96,who.length),who));
        Object value;
        if(type==9) {
            BigInteger x=element(b), y=element(b);
            value=new JPAKERound1Payload(expected,x,y,proof(b),proof(b));
        } else if(type==10) {
            value=new JPAKERound2Payload(expected,element(b),proof(b));
        } else {
            require(type==11);
            value=new JPAKERound3Payload(expected,new BigInteger(field(b,64,32)));
        }
        require(!b.hasRemaining());return value;
    }

    // Only the probe uses these fixed-arity CBOR serializers. No general CBOR API.
    static byte[] r1(byte[] sid,JPAKERound1Payload p) {
        return withProof(encode(1,9,sid,p.getParticipantId(),fixed(p.getGx1(),384,false),fixed(p.getGx2(),384,false)),
            p.getKnowledgeProofForX1(),p.getKnowledgeProofForX2());
    }
    static byte[] r2(byte[] sid,JPAKERound2Payload p) {
        return withProof(encode(1,10,sid,p.getParticipantId(),fixed(p.getA(),384,false)),p.getKnowledgeProofForX2s());
    }
    static byte[] withProof(byte[] prefix,BigInteger[]... proofs) {
        ByteArrayOutputStream out=new ByteArrayOutputStream();
        prefix[0]+=(byte)proofs.length;
        out.write(prefix,0,prefix.length);
        for (BigInteger[] proof:proofs) {
            byte[] pair=encode(fixed(proof[0],384,false),fixed(proof[1],32,false));
            out.write(pair,0,pair.length);
        }
        return frame(out.toByteArray());
    }
    static byte[] r3(byte[] sid,JPAKERound3Payload p) {
        return frame(encode(1,11,sid,p.getParticipantId(),fixed(p.getMacTag(),32,true)));
    }

    static JPAKEParticipant participant(String name,String code) {
        require(code.matches("[0-9]{6}"));
        char[] chars=code.toCharArray();
        try { return new JPAKEParticipant(name,chars); }
        finally { Arrays.fill(chars,'\0'); }
    }

    static void exchange(String codeJ,String codeH,Object[] cj,Object[] ch,String fault) throws Exception {
        String jid=id(J,cj), hid=id(H,ch), expectJ=id(J,ch), expectH=id(H,cj);
        byte[] sidJ=(byte[])cj[4], sidH=(byte[])ch[4];
        if(fault.equals("role")) jid=id(H,cj);
        JPAKEParticipant j=participant(jid,codeJ),h=participant(hid,codeH);
        byte[] j1=r1(sidJ,j.createRound1PayloadToSend()), h1=r1(sidH,h.createRound1PayloadToSend());
        if(fault.equals("proof")) j1[j1.length-1]^=1;
        j.validateRound1PayloadReceived((JPAKERound1Payload)decode(h1,9,sidJ,expectH));
        h.validateRound1PayloadReceived((JPAKERound1Payload)decode(j1,9,sidH,expectJ));
        if(fault.equals("replay-r1")) h.validateRound1PayloadReceived((JPAKERound1Payload)decode(j1,9,sidH,expectJ));
        byte[] j2=r2(sidJ,j.createRound2PayloadToSend()),h2=r2(sidH,h.createRound2PayloadToSend());
        if(fault.equals("proof-r2")) h2[h2.length-1]^=1;
        j.validateRound2PayloadReceived((JPAKERound2Payload)decode(h2,10,sidJ,expectH));
        h.validateRound2PayloadReceived((JPAKERound2Payload)decode(j2,10,sidH,expectJ));
        BigInteger kj=j.calculateKeyingMaterial(),kh=h.calculateKeyingMaterial();
        byte[] j3=r3(sidJ,j.createRound3PayloadToSend(kj)),h3=r3(sidH,h.createRound3PayloadToSend(kh));
        if(fault.equals("r3")) h3[h3.length-1]^=1;
        j.validateRound3PayloadReceived((JPAKERound3Payload)decode(h3,11,sidJ,expectH),kj);
        h.validateRound3PayloadReceived((JPAKERound3Payload)decode(j3,11,sidH,expectJ),kh);
        if(fault.equals("replay-r3")) h.validateRound3PayloadReceived((JPAKERound3Payload)decode(j3,11,sidH,expectJ),kh);
        check(kj.equals(kh),"mutual key confirmation");
    }

    static void oracle() throws Exception {
        int sample=0;
        for(String line:Vectors.LINES) {
            String[] text=line.split(" ");
            BigInteger[] n=new BigInteger[text.length];
            for(int i=0;i<n.length;i++) n[i]=new BigInteger(1,unhex(text[i]));
            Object[] context=context(sample++);
            check(Arrays.equals(encode(context),unhex(text[0])),"independent CBOR vector");
            String j=new String(unhex(text[2]),StandardCharsets.US_ASCII),h=new String(unhex(text[3]),StandardCharsets.US_ASCII);
            check(j.equals(id(J,context)) && h.equals(id(H,context)),"independent participant IDs");
            BigInteger x=n[8],y=n[9],z=n[10],w=n[11];
            org.bouncycastle.crypto.Digest digest=SHA256Digest.newInstance();
            for(int a=0;a<4;a++) {
                int offset=17+2*a;
                JPAKEUtil.validateZeroKnowledgeProof(P,Q,G,n[8+a],new BigInteger[]{n[offset],n[offset+1]},a<2?j:h,digest);
            }
            BigInteger ga=JPAKEUtil.calculateGA(P,x,z,w),gb=JPAKEUtil.calculateGA(P,z,x,y);
            JPAKEUtil.validateZeroKnowledgeProof(P,Q,ga,n[12],new BigInteger[]{n[25],n[26]},j,digest);
            JPAKEUtil.validateZeroKnowledgeProof(P,Q,gb,n[13],new BigInteger[]{n[27],n[28]},h,digest);
            BigInteger secret=n[1].mod(Q);
            check(n[14].equals(JPAKEUtil.calculateKeyingMaterial(P,Q,w,n[5],secret,n[13],null)),"independent group key J");
            check(n[14].equals(JPAKEUtil.calculateKeyingMaterial(P,Q,y,n[7],secret,n[12],null)),"independent group key H");
            check(Arrays.equals(fixed(JPAKEUtil.calculateMacTag(j,h,x,y,z,w,n[14],digest),32,true),unhex(text[15])),"independent R3 J");
            check(Arrays.equals(fixed(JPAKEUtil.calculateMacTag(h,j,z,w,x,y,n[14],digest),32,true),unhex(text[16])),"independent R3 H");
        }
    }

    static void boundaries() throws Exception {
        Object[] c=context(0); byte[] sid=(byte[])c[4]; String name=id(J,c);
        Random random=new Random(42); // Synthetic encoding coverage only, never for J-PAKE.
        for(int lead=0;lead<256;lead++) for(int suffix:new int[]{0,127,128,255}) {
            byte[] x=new byte[32];random.nextBytes(x);x[0]=(byte)lead;x[1]=(byte)suffix;
            check(Arrays.equals(x,fixed(new BigInteger(x),32,true)),"signed MAC round trip");
            check(Arrays.equals(x,fixed(new BigInteger(1,x),32,false)),"unsigned round trip");
        }
        for(int offset=0;offset<32;offset++) for (int value:new int[]{0,255}) {
            byte[] mac=bytes(32,value);mac[offset]^=1;
            check(Arrays.equals(mac,fixed(new BigInteger(mac),32,true)),"sign extension");
        }
        for(BigInteger x : new BigInteger[]{BigInteger.ONE.shiftLeft(255),BigInteger.ONE.shiftLeft(255).negate().subtract(BigInteger.ONE)})
            reject("signed overflow",()->fixed(x,32,true));
        check(Arrays.equals(bytes(32,255),fixed(BigInteger.valueOf(-1),32,true)),"negative all ones");
        check(Arrays.equals(bytes(32,0),fixed(BigInteger.ZERO,32,true)),"zero");
        check(P.subtract(BigInteger.ONE).equals(new BigInteger(1,fixed(P.subtract(BigInteger.ONE),384,false))),"3072-bit field");
        check(Q.subtract(BigInteger.ONE).equals(new BigInteger(1,fixed(Q.subtract(BigInteger.ONE),32,false))),"scalar limit");
        byte[] valid=r3(sid,new JPAKERound3Payload(name,BigInteger.ZERO));
        byte[] body=Arrays.copyOfRange(valid,4,valid.length);
        byte[] nonminimal=new byte[body.length+1];
        nonminimal[0]=body[0];nonminimal[1]=24;System.arraycopy(body,1,nonminimal,2,body.length-1);
        byte[] indefinite=body.clone();indefinite[0]=(byte)159;
        byte[] tagged=body.clone();tagged[0]=(byte)192;
        byte[] badLength=valid.clone();badLength[3]++;
        for(byte[] b : new byte[][]{frame(nonminimal),frame(indefinite),frame(tagged),frame(Arrays.copyOf(body,body.length+1)),
                                    badLength,Arrays.copyOf(valid,valid.length-1),frame(new byte[4097]),
                                    frame(encode(1,11,sid,name,new byte[31])),frame(encode(1,11,sid,name,new byte[33]))})
            reject("noncanonical or oversized",()->decode(b,11,sid,name));
        reject("wrong round",()->decode(valid,10,sid,name));
        reject("replay prior sid",()->decode(valid,11,bytes(16,19),name));
        reject("group bound",()->decode(r1(sid,new JPAKERound1Payload(name,P,G,new BigInteger[]{G,BigInteger.ZERO},new BigInteger[]{G,BigInteger.ZERO})),9,sid,name));
        reject("scalar bound",()->decode(r1(sid,new JPAKERound1Payload(name,G,G,new BigInteger[]{G,Q},new BigInteger[]{G,BigInteger.ZERO})),9,sid,name));
    }

    public static String run(String platform) throws Exception {
        checks=0; oracle(); boundaries();
        for(String code:new String[]{"000000","000042","654321","999999"}) exchange(code,code,context(0),context(0),"");
        reject("invalid digits",()->participant("any","００００４２"));
        reject("missing leading zeros",()->participant("any","42"));
        reject("trailing space",()->participant("any","000042 "));
        reject("wrong code",()->exchange("000042","000043",context(0),context(0),""));
        for(String fault:new String[]{"role","proof","proof-r2","r3","replay-r1","replay-r3"})
            reject(fault,()->exchange("000042","000042",context(0),context(0),fault));
        for(int idx=1;idx<10;idx++) {
            Object[] original=context(0), changed=context(0);
            Object value=changed[idx];
            if(value instanceof byte[]) ((byte[])value)[0]^=1;
            else if(value instanceof Integer) changed[idx]=(Integer)value+1;
            else changed[idx]="other";
            reject("context field "+idx,()->exchange("000042","000042",original,changed,""));
        }
        int correctness=checks;
        long[][] times=new long[4][20];
        String[] cases={"correct","wrong-code","bad-proof","oversized"};
        for(int i=0;i<24;i++) {
            for(int k=0;k<4;k++) {
                long t=System.nanoTime();
                if (k==0) exchange("000042","000042",context(0),context(0),"");
                if (k==1) reject("wrong-code",()->exchange("000042","000043",context(0),context(0),""));
                if (k==2) reject("bad-proof",()->exchange("000042","000042",context(0),context(0),"proof"));
                if (k==3) reject("oversized",()->decode(frame(new byte[4097]),11,bytes(16,0),""));
                if(i>=4) times[k][i-4]=System.nanoTime()-t;
            }
        }
        String report="platform="+platform+" correctness_checks="+correctness+" PASS\n";
        for(int k=0;k<4;k++) {
            Arrays.sort(times[k]);
            report+=cases[k]+" n=20 min_ns="+times[k][0]+" median_ns="+(times[k][9]+times[k][10])/2+
                " p95_ns="+times[k][18]+" max_ns="+times[k][19]+"\n";
        }
        return report;
    }
    public static void main(String[] args) throws Exception { System.out.print(run("JVM "+System.getProperty("java.version"))); }
}
