package com.tools.myvpnopen.hermit;

import java.math.BigInteger;
import java.security.GeneralSecurityException;
import java.security.InvalidKeyException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECParameterSpec;
import java.security.spec.ECPoint;
import java.security.spec.ECPublicKeySpec;

import javax.crypto.KeyAgreement;

/** ECDH on the curve that every Android version has, with short public keys. */
final class P256 {

    /** Of a compressed public key. */
    static final int LENGTH = 33;

    private P256() {
    }

    static KeyPair generate() throws GeneralSecurityException {
        KeyPairGenerator g = KeyPairGenerator.getInstance("EC");
        g.initialize(new ECGenParameterSpec("secp256r1"));
        return g.generateKeyPair();
    }

    static byte[] encode(PublicKey key) {
        ECPoint p = ((ECPublicKey) key).getW();
        byte[] x = p.getAffineX().toByteArray();
        byte[] out = new byte[LENGTH];
        out[0] = (byte) (p.getAffineY().testBit(0) ? 3 : 2);
        // toByteArray() may add a sign byte or leave out leading zeros.
        int n = Math.min(x.length, 32);
        System.arraycopy(x, x.length - n, out, LENGTH - n, n);
        return out;
    }

    /** Refuses points that are not on the curve. */
    static PublicKey decode(byte[] in) throws GeneralSecurityException {
        if (in.length != LENGTH || in[0] != 2 && in[0] != 3) throw new InvalidKeyException("format");
        ECParameterSpec curve = ((ECPublicKey) generate().getPublic()).getParams();
        BigInteger p = ((java.security.spec.ECFieldFp) curve.getCurve().getField()).getP();
        byte[] rest = java.util.Arrays.copyOfRange(in, 1, LENGTH);
        BigInteger x = new BigInteger(1, rest);
        if (x.compareTo(p) >= 0) throw new InvalidKeyException("range");
        BigInteger square = x.pow(3).add(curve.getCurve().getA().multiply(x)).add(curve.getCurve().getB()).mod(p);
        // p is 3 modulo 4, so this is the square root if there is one.
        BigInteger y = square.modPow(p.add(BigInteger.ONE).shiftRight(2), p);
        if (!y.multiply(y).mod(p).equals(square)) throw new InvalidKeyException("not on the curve");
        if (y.testBit(0) != (in[0] == 3)) y = p.subtract(y);
        return KeyFactory.getInstance("EC").generatePublic(new ECPublicKeySpec(new ECPoint(x, y), curve));
    }

    static byte[] agree(PrivateKey own, byte[] other) throws GeneralSecurityException {
        KeyAgreement a = KeyAgreement.getInstance("ECDH");
        a.init(own);
        a.doPhase(decode(other), true);
        return a.generateSecret();
    }
}
