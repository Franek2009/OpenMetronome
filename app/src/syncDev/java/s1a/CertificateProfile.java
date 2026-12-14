package s1a;

import java.security.AlgorithmParameters;
import java.security.GeneralSecurityException;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECParameterSpec;
import java.security.spec.ECPoint;
import java.security.spec.ECFieldFp;
import java.math.BigInteger;

final class CertificateProfile {
    static boolean isP256(ECPublicKey key) throws GeneralSecurityException {
        AlgorithmParameters ec = AlgorithmParameters.getInstance("EC");
        ec.init(new ECGenParameterSpec("secp256r1"));
        return matches(key.getParams(), key.getW(), ec.getParameterSpec(ECParameterSpec.class));
    }

    static boolean matches(ECParameterSpec actual, ECPoint point, ECParameterSpec expected) {
        if (actual == null || point == null || ECPoint.POINT_INFINITY.equals(point)
            || !expected.getCurve().equals(actual.getCurve())
            || !expected.getGenerator().equals(actual.getGenerator())
            || !expected.getOrder().equals(actual.getOrder())
            || expected.getCofactor() != actual.getCofactor()) return false;
        BigInteger p = ((ECFieldFp) expected.getCurve().getField()).getP();
        BigInteger x = point.getAffineX(), y = point.getAffineY();
        if (x.signum() < 0 || y.signum() < 0 || x.compareTo(p) >= 0 || y.compareTo(p) >= 0)
            return false;
        return y.multiply(y).mod(p).equals(x.multiply(x).multiply(x)
            .add(expected.getCurve().getA().multiply(x)).add(expected.getCurve().getB()).mod(p));
    }

    private CertificateProfile() { }
}
