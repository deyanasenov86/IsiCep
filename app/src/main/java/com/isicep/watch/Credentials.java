package com.isicep.watch;

import org.json.JSONObject;

/**
 * Hatırlanan hesap bilgisi. Şifrenin kendisi tutulmaz; Midea girişinin
 * gerçekten kullandığı iki özet (SHA-256 ve MD5(MD5)) tutulur. Bu özetler bu
 * hesap için şifre yerine geçer, bu yüzden yalnızca Keystore ile şifreli
 * kasada saklanır; ama başka sitelerde kullanılan düz şifreyi açığa çıkarmaz.
 */
public final class Credentials {
    public final String email;
    final String sha256;
    final String md5md5;

    Credentials(String email, String sha256, String md5md5) {
        this.email = email;
        this.sha256 = sha256;
        this.md5md5 = md5md5;
    }

    public static Credentials of(String email, String password) throws Exception {
        return new Credentials(email,
                Cloud.hash("SHA-256", password),
                Cloud.hash("MD5", Cloud.hash("MD5", password)));
    }

    JSONObject toJson() throws Exception {
        return new JSONObject().put("email", email).put("sha", sha256).put("md5", md5md5);
    }

    static Credentials fromJson(JSONObject o) {
        if (o == null) return null;
        String e = o.optString("email"), s = o.optString("sha"), m = o.optString("md5");
        if (e.isEmpty() || s.length() != 64 || m.length() != 32) return null;
        return new Credentials(e, s, m);
    }
}
