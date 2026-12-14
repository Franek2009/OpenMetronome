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

}
