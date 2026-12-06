package com.isicep.watch;

import java.io.IOException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class CloudError extends IOException {
    private static final long serialVersionUID = 1;

    public final int code;
    public final String path;
    public final String operation;

    public CloudError(String path, int code, String detail) {
        super(label(path) + "\nHata kodu: " + code + "\n" + reason(code) + safeDetail(detail));
        this.code = code;
        this.path = path;
        this.operation = label(path);
    }

    static String label(String path) {
        if (path.equals("/mj/user/login")) return "Hesap girişi";
        if (path.equals("/v1/user/login/id/get")) return "Hesap doğrulama";
        if (path.contains("route")) return "Hesap bölgesini bulma";
        if (path.equals("/v1/appliance/user/list/get")) return "Cihaz listesini alma";
        if (path.equals("/v1/appliance/transparent/send")) return "Pompayla iletişim";
        return "Hesap sunucusuyla iletişim";
    }

    static String reason(int code) {
        switch (code) {
            case 3101:
            case 3102:
                return "Hesap veya parola doğrulaması reddedildi.";
            case 3106:
            case 3144:
                return "Sunucu oturumu geçersiz kıldı.";
            case 7610:
                return "Çok sayıda giriş denemesi nedeniyle hesap geçici olarak kilitlenmiş olabilir.";
            case 9999:
                return "Sunucu isteği tamamlayamadı.";
            case 40002:
                return "Sunucu oturumu kabul etmedi.";
            case 65027:
                return "Sunucu eşzamanlı oturum sınırı bildirdi.";
            default:
                return "İşlem sunucu tarafından tamamlanamadı.";
        }
    }

    static String safeDetail(String detail) {
        if (detail == null) return "";
        Matcher m = Pattern.compile("Unrecognized field \"([A-Za-z][A-Za-z0-9_]{0,40})\"").matcher(detail);
        return m.find() ? "\nSunucunun kabul etmediği alan: " + m.group(1) : "";
    }

    /** Hesap bilgisi reddedildi: kayıtlı şifreyle tekrar denemek işe yaramaz. */
    public boolean credentialsRejected() {
        return code == 3101 || code == 3102;
    }

    /** Hesap kilidi: giriş denemesi durumu kötüleştirir. */
    public boolean lockedOut() {
        return code == 7610;
    }

    /** Oturum düşmüş görünüyor; giriş yapılmadan işlem tamamlanamaz. */
    public boolean sessionExpired() {
        return code == 3106 || code == 3144 || code == 40002 || code == 65027;
    }

    /** Taze bir girişle aynı işlemi bir kez daha denemeye değer mi? */
    public boolean worthRelogin() {
        return !credentialsRejected() && !lockedOut() && !path.equals("/mj/user/login");
    }
}
