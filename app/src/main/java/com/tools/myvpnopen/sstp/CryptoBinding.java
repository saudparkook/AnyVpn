package com.tools.myvpnopen.sstp;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Builds the Call Connected message, which ties the PPP login to this very TLS
 * connection so that nobody in between can relay it. [MS-SSTP] 2.2.11, 3.2.5.2.
 */
final class CryptoBinding {

    static final int SHA1 = 1;
    static final int SHA256 = 2;

    private static final int MAC_OFFSET = 80;
    private static final byte[] SEED = "SSTP inner method derived CMK".getBytes(StandardCharsets.US_ASCII);

    private CryptoBinding() {
    }

    /**
     * @param hashes what the server supports, as a bit mask
     * @param hlak   32 bytes from the PPP authentication, zeros when it has no keys
     */
    static byte[] callConnected(int hashes, byte[] nonce, byte[] certificate, byte[] hlak)
            throws GeneralSecurityException, SstpException {
        boolean sha256 = (hashes & SHA256) != 0;
        if (!sha256 && (hashes & SHA1) == 0) throw new SstpException("server offers no known binding hash");

        ByteBuffer m = ByteBuffer.allocate(112);
        m.put((byte) 0x10).put((byte) 1).putShort((short) 112);
        m.putShort((short) SstpSession.CALL_CONNECTED).putShort((short) 1);
        m.put((byte) 0).put((byte) SstpSession.ATTR_CRYPTO_BINDING).putShort((short) 104);
        m.putInt(sha256 ? SHA256 : SHA1);
        m.put(nonce, 0, 32);
        m.put(MessageDigest.getInstance(sha256 ? "SHA-256" : "SHA-1").digest(certificate));

        // The fields for the MAC, and the padding after shorter hashes, are
        // still zero here, as the MAC computation demands.
        String hmac = sha256 ? "HmacSHA256" : "HmacSHA1";
        int size = sha256 ? 32 : 20;
        byte[] cmk = hmac(hmac, hlak, SEED, new byte[]{(byte) size, 0, 1});
        byte[] mac = hmac(hmac, cmk, m.array());
        System.arraycopy(mac, 0, m.array(), MAC_OFFSET, size);
        return m.array();
    }

    private static byte[] hmac(String algorithm, byte[] key, byte[]... parts) throws GeneralSecurityException {
        Mac mac = Mac.getInstance(algorithm);
        mac.init(new SecretKeySpec(key, algorithm));
        for (byte[] p : parts) mac.update(p);
        return mac.doFinal();
    }
}
