package com.isicep.watch;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.AtomicFile;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.Arrays;

import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;

/**
 * Şifreli kasa (oturum + hatırlanan hesap) ve şifresiz küçük durum
 * (cihaz listesi önbelleği, son seçilen cihaz).
 *
 * Kasa Android Keystore'daki bir AES anahtarıyla AES-GCM ile şifrelenir,
 * yedeklenmeyen klasöre atomik yazılır ve yazımdan sonra geri okunarak doğrulanır.
 */
final class SecureStore {
    private static final String ALIAS = "IsicepVaultV1";
    private static final String KEYSTORE = "AndroidKeyStore";

    static final class Vault {
        String session;          // Cloud.exportSession() ya da null
        String email = "";       // giriş ekranını doldurmak için
        Credentials credentials; // "Şifreyi hatırla" kapalıysa null

        String encode() throws Exception {
            JSONObject o = new JSONObject().put("schema", 1).put("email", email);
            if (session != null) o.put("session", session);
            if (credentials != null) o.put("credentials", credentials.toJson());
            return o.toString();
        }

        static Vault decode(String text) throws Exception {
            JSONObject o = new JSONObject(text);
            if (o.getInt("schema") != 1) {
                throw new IllegalArgumentException("Kayıt sürümü desteklenmiyor.");
            }
            Vault v = new Vault();
            v.session = o.has("session") ? o.getString("session") : null;
            v.email = o.optString("email");
            v.credentials = Credentials.fromJson(o.optJSONObject("credentials"));
            return v;
        }
    }

    private final SharedPreferences prefs;
    private final AtomicFile file;

    SecureStore(Context context) {
        prefs = context.getSharedPreferences("isicep_state", Context.MODE_PRIVATE);
        file = new AtomicFile(new File(context.getNoBackupFilesDir(), "vault-v1.enc"));
    }

    // ---- anahtar ----

    private SecretKey key(boolean create) throws Exception {
        Exception last = null;
        // Keystore açılışta / kilit değişiminde kısa süreli hata verebiliyor; tekrar dene.
        for (int attempt = 0; attempt < 3; attempt++) {
            try {
                KeyStore ks = KeyStore.getInstance(KEYSTORE);
                ks.load(null);
                if (ks.containsAlias(ALIAS)) {
                    return ((KeyStore.SecretKeyEntry) ks.getEntry(ALIAS, null)).getSecretKey();
                }
                if (!create) {
                    throw new IllegalStateException("Kayıt anahtarı bulunamadı.");
                }
                try {
                    return generate(256);
                } catch (Exception e) {
                    return generate(128);
                }
            } catch (IllegalStateException e) {
                throw e;
            } catch (Exception e) {
                last = e;
                sleep(200L * (attempt + 1));
            }
        }
        throw last;
    }

    private static SecretKey generate(int bits) throws Exception {
        KeyGenerator g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE);
        g.init(new KeyGenParameterSpec.Builder(ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(bits)
                .build());
        return g.generateKey();
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    // ---- kasa ----

    /** Kayıt yoksa null. Okunamıyorsa hata fırlatır; kaydı asla kendiliğinden silmez. */
    synchronized Vault load() throws Exception {
        byte[] blob;
        try {
            blob = file.readFully();
        } catch (FileNotFoundException e) {
            return null;
        }
        Exception last = null;
        for (int attempt = 0; attempt < 3; attempt++) {
            try {
                return Vault.decode(new String(SessionCipher.open(blob, key(false)), StandardCharsets.UTF_8));
            } catch (IllegalArgumentException | IllegalStateException | JSONException e) {
                throw e; // biçim bozuk / anahtar yok: tekrar denemek işe yaramaz
            } catch (Exception e) {
                last = e;
                sleep(250L * (attempt + 1));
            }
        }
        throw last;
    }

    synchronized void save(Vault vault) throws Exception {
        try {
            byte[] plain = vault.encode().getBytes(StandardCharsets.UTF_8);
            SecretKey k = key(true);
            byte[] sealed = SessionCipher.seal(plain, k);
            if (!Arrays.equals(plain, SessionCipher.open(sealed, k))) {
                throw new IOException("Şifreleme doğrulanamadı.");
            }
            FileOutputStream out = null;
            try {
                out = file.startWrite();
                out.write(sealed);
                file.finishWrite(out);
            } catch (Exception e) {
                if (out != null) file.failWrite(out);
                throw e;
            }
            if (!Arrays.equals(plain, SessionCipher.open(file.readFully(), k))) {
                throw new IOException("Kayıt geri okunamadı.");
            }
            if (!prefs.edit().putBoolean("saved_before", true).remove("save_error").commit()) {
                throw new IOException("Kayıt durumu yazılamadı.");
            }
        } catch (Exception e) {
            prefs.edit().putString("save_error", safeError(e)).commit();
            throw e;
        }
    }

    /** Kasa, anahtar ve önbellek dahil her şeyi siler (çıkış). */
    synchronized void clear() {
        file.delete();
        prefs.edit().clear().commit();
        try {
            KeyStore ks = KeyStore.getInstance(KEYSTORE);
            ks.load(null);
            ks.deleteEntry(ALIAS);
        } catch (Exception ignored) {
        }
    }

    synchronized String missingNotice() {
        String err = prefs.getString("save_error", null);
        if (err != null) {
            return "Önceki girişte kayıt yapılamadı (" + err + "). Yeniden giriş yapıp kayıt sonucunu kontrol et.";
        }
        if (prefs.getBoolean("saved_before", false)) {
            return "Kayıtlı oturum dosyası bulunamadı. Yeniden giriş gerekiyor.";
        }
        return "";
    }

    static String safeError(Exception e) {
        Throwable t = e;
        for (int i = 0; i < 4 && t.getCause() != null; i++) {
            t = t.getCause();
        }
        return t.getClass().getSimpleName().replaceAll("[^A-Za-z0-9_]", "");
    }

    // ---- şifresiz önbellek ----

    synchronized void bindDeviceCache(String uid) {
        if (uid == null || uid.isEmpty()) throw new IllegalArgumentException("Hesap kimliği eksik.");
        if (!uid.equals(prefs.getString("device_owner", null))) {
            if (!prefs.edit().remove("devices").remove("devices_at")
                    .remove("selected_id").remove("selected_name")
                    .putString("device_owner", uid).commit()) {
                throw new IllegalStateException("Cihaz listesi kaydedilemedi.");
            }
        }
    }

    synchronized void saveDevices(JSONArray list) {
        JSONArray slim = new JSONArray();
        for (int i = 0; i < list.length(); i++) {
            JSONObject d = list.optJSONObject(i);
            if (d == null) continue;
            try {
                slim.put(new JSONObject()
                        .put("id", d.optString("id"))
                        .put("name", d.optString("name", "Isı pompası"))
                        .put("type", d.optString("type")));
            } catch (JSONException ignored) {
            }
        }
        prefs.edit().putString("devices", slim.toString())
                .putLong("devices_at", System.currentTimeMillis()).apply();
    }

    synchronized JSONArray cachedDevices() {
        String s = prefs.getString("devices", null);
        if (s == null) return null;
        try {
            return new JSONArray(s);
        } catch (JSONException e) {
            return null;
        }
    }

    synchronized void select(String id, String name) {
        SharedPreferences.Editor e = prefs.edit();
        if (id == null) {
            e.remove("selected_id").remove("selected_name");
        } else {
            e.putString("selected_id", id).putString("selected_name", name);
        }
        e.apply();
    }

    synchronized String selectedId() {
        return prefs.getString("selected_id", null);
    }

    synchronized String selectedName() {
        return prefs.getString("selected_name", "Isı pompası");
    }
}
