package com.tools.myvpnopen.sstp;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Locale;

import javax.crypto.Cipher;
import javax.crypto.spec.SecretKeySpec;

/** MS-CHAPv2 (RFC 2759) and the session keys derived from it (RFC 3079). */
final class MsChapV2 {

    private static final byte[] AUTH_MAGIC_1 = ascii("Magic server to client signing constant");
    private static final byte[] AUTH_MAGIC_2 = ascii("Pad to make it do more than one iteration");
    private static final byte[] KEY_MAGIC_1 = ascii("This is the MPPE Master Key");
    private static final byte[] KEY_MAGIC_2 = ascii("On the client side, this is the send key; "
            + "on the server side, it is the receive key.");
    private static final byte[] KEY_MAGIC_3 = ascii("On the client side, this is the receive key; "
            + "on the server side, it is the send key.");

    final byte[] ntResponse;
    private final byte[] passwordHashHash;
    private final byte[] challengeHash;

    MsChapV2(String user, String password, byte[] serverChallenge, byte[] peerChallenge)
            throws GeneralSecurityException {
        // The domain is sent to the server but is not part of the hash.
        String account = user.substring(user.lastIndexOf('\\') + 1);
        byte[] passwordHash = Md4.digest(password.getBytes(StandardCharsets.UTF_16LE));
        passwordHashHash = Md4.digest(passwordHash);
        challengeHash = Arrays.copyOf(sha1(peerChallenge, serverChallenge,
                account.getBytes(StandardCharsets.UTF_8)), 8);

        byte[] keys = Arrays.copyOf(passwordHash, 21);
        ntResponse = new byte[24];
        for (int i = 0; i < 3; i++) {
            Cipher des = Cipher.getInstance("DES/ECB/NoPadding");
            des.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(desKey(keys, i * 7), "DES"));
            System.arraycopy(des.doFinal(challengeHash), 0, ntResponse, i * 8, 8);
        }
    }

    /** What an honest server answers: proof that it knows the password too. */
    String authenticatorResponse() throws GeneralSecurityException {
        byte[] digest = sha1(sha1(passwordHashHash, ntResponse, AUTH_MAGIC_1), challengeHash, AUTH_MAGIC_2);
        StringBuilder s = new StringBuilder("S=");
        for (byte b : digest) s.append(String.format(Locale.ROOT, "%02X", b));
        return s.toString();
    }

    byte[] clientSendKey() throws GeneralSecurityException {
        return startKey(KEY_MAGIC_2);
    }

    byte[] clientReceiveKey() throws GeneralSecurityException {
        return startKey(KEY_MAGIC_3);
    }

    private byte[] startKey(byte[] magic) throws GeneralSecurityException {
        byte[] masterKey = Arrays.copyOf(sha1(passwordHashHash, ntResponse, KEY_MAGIC_1), 16);
        byte[] pad2 = new byte[40];
        Arrays.fill(pad2, (byte) 0xF2);
        return Arrays.copyOf(sha1(masterKey, new byte[40], magic, pad2), 16);
    }

    /** Spreads 56 bits over 8 bytes; DES ignores the lowest (parity) bits. */
    private static byte[] desKey(byte[] in, int at) {
        long bits = 0;
        for (int i = 0; i < 7; i++) bits = bits << 8 | in[at + i] & 0xFF;
        byte[] out = new byte[8];
        for (int i = 0; i < 8; i++) out[i] = (byte) (bits >> (49 - 7 * i) << 1);
        return out;
    }

    private static byte[] sha1(byte[]... parts) throws GeneralSecurityException {
        MessageDigest d = MessageDigest.getInstance("SHA-1");
        for (byte[] p : parts) d.update(p);
        return d.digest();
    }

    private static byte[] ascii(String s) {
        return s.getBytes(StandardCharsets.US_ASCII);
    }
}
