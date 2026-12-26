package com.tools.myvpnopen.hermit;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Base64;

import com.tools.myvpnopen.data.SecretBox;

import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.PrivateKey;
import java.security.spec.PKCS8EncodedKeySpec;

/** The secret of the app and the key pair of this phone. */
public final class HermitKeys {

    private static final String PUBLIC = "public";
    private static final String PRIVATE = "private";

    static {
        System.loadLibrary("hermit");
    }

    public final byte[] phone;
    private final PrivateKey phoneKey;

    private HermitKeys(byte[] phone, PrivateKey phoneKey) {
        this.phone = phone;
        this.phoneKey = phoneKey;
    }

    private static native byte[] app();

    /** Makes the key pair on first use. Slow: not for the main thread. */
    public static synchronized HermitKeys get(Context c) throws GeneralSecurityException {
        SharedPreferences prefs = c.getSharedPreferences("hermit", Context.MODE_PRIVATE);
        String pub = prefs.getString(PUBLIC, null);
        String key = prefs.getString(PRIVATE, null);
        if (pub != null && key != null) {
            try {
                return new HermitKeys(Base64.decode(pub, Base64.NO_WRAP), KeyFactory.getInstance("EC")
                        .generatePrivate(new PKCS8EncodedKeySpec(Base64.decode(SecretBox.open(key), Base64.NO_WRAP))));
            } catch (GeneralSecurityException | IllegalArgumentException e) {
                // Restored from another phone: this one needs its own.
            }
        }
        KeyPair pair = P256.generate();
        byte[] encoded = P256.encode(pair.getPublic());
        prefs.edit().putString(PUBLIC, Base64.encodeToString(encoded, Base64.NO_WRAP))
                .putString(PRIVATE, SecretBox.seal(Base64.encodeToString(pair.getPrivate().getEncoded(), Base64.NO_WRAP)))
                .commit();
        return new HermitKeys(encoded, pair.getPrivate());
    }

    public String code() throws GeneralSecurityException {
        return PhoneCode.format(phone);
    }

    public static String seal(byte[] content, String password, byte[] phone) throws GeneralSecurityException {
        return HermitBox.seal(content, app(), password, phone);
    }

    public byte[] open(String text, String password) throws HermitBox.BoxException {
        return HermitBox.open(text, app(), password, phone, phoneKey);
    }
}
