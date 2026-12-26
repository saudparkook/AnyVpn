package com.tools.myvpnopen.hermit;

import java.security.GeneralSecurityException;
import java.util.Arrays;

/** The public key of a phone as text that people send to each other. */
public final class PhoneCode {

    private static final int CHECK = 3;

    private PhoneCode() {
    }

    public static String format(byte[] publicKey) throws GeneralSecurityException {
        byte[] all = Arrays.copyOf(publicKey, publicKey.length + CHECK);
        System.arraycopy(check(publicKey), 0, all, publicKey.length, CHECK);
        return HermitBox.encode(all);
    }

    /** Null when it is not a complete code. */
    public static byte[] parse(String code) {
        try {
            byte[] all = HermitBox.decode(code);
            if (all.length != P256.LENGTH + CHECK) return null;
            byte[] key = Arrays.copyOf(all, P256.LENGTH);
            if (!Arrays.equals(check(key), Arrays.copyOfRange(all, P256.LENGTH, all.length))) return null;
            P256.decode(key);
            return key;
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            return null;
        }
    }

    private static byte[] check(byte[] key) throws GeneralSecurityException {
        return Arrays.copyOf(HermitBox.hmac(new byte[]{'c'}, key), CHECK);
    }
}
