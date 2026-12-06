package com.isicep.watch;

import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigInteger;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;
import java.util.UUID;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import javax.net.ssl.HttpsURLConnection;

/** Midea MSmartHome bulut istemcisi (midea-local protokolü). 0.5 ile aynı istekler. */
public final class Cloud {
    static final String APP = "1010";
    static final String KEY = "ac21b9f9cbfe4ca5a88562ef25e2b768";
    static final String IOT = new String(new BigInteger("7882822598523843940").toByteArray(), StandardCharsets.US_ASCII);
    static final String HMAC = new String(new BigInteger("117390035944627627450677220413733956185864939010425").toByteArray(), StandardCharsets.US_ASCII);

    String access;
    byte[] aesIv;
    byte[] aesKey;
    String base = "https://mp-prod.appsmb.com/mas/v5/app/proxy?alias=";
    String device;
    String uid;

    // ---- yardımcılar ----

    static byte[] crypt(int mode, byte[] data, byte[] key, byte[] iv) throws Exception {
        Cipher c = Cipher.getInstance("AES/CBC/PKCS5Padding");
        c.init(mode, new SecretKeySpec(key, "AES"), new IvParameterSpec(iv));
        return c.doFinal(data);
    }

    static byte[] decrypt(String hex, byte[] key, byte[] iv) throws Exception {
        return crypt(Cipher.DECRYPT_MODE, unhex(hex), key, iv);
    }

    static String hash(String algorithm, String text) throws Exception {
        return hex(MessageDigest.getInstance(algorithm).digest(utf(text)));
    }

    static String hex(byte[] data) {
        StringBuilder sb = new StringBuilder(data.length * 2);
        for (byte b : data) {
            sb.append(String.format(Locale.US, "%02x", b & 0xFF));
        }
        return sb.toString();
    }

    static byte[] unhex(String hex) {
        if ((hex.length() & 1) != 0) {
            throw new IllegalArgumentException("Şifreli yanıt geçersiz.");
        }
        byte[] out = new byte[hex.length() / 2];
        for (int i = 0; i < out.length; i++) {
            out[i] = (byte) Integer.parseInt(hex.substring(i * 2, i * 2 + 2), 16);
        }
        return out;
    }

    static byte[] utf(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    // ---- oturum ----

    public boolean hasSession() {
        return uid != null && !uid.isEmpty()
                && access != null && !access.isEmpty()
                && aesKey != null && aesIv != null;
    }

    public String exportSession() throws Exception {
        if (!hasSession()) {
            throw new IllegalStateException("Açık oturum yok.");
        }
        return new JSONObject()
                .put("schema", 1)
                .put("base", base)
                .put("uid", uid)
                .put("access", access)
                .put("device", device)
                .put("aesKey", hex(aesKey))
                .put("aesIv", hex(aesIv))
                .toString();
    }

    public static Cloud restoreSession(String json) throws Exception {
        JSONObject o = new JSONObject(json);
        if (o.getInt("schema") != 1) {
            throw new IllegalArgumentException("Oturum sürümü desteklenmiyor.");
        }
        Cloud c = new Cloud();
        c.route(new JSONObject().put("masUrl", o.getString("base")));
        c.uid = o.getString("uid");
        c.access = o.getString("access");
        c.device = o.getString("device");
        c.aesKey = unhex(o.getString("aesKey"));
        c.aesIv = unhex(o.getString("aesIv"));
        int k = c.aesKey.length;
        if (!c.hasSession() || c.device.isEmpty() || c.aesIv.length != 16 || (k != 16 && k != 24 && k != 32)) {
            throw new IllegalArgumentException("Kayıtlı oturum eksik veya bozuk.");
        }
        return c;
    }

    // ---- HTTP ----

    JSONObject general() throws Exception {
        SimpleDateFormat f = new SimpleDateFormat("yyyyMMddHHmmss", Locale.US);
        f.setTimeZone(TimeZone.getTimeZone("UTC"));
        JSONObject o = new JSONObject();
        o.put("src", APP);
        o.put("format", "2");
        o.put("stamp", f.format(new Date()));
        o.put("platformId", "1");
        o.put("deviceId", device);
        o.put("reqId", UUID.randomUUID().toString().replace("-", ""));
        o.put("uid", uid != null ? uid : JSONObject.NULL);
        o.put("clientType", "1");
        o.put("appId", APP);
        o.put("language", "en_US");
        return o;
    }

    JSONObject api(String path, JSONObject body) throws Exception {
        if (!body.has("reqId")) {
            body.put("reqId", UUID.randomUUID().toString().replace("-", ""));
        }
        if (!body.has("stamp")) {
            body.put("stamp", general().getString("stamp"));
        }
        String payload = body.toString();
        String random = Long.toString(System.currentTimeMillis() / 1000);
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(utf(HMAC), "HmacSHA256"));

        HttpsURLConnection http = (HttpsURLConnection) new URL(base + path).openConnection();
        try {
            http.setInstanceFollowRedirects(false);
            http.setConnectTimeout(15000);
            http.setReadTimeout(20000);
            http.setRequestMethod("POST");
            http.setDoOutput(true);
            http.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            http.setRequestProperty("secretVersion", "1");
            http.setRequestProperty("sign", hex(mac.doFinal(utf(IOT + payload + random))));
            http.setRequestProperty("random", random);
            http.setRequestProperty("x-recipe-app", APP);
            http.setRequestProperty("authorization", "Basic "
                    + Base64.encodeToString(utf(KEY + ":" + IOT), Base64.NO_WRAP));
            if (uid != null) http.setRequestProperty("uid", uid);
            if (access != null) http.setRequestProperty("accessToken", access);

            try (OutputStream out = http.getOutputStream()) {
                out.write(utf(payload));
            }
            if (http.getResponseCode() != 200) {
                throw new IOException("Sunucu HTTP " + http.getResponseCode() + " yanıtını verdi.");
            }
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            try (InputStream in = http.getInputStream()) {
                byte[] chunk = new byte[4096];
                int n;
                while ((n = in.read(chunk)) != -1) {
                    buf.write(chunk, 0, n);
                    if (buf.size() > 1024 * 1024) {
                        throw new IOException("Yanıt çok büyük.");
                    }
                }
            }
            JSONObject reply = new JSONObject(new String(buf.toByteArray(), StandardCharsets.UTF_8));
            int code = reply.optInt("code", -1);
            if (code != 0) {
                throw new CloudError(path, code, reply.optString("msg", ""));
            }
            return reply.getJSONObject("data");
        } finally {
            http.disconnect();
        }
    }

    void route(JSONObject o) throws Exception {
        String url = o.optString("masUrl");
        if (url.isEmpty()) return;
        URL u = new URL(url);
        if (!"https".equals(u.getProtocol())
                || !u.getHost().endsWith(".appsmb.com")
                || (u.getPort() != -1 && u.getPort() != 443)
                || u.getUserInfo() != null) {
            throw new IOException("Beklenmeyen hesap bölgesi adresi.");
        }
        base = url;
    }

    // ---- giriş ----

    /**
     * Giriş. Şifrenin kendisi değil, ondan türetilen iki özet kullanılır
     * (bkz. {@link Credentials}); böylece şifre düz metin olarak saklanmaz.
     */
    public void login(Credentials cr) throws Exception {
        String email = cr.email;
        device = hash("SHA-256", "Hello, " + email + "!").substring(0, 16);
        String k = hash("SHA-256", KEY);
        byte[] key = utf(k.substring(0, 16));
        byte[] iv = utf(k.substring(16, 32));

        JSONObject r = general();
        r.put("clientType", 8);
        r.put("clientSrc", 8);
        r.put("userType", "0");
        r.put("userName", hex(crypt(Cipher.ENCRYPT_MODE, utf(email), key, iv)));
        try {
            route(api("/v1/unitcenter/router/user/name", r));
        } catch (Exception first) {
            JSONObject alt = general();
            alt.put("userType", "0");
            alt.put("userName", email);
            route(api("/v1/multicloud/platform/user/route", alt));
        }

        JSONObject idReq = general();
        idReq.put("loginAccount", email);
        String loginId = api("/v1/user/login/id/get", idReq).getString("loginId");

        JSONObject iot = general();
        iot.remove("uid");
        iot.put("loginAccount", email);
        iot.put("password", hash("SHA-256", loginId + cr.sha256 + KEY));
        iot.put("iampwd", hash("SHA-256", loginId + cr.md5md5 + KEY));

        JSONObject req = new JSONObject();
        req.put("iotData", iot);
        req.put("data", new JSONObject()
                .put("appKey", KEY)
                .put("deviceId", device)
                .put("platform", "2"));
        req.put("stamp", iot.getString("stamp"));

        JSONObject res = api("/mj/user/login", req);
        uid = res.getString("uid");
        access = res.getJSONObject("mdata").getString("accessToken");
        aesKey = decrypt(res.getString("accessToken"), key, iv);
        aesIv = decrypt(res.getString("randomData"), key, iv);
    }

    // ---- cihaz ----

    public JSONArray devices() throws Exception {
        return api("/v1/appliance/user/list/get", general()).getJSONArray("list");
    }

    JSONObject commandData(String appliance, byte[] frame) throws Exception {
        JSONObject g = general();
        JSONObject o = new JSONObject();
        for (String k : new String[]{"reqId", "stamp", "clientType", "appId", "format", "deviceId"}) {
            o.put(k, g.get(k));
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < frame.length; i++) {
            if (i > 0) sb.append(',');
            sb.append(frame[i]);
        }
        o.put("applianceCode", appliance);
        o.put("order", hex(crypt(Cipher.ENCRYPT_MODE, utf(sb.toString()), aesKey, aesIv)).toUpperCase(Locale.US));
        o.put("timestamp", "true");
        o.put("isFull", "false");
        return o;
    }

    public byte[] send(String appliance, byte[] frame) throws Exception {
        String reply = new String(
                decrypt(api("/v1/appliance/transparent/send", commandData(appliance, frame)).getString("reply"), aesKey, aesIv),
                StandardCharsets.UTF_8);
        String[] parts = reply.trim().split(",");
        if (parts.length > 512) {
            throw new IOException("Beklenmeyen cihaz yanıtı.");
        }
        byte[] out = new byte[parts.length];
        for (int i = 0; i < parts.length; i++) {
            int v = Integer.parseInt(parts[i].trim());
            if (v < -128 || v > 255) {
                throw new IOException("Cihaz yanıtı geçersiz.");
            }
            out[i] = (byte) v;
        }
        return out;
    }

    public Protocol.State query(String appliance) throws Exception {
        return Protocol.parse(send(appliance, Protocol.frame(3, 1, new byte[0])));
    }
}
