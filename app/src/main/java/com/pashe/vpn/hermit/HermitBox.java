package com.pashe.vpn.hermit;

import java.io.ByteArrayOutputStream;
import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.PrivateKey;
import java.security.SecureRandom;
import java.util.Arrays;

import javax.crypto.AEADBadTagException;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * The envelope of a hermit configuration: "pashe://" and, in base64url,
 * <pre>
 * version 1, flags 1, salt 16, iv 12,
 * [password: iterations 4], [one phone: tag 8, sender key 33],
 * AES-256-GCM of the content, with everything before it authenticated
 * </pre>
 * The key is made of the secret of the app, the password and an ECDH agreement with
 * the key of the phone, whichever of the last two were asked for.
 */
public final class HermitBox {

    public enum Problem {NOT_HERMIT, NEWER, DAMAGED, PASSWORD_NEEDED, WRONG_PASSWORD, OTHER_PHONE}

    public static final class BoxException extends Exception {
        public final Problem problem;

        public BoxException(Problem problem) {
            super(problem.name());
            this.problem = problem;
        }
    }

    public static final String PREFIX = "pashe://";
    /** Until version 2.6; what was sold then must still open. */
    private static final String OLD_PREFIX = "hermit://";
    /** Of the text; larger ones are refused unread. */
    public static final int MAX_LENGTH = 1024 * 1024;

    private static final int VERSION = 1;
    private static final int PASSWORD = 1;
    private static final int PHONE = 2;
    private static final int ITERATIONS = 120_000;
    /** A file must not be able to keep the phone busy for minutes. */
    private static final int MAX_ITERATIONS = 1_000_000;
    private static final int TAG_LENGTH = 8;

    private HermitBox() {
    }

    public static boolean isHermit(String text) {
        return prefix(text.trim()) > 0;
    }

    /** Length of what the text starts with; 0 when it is something else. */
    private static int prefix(String text) {
        for (String p : new String[]{PREFIX, OLD_PREFIX}) {
            if (text.regionMatches(true, 0, p, 0, p.length())) return p.length();
        }
        return 0;
    }

    /**
     * @param password empty for none
     * @param phone    the public key of the only phone that may open it, or null
     */
    public static String seal(byte[] content, byte[] appKey, String password, byte[] phone)
            throws GeneralSecurityException {
        SecureRandom random = new SecureRandom();
        byte[] salt = new byte[16];
        byte[] iv = new byte[12];
        random.nextBytes(salt);
        random.nextBytes(iv);
        ByteBuffer head = ByteBuffer.allocate(128);
        head.put((byte) VERSION).put((byte) ((password.isEmpty() ? 0 : PASSWORD) | (phone == null ? 0 : PHONE)))
                .put(salt).put(iv);
        byte[] fromPassword = new byte[32];
        if (!password.isEmpty()) {
            head.putInt(ITERATIONS);
            fromPassword = stretch(password, salt, ITERATIONS);
        }
        byte[] fromPhone = new byte[32];
        if (phone != null) {
            KeyPair sender = P256.generate();
            head.put(tag(phone)).put(P256.encode(sender.getPublic()));
            fromPhone = P256.agree(sender.getPrivate(), phone);
        }
        byte[] header = Arrays.copyOf(head.array(), head.position());
        Cipher c = cipher(Cipher.ENCRYPT_MODE, key(appKey, salt, fromPassword, fromPhone), iv, header);
        byte[] sealed = c.doFinal(content);
        byte[] all = Arrays.copyOf(header, header.length + sealed.length);
        System.arraycopy(sealed, 0, all, header.length, sealed.length);
        return PREFIX + encode(all);
    }

    /**
     * @param password  null when the user has not been asked yet
     * @param phone     public key of this phone
     * @param phoneKey  its private key
     */
    public static byte[] open(String text, byte[] appKey, String password, byte[] phone, PrivateKey phoneKey)
            throws BoxException {
        text = text.trim();
        if (!isHermit(text)) throw new BoxException(Problem.NOT_HERMIT);
        if (text.length() > MAX_LENGTH) throw new BoxException(Problem.DAMAGED);
        boolean hasPassword = false;
        try {
            byte[] all = decode(text.substring(prefix(text)));
            ByteBuffer in = ByteBuffer.wrap(all);
            if (in.get() != VERSION) throw new BoxException(Problem.NEWER);
            int flags = in.get();
            if ((flags & ~(PASSWORD | PHONE)) != 0) throw new BoxException(Problem.NEWER);
            byte[] salt = new byte[16];
            byte[] iv = new byte[12];
            in.get(salt).get(iv);
            hasPassword = (flags & PASSWORD) != 0;
            int iterations = hasPassword ? in.getInt() : 0;
            byte[] fromPhone = new byte[32];
            if ((flags & PHONE) != 0) {
                byte[] tag = new byte[TAG_LENGTH];
                byte[] sender = new byte[P256.LENGTH];
                in.get(tag).get(sender);
                // Before the password: it would be typed in vain.
                if (!Arrays.equals(tag, tag(phone))) throw new BoxException(Problem.OTHER_PHONE);
                fromPhone = P256.agree(phoneKey, sender);
            }
            byte[] fromPassword = new byte[32];
            if (hasPassword) {
                if (iterations < 1 || iterations > MAX_ITERATIONS) throw new BoxException(Problem.DAMAGED);
                if (password == null || password.isEmpty()) throw new BoxException(Problem.PASSWORD_NEEDED);
                fromPassword = stretch(password, salt, iterations);
            }
            int start = in.position();
            Cipher c = cipher(Cipher.DECRYPT_MODE, key(appKey, salt, fromPassword, fromPhone), iv,
                    Arrays.copyOf(all, start));
            return c.doFinal(all, start, all.length - start);
        } catch (AEADBadTagException e) {
            throw new BoxException(hasPassword ? Problem.WRONG_PASSWORD : Problem.DAMAGED);
        } catch (GeneralSecurityException | IllegalArgumentException | BufferUnderflowException e) {
            throw new BoxException(Problem.DAMAGED);
        }
    }

    private static byte[] tag(byte[] phone) throws GeneralSecurityException {
        return Arrays.copyOf(hmac("hermit phone".getBytes(StandardCharsets.UTF_8), phone), TAG_LENGTH);
    }

    private static byte[] key(byte[] appKey, byte[] salt, byte[] password, byte[] phone)
            throws GeneralSecurityException {
        return hmac(appKey, "hermit content 1".getBytes(StandardCharsets.UTF_8), salt, password, phone);
    }

    private static Cipher cipher(int mode, byte[] key, byte[] iv, byte[] header) throws GeneralSecurityException {
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(mode, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, iv));
        c.updateAAD(header);
        return c;
    }

    static byte[] hmac(byte[] key, byte[]... parts) throws GeneralSecurityException {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key, "HmacSHA256"));
        for (byte[] p : parts) mac.update(p);
        return mac.doFinal();
    }

    /** One block of PBKDF2 with HMAC-SHA256, which Android itself only offers from version 8. */
    static byte[] stretch(String password, byte[] salt, int iterations) throws GeneralSecurityException {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(password.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        mac.update(salt);
        byte[] u = mac.doFinal(new byte[]{0, 0, 0, 1});
        byte[] out = u.clone();
        for (int i = 1; i < iterations; i++) {
            u = mac.doFinal(u);
            for (int k = 0; k < out.length; k++) out[k] ^= u[k];
        }
        return out;
    }

    // java.util.Base64 needs Android 8, android.util.Base64 does not exist in unit tests.
    private static final String ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_";

    static String encode(byte[] in) {
        StringBuilder b = new StringBuilder(in.length * 4 / 3 + 4);
        for (int i = 0; i < in.length; i += 3) {
            int left = Math.min(3, in.length - i);
            int v = (in[i] & 255) << 16 | (left > 1 ? (in[i + 1] & 255) << 8 : 0) | (left > 2 ? in[i + 2] & 255 : 0);
            for (int k = 0; k <= left; k++) b.append(ALPHABET.charAt(v >> 18 - 6 * k & 63));
        }
        return b.toString();
    }

    /** Line breaks that a messenger put in are skipped. */
    static byte[] decode(String s) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(s.length() * 3 / 4);
        int bits = 0;
        int count = 0;
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (Character.isWhitespace(ch)) continue;
            int v = ALPHABET.indexOf(ch);
            if (v < 0) throw new IllegalArgumentException("not base64url");
            bits = bits << 6 | v;
            count += 6;
            if (count >= 8) {
                count -= 8;
                out.write(bits >> count);
            }
        }
        return out.toByteArray();
    }
}
