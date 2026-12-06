package com.isicep.watch;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** AES-GCM kap biçimi: [1][12][iv x12][şifreli metin + etiket]. */
public final class SessionCipher {
    private static final byte[] AAD = "com.isicep.watch/vault/v1".getBytes(StandardCharsets.UTF_8);

    private SessionCipher() {
    }

    public static byte[] open(byte[] blob, SecretKey key) throws Exception {
        if (blob.length < 30 || blob[0] != 1 || blob[1] != 12) {
            throw new IllegalArgumentException("Kayıt biçimi geçersiz.");
        }
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, Arrays.copyOfRange(blob, 2, 14)));
        c.updateAAD(AAD);
        return c.doFinal(blob, 14, blob.length - 14);
    }

    public static byte[] seal(byte[] plain, SecretKey key) throws Exception {
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.ENCRYPT_MODE, key);
        c.updateAAD(AAD);
        byte[] iv = c.getIV();
        byte[] sealed = c.doFinal(plain);
        if (iv.length != 12) {
            throw new IllegalStateException("Şifreleme biçimi desteklenmiyor.");
        }
        byte[] out = new byte[2 + iv.length + sealed.length];
        out[0] = 1;
        out[1] = (byte) iv.length;
        System.arraycopy(iv, 0, out, 2, iv.length);
        System.arraycopy(sealed, 0, out, 2 + iv.length, sealed.length);
        return out;
    }
}
