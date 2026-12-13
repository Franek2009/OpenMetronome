package s1a;
import java.math.BigInteger;
import java.util.Arrays;

public final class EncodingBounds {
    public static void main(String[] args) {
        for(int bit=0;bit<256;bit++) {
            byte[] pattern=new byte[32];
            pattern[31-bit/8]=(byte)(1<<(bit%8));
            for(int polarity=0;polarity<2;polarity++) {
                if(polarity!=0) for(int i=0;i<32;i++) pattern[i]^=(byte)255;
                if(!Arrays.equals(pattern,Probe.fixed(new BigInteger(pattern),32,true)) ||
                   !Arrays.equals(pattern,Probe.fixed(new BigInteger(1,pattern),32,false))) throw new AssertionError(bit);
            }
        }
        System.out.println("PASS: 512 patterns, every single-bit position and its complement including both signed extrema");
    }
}
