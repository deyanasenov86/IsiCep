package com.isicep.watch;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Bundle;
import android.text.InputType;
import android.text.method.PasswordTransformationMethod;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class MainActivity extends Activity {
    static final String VERSION = "0.7";

    /** Aynı hata için arka arkaya giriş yapıp hesabı kilitletmemek için en kısa aralık. */
    static final long RELOGIN_COOLDOWN_MS = 60_000;

    static final int LOADING = 0, LOGIN = 1, DEVICES = 2, CONTROL = 3, SESSION = 4, OTHER = 5;

    final int BG = Color.rgb(9, 18, 17);
    final int FG = Color.rgb(237, 248, 243);
    final int GREEN = Color.rgb(116, 232, 179);
    final int MUTED = Color.rgb(157, 179, 169);
    final int DARK = Color.rgb(29, 46, 40);

    final ExecutorService worker = Executors.newSingleThreadExecutor();

    SecureStore store;
    volatile Cloud cloud;
    volatile Credentials creds;
    volatile String savedEmail = "";
    static long lastRelogin = -RELOGIN_COOLDOWN_MS;
    volatile JSONArray cache;
    volatile String sessionNotice = "";

    boolean busy;
    int screen = LOADING;
    String selected;
    String name;
    Protocol.State state;
    Double pending;

    LinearLayout page;
    TextView info;
    EditText email;
    EditText pass;
    int width;
    float scale;

    interface Job {
        void run() throws Exception;
    }

    interface Op<T> {
        T run(Cloud c) throws Exception;
    }

    /** Kayıtlı oturum da hatırlanan şifre de yok. */
    static final class NeedLogin extends Exception {
        NeedLogin() {
            super("Oturum sona erdi. Yeniden giriş yap.");
        }
    }

    // =====================================================================
    // Yaşam döngüsü
    // =====================================================================

    @Override
    public void onCreate(Bundle saved) {
        super.onCreate(saved);
        getWindow().setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE);
        width = getResources().getDisplayMetrics().widthPixels;
        scale = width / 466f;
        store = new SecureStore(this);
        startup();
    }

    @Override
    protected void onDestroy() {
        worker.shutdownNow();
        cloud = null;
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (busy) return;
        if (screen == CONTROL) {
            backToDevices();
        } else {
            finish();
        }
    }

    // =====================================================================
    // Oturum: açılış, giriş, otomatik yeniden giriş
    // =====================================================================

    void startup() {
        screen = LOADING;
        base("Bağlanılıyor");
        info = text("Kayıtlı oturum kontrol ediliyor…", 20, MUTED);
        task(() -> {
            SecureStore.Vault v;
            try {
                v = store.load();
            } catch (Exception e) {
                String why = SecureStore.safeError(e);
                ui(() -> storageErrorPage(why));
                return;
            }
            if (v == null) {
                String notice = store.missingNotice();
                ui(() -> loginPage(notice));
                return;
            }
            savedEmail = v.email;
            creds = v.credentials;
            try {
                cloud = v.session != null ? Cloud.restoreSession(v.session) : null;
            } catch (IllegalArgumentException | JSONException e) {
                cloud = null;
            }
            if (cloud == null && creds == null) {
                // Oturum hiç kaydedilmediyse ("Oturumumu açık tut" kapalı) uyarı göstermeden giriş ekranı.
                String notice = v.session != null ? "Kayıtlı oturum geçersiz. Yeniden giriş yap." : "";
                ui(() -> loginPage(notice));
                return;
            }
            if (cloud == null) cloud = relogin(null);
            store.bindDeviceCache(cloud.uid);
            cache = store.cachedDevices();
            String sel = store.selectedId();
            if (sel != null) {
                // Son kullanılan pompayı doğrudan aç: liste isteğine gerek yok.
                String nm = store.selectedName();
                Protocol.State s = authed(c -> c.query(sel));
                ui(() -> {
                    selected = sel;
                    name = nm;
                    state = s;
                    pending = null;
                    controlPage();
                });
            } else if (cache != null) {
                JSONArray list = cache;
                ui(() -> devicesPage(list, ""));
            } else {
                JSONArray list = authed(Cloud::devices);
                store.saveDevices(list);
                cache = list;
                ui(() -> devicesPage(list, ""));
            }
        });
    }

    /**
     * Bulut işlemini çalıştırır. Sunucu oturumu reddederse ve şifre hatırlanıyorsa
     * sessizce yeniden giriş yapar ve işlemi bir kez daha dener.
     */
    <T> T authed(Op<T> op) throws Exception {
        Cloud c = cloud;
        if (c == null || !c.hasSession()) {
            c = relogin(null);
        }
        try {
            return op.run(c);
        } catch (CloudError e) {
            if (creds == null || !e.worthRelogin()) {
                throw e;
            }
            return op.run(relogin(e));
        }
    }

    Cloud relogin(CloudError cause) throws Exception {
        Credentials cr = creds;
        if (cr == null) {
            if (cause != null) throw cause;
            throw new NeedLogin();
        }
        synchronized (MainActivity.class) {
            long now = android.os.SystemClock.elapsedRealtime();
            if (now - lastRelogin < RELOGIN_COOLDOWN_MS) {
                if (cause != null) throw cause;
                throw new IllegalStateException("Yeniden giriş için bir dakika bekle.");
            }
            lastRelogin = now;
        }
        Cloud c = new Cloud();
        c.login(cr);
        cloud = c;
        persist();
        return c;
    }

    /** Kasayı güncel oturum ve hatırlanan hesapla yeniden yazar. Arka plan iş parçacığında çağrılır. */
    void persist() {
        try {
            SecureStore.Vault v = new SecureStore.Vault();
            Cloud c = cloud;
            // "Oturumumu açık tut" kapalıysa (creds == null) oturum yalnızca uygulama açıkken bellekte kalır.
            v.session = creds != null && c != null && c.hasSession() ? c.exportSession() : null;
            v.email = savedEmail;
            v.credentials = creds;
            store.save(v);
            sessionNotice = "";
        } catch (Exception e) {
            sessionNotice = "\nKayıt yapılamadı: " + SecureStore.safeError(e)
                    + ". Uygulama kapanınca yeniden giriş gerekebilir.";
        }
    }

    void login(boolean remember) {
        String mail = email.getText().toString().trim();
        String pw = pass.getText().toString();
        if (mail.isEmpty() || pw.isEmpty()) {
            message("E-posta ve şifreyi gir.");
            return;
        }
        pass.setText("");
        cloud = null;
        creds = null;
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(pass.getWindowToken(), 0);
        info.setText("Hesaba bağlanılıyor…");
        task(() -> {
            Credentials cr = Credentials.of(mail, pw);
            Cloud c = new Cloud();
            c.login(cr);
            cloud = c;
            savedEmail = mail;
            creds = remember ? cr : null;
            store.bindDeviceCache(c.uid);
            cache = store.cachedDevices();
            persist();
            store.select(null, null);
            JSONArray list = c.devices();
            store.saveDevices(list);
            cache = list;
            ui(() -> devicesPage(list, ""));
        });
    }

    void logout() {
        store.clear();
        cloud = null;
        creds = null;
        cache = null;
        sessionNotice = "";
        state = null;
        pending = null;
        selected = null;
        loginPage("");
    }

    /** Kayıtlı şifre reddedildi (ör. şifre değişti): hatırlanan bilgiyi unut. */
    void forgetCredentials(String notice) {
        creds = null;
        cloud = null;
        state = null;
        pending = null;
        task(() -> {
            persist();
            ui(() -> loginPage(notice));
        });
    }

    // =====================================================================
    // Arka plan işleri ve hata yönetimi
    // =====================================================================

    void ui(Runnable r) {
        runOnUiThread(r);
    }

    void task(Job job) {
        if (busy) return;
        busy = true;
        worker.execute(() -> {
            Exception failure = null;
            try {
                job.run();
            } catch (Exception e) {
                failure = e;
            }
            Exception e = failure;
            // busy her zaman hata işleyicisinden ÖNCE bırakılır; işleyici yeni iş başlatabilir.
            ui(() -> {
                busy = false;
                if (e != null) onError(e, describe(e));
            });
        });
    }

    static String describe(Exception e) {
        if (e instanceof SocketTimeoutException) {
            return "Bağlantı zaman aşımına uğradı. Saatin internetini kontrol et.";
        }
        if (e instanceof UnknownHostException) {
            return "Sunucuya ulaşılamadı. İnternet bağlantısını kontrol et.";
        }
        return e.getMessage() != null ? e.getMessage() : "Bağlantı tamamlanamadı.";
    }

    void onError(Exception e, String msg) {
        if (e instanceof NeedLogin) {
            loginPage(msg);
            return;
        }
        if (e instanceof CloudError) {
            CloudError ce = (CloudError) e;
            if (ce.credentialsRejected() && creds != null) {
                forgetCredentials("Kayıtlı şifre kabul edilmedi. Şifre değiştiyse yeniden giriş yap.");
                message(msg);
                return;
            }
            if (ce.sessionExpired() && creds == null) {
                cloud = null;
                state = null;
                pending = null;
                task(() -> {
                    persist(); // oturumu kasadan çıkar, e-posta kalsın
                    ui(() -> loginPage("Sunucu oturumu geçersiz kıldı. Yeniden giriş yap."));
                });
                message(msg);
                return;
            }
        }
        boolean hasSession = cloud != null && cloud.hasSession();
        if ((screen == LOADING || screen == LOGIN) && (hasSession || creds != null)) {
            JSONArray list = cache;
            if (list != null) {
                devicesPage(list, "\nSon kayıtlı liste gösteriliyor.");
            } else {
                sessionPage();
            }
        } else if (screen == LOADING) {
            loginPage("");
        } else if (info != null && screen != LOGIN) {
            info.setText("İşlem tamamlanmadı. Durumu yenileyerek kontrol et.");
        }
        message(msg);
    }

    // =====================================================================
    // Sayfalar
    // =====================================================================

    void loginPage(String notice) {
        screen = LOGIN;
        state = null;
        base("Isı pompası · " + VERSION);
        text("Hesabınla saatten giriş yap", 23, FG);
        email = new EditText(this);
        email.setSingleLine(true);
        email.setHint("Hesap e-postası");
        email.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS);
        if (savedEmail != null) email.setText(savedEmail);
        field(email);
        pass = new EditText(this);
        pass.setSingleLine(true);
        pass.setHint("Şifre");
        pass.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        field(pass);

        CheckBox show = checkbox("Şifreyi göster", false);
        show.setOnCheckedChangeListener((b, checked) -> {
            int pos = pass.getSelectionStart();
            pass.setTransformationMethod(checked ? null : PasswordTransformationMethod.getInstance());
            pass.setSelection(Math.max(0, Math.min(pos, pass.length())));
        });
        CheckBox remember = checkbox("Oturumumu açık tut", true);

        button("Giriş yap", true, () -> login(remember.isChecked()));
        info = text(notice == null ? "" : notice, 18, MUTED);
        text("Bilgiler doğrudan üreticinin hesap sunucusuna gönderilir. "
                + "\"Oturumumu açık tut\" açıksa yeniden giriş bilgileri bu saatte şifreli saklanır "
                + "ve oturum düşerse otomatik yeniden giriş yapılır. Kapalıysa uygulama kapanınca yeniden giriş gerekir. "
                + "Telefon gerekmez; saatin internete bağlı olmalı.", 17, MUTED);
        button("Hakkında", false, this::about);
    }

    void devicesPage(JSONArray list, String notice) {
        screen = DEVICES;
        state = null;
        base("Cihazını seç");
        int count = 0;
        for (int i = 0; i < list.length(); i++) {
            JSONObject d = list.optJSONObject(i);
            if (d == null) continue;
            String type = d.optString("type").toLowerCase(Locale.US).replace("0x", "");
            if (!type.equals("c3")) continue;
            count++;
            String id = d.optString("id");
            String nm = d.optString("name", "Isı pompası");
            button(nm, true, () -> openDevice(id, nm));
        }
        info = text(count == 0
                ? "Bu hesapta C3 ısı pompası bulunamadı."
                : "Cihaza dokunarak güncel durumu al." + notice + sessionNotice, 19, MUTED);
        button("Listeyi yenile", false, this::refreshDevices);
        storageStatus();
        button("Çıkış yap", false, this::confirmLogout);
    }

    void sessionPage() {
        screen = SESSION;
        base("Hesap oturumu açık");
        info = text("Cihaz listesi yüklenemedi. Oturumun korunuyor." + sessionNotice, 21, MUTED);
        button("Cihazları tekrar getir", true, this::refreshDevices);
        storageStatus();
        button("Çıkış yap", false, this::confirmLogout);
    }

    void storageErrorPage(String why) {
        screen = OTHER;
        base("Kayıt okunamadı");
        info = text("Kayıt silinmedi. Hata: " + why, 20, MUTED);
        button("Tekrar dene", true, this::startup);
        button("Kaydı sıfırla ve giriş yap", false, () -> confirm("Kayıtlı bilgiler silinsin mi?", () -> {
            store.clear();
            loginPage("");
        }));
    }

    void controlPage() {
        screen = CONTROL;
        base(name);
        text(state.roomMode ? "Hedef oda sıcaklığı" : "Hedef su sıcaklığı", 21, MUTED);
        double shown = pending != null ? pending : state.target();
        TextView temp = text(temperature(shown) + "°C", 65, FG);
        temp.setTypeface(null, Typeface.BOLD);

        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER);
        page.addView(row);
        for (int dir : new int[]{-1, 1}) {
            TextView b = actionLabel(dir < 0 ? "−" : "+", 36, GREEN, DARK);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(px(125), LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.setMargins(px(7), 0, px(7), 0);
            row.addView(b, lp);
            b.setOnClickListener(v -> step(dir, temp));
        }

        button("Sıcaklığı uygula", true, () -> {
            if (pending == null) {
                message("Önce + veya − ile sıcaklığı seç.");
                return;
            }
            double t = pending;
            confirm("Hedef " + temperature(t) + "°C olsun mu?", () -> write(null, t, null));
        });
        boolean on = state.power();
        button(on ? "Isıtma devresini kapat" : "Isıtma devresini aç", false,
                () -> confirm(on ? "Bölge 1 kapatılsın mı?" : "Bölge 1 açılsın mı?", () -> write(!on, null, null)));
        info = text("Cihazdan okundu · " + (on ? "Açık" : "Kapalı"), 18, MUTED);
        String mode = state.mode == 3 ? "Isıtma" : state.mode == 2 ? "Soğutma" : "Diğer";
        text("Mod: " + mode + (state.error != 0 ? "\nHata kodu: " + state.error : ""), 20, FG);
        if ((state.capabilities & 3) == 3) {
            button("Çalışma modu", false, this::chooseMode);
        }
        button("Durumu yenile", false, this::refresh);
        button("Cihaz listesi", false, this::backToDevices);
        storageStatus();
        button("Çıkış yap", false, this::confirmLogout);
    }

    void storageStatus() {
        if (!sessionNotice.isEmpty()) {
            text(sessionNotice.trim(), 18, MUTED);
            button("Yeniden kaydet", false, () -> task(() -> {
                persist();
                String n = sessionNotice;
                ui(() -> message(n.isEmpty() ? "Kayıt tamamlandı." : n.trim()));
            }));
        } else if (creds != null) {
            text("Hesap bu saatte şifreli saklanıyor. Oturum düşerse otomatik yeniden giriş yapılır.", 18, MUTED);
        } else {
            text("Oturum bu saate şifreli kaydedildi. Şifre hatırlanmıyor.", 18, MUTED);
        }
    }

    // =====================================================================
    // Eylemler
    // =====================================================================

    void openDevice(String id, String nm) {
        selected = id;
        name = nm;
        pending = null;
        store.select(id, nm);
        task(() -> {
            Protocol.State s = authed(c -> c.query(id));
            ui(() -> {
                state = s;
                controlPage();
            });
        });
    }

    void backToDevices() {
        store.select(null, null);
        state = null;
        pending = null;
        JSONArray list = cache;
        if (list != null) {
            devicesPage(list, "");
        } else {
            screen = SESSION;
            refreshDevices();
        }
    }

    void refreshDevices() {
        task(() -> {
            JSONArray list = authed(Cloud::devices);
            store.saveDevices(list);
            cache = list;
            ui(() -> devicesPage(list, ""));
        });
    }

    void refresh() {
        String id = selected;
        task(() -> {
            Protocol.State s = authed(c -> c.query(id));
            ui(() -> {
                state = s;
                pending = null;
                controlPage();
            });
        });
    }

    void step(int dir, TextView temp) {
        if (busy) return;
        double current = pending != null ? pending : state.target();
        double next = current + dir * (state.roomMode ? 0.5 : 1.0);
        if (!state.inRange(next)) {
            message("Cihazın bildirdiği sıcaklık sınırına ulaşıldı.");
            return;
        }
        pending = next;
        temp.setText(temperature(next) + "°C");
        info.setText("Yeni hedef hazır. Uygula'ya dokun.");
    }

    void chooseMode() {
        new AlertDialog.Builder(this)
                .setTitle("Çalışma modu")
                .setItems(new String[]{"Isıtma", "Soğutma"}, (d, which) ->
                        confirm("Mod değiştirilsin mi?", () -> write(null, null, which == 1 ? 2 : 3)))
                .setNegativeButton("Vazgeç", null)
                .show();
    }

    void write(Boolean power, Double target, Integer mode) {
        String id = selected;
        info.setText("Cihaz durumu kontrol ediliyor…");
        task(() -> {
            Protocol.State now = authed(c -> c.query(id));
            if (mode != null) {
                int lo = mode == 2 ? 12 : 10;
                int hi = mode == 2 ? 11 : 9;
                if (!now.roomMode && (now.z1 < now.body[lo] || now.z1 > now.body[hi])) {
                    throw new IllegalStateException("Mevcut sıcaklık yeni moda uygun değil. Modu cihaz panelinden değiştir.");
                }
                if ((now.capabilities & (mode == 2 ? 2 : 1)) == 0) {
                    throw new IllegalStateException("Cihaz bu modu desteklemiyor.");
                }
            }
            byte[] frame = now.set(power, target, mode);
            // Oturum hatasında komut sunucuya ulaşmamıştır; yeniden girişten sonra bir kez daha gönderilir.
            authed(c -> {
                c.send(id, frame);
                return null;
            });
            // Bu sorgu ayrı: burada oturum hatası olursa komut tekrar gönderilmez.
            Protocol.State after = authed(c -> c.query(id));
            boolean ok = (power == null || after.power() == power)
                    && (target == null || Math.abs(after.target() - target) < 0.01)
                    && (mode == null || after.mode == mode);
            ui(() -> {
                state = after;
                pending = null;
                controlPage();
                info.setText(ok ? "Cihazdan doğrulandı" : "Komut gönderildi; istenen değişiklik henüz doğrulanmadı.");
            });
        });
    }

    void confirmLogout() {
        confirm("Hesaptan çıkılsın ve kayıtlı bilgiler silinsin mi?", this::logout);
    }

    void about() {
        new AlertDialog.Builder(this)
                .setTitle("IsıCep " + VERSION)
                .setMessage("Bağımsız deneme uygulaması. Huawei, Midea veya Beretta'nın resmî uygulaması değildir.\n\n"
                        + "Bu sürüm: hesap girişi, cihaz seçimi, durum, bölge 1 açma/kapatma ve hedef sıcaklık, "
                        + "ısıtma/soğutma modu. ECO, sessiz mod, takvim ve enerji istatistikleri bu sürüme dahil değildir.\n\n"
                        + "\"Oturumumu açık tut\" açıksa şifrenin kendisi değil, girişte kullanılan özetleri saklanır; "
                        + "oturumla birlikte Android Keystore ile şifrelenir. Sunucu oturumu düşürürse "
                        + "uygulama kendiliğinden yeniden giriş yapar. Son cihaz listesi ve seçilen pompa hatırlanır.\n\n"
                        + "Protokol: MIT lisanslı midea-local; Copyright 2021 George Zhao. Lisans APK içindedir.")
                .setPositiveButton("Tamam", null)
                .show();
    }

    // =====================================================================
    // Görünüm yardımcıları (0.5 ile aynı ölçüler)
    // =====================================================================

    int px(float v) {
        return Math.max(1, Math.round(v * scale));
    }

    void base(String subtitle) {
        page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setGravity(Gravity.CENTER_HORIZONTAL);
        page.setPadding(px(61), px(62), px(61), px(66));
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(BG);
        scroll.addView(page);
        setContentView(scroll);
        text("IsıCep", 23, GREEN).setTypeface(null, Typeface.BOLD);
        text(subtitle, 19, MUTED);
    }

    TextView text(String s, int size, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextColor(color);
        t.setTextSize(0, px(size));
        t.setGravity(Gravity.CENTER);
        t.setIncludeFontPadding(true);
        t.setLineSpacing(px(2), 1.05f);
        t.setPadding(0, px(9), 0, px(9));
        page.addView(t, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        return t;
    }

    TextView actionLabel(String s, int size, int fg, int bg) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextColor(fg);
        t.setTextSize(0, px(size));
        t.setGravity(Gravity.CENTER);
        t.setIncludeFontPadding(true);
        t.setLineSpacing(px(3), 1.08f);
        t.setPadding(px(16), px(17), px(16), px(17));
        t.setMinimumHeight(px(72));
        t.setFocusable(true);
        t.setClickable(true);
        t.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override
            public void onInitializeAccessibilityNodeInfo(View host, AccessibilityNodeInfo node) {
                super.onInitializeAccessibilityNodeInfo(host, node);
                node.setClassName("android.widget.Button");
            }
        });
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(bg);
        shape.setCornerRadius(px(36));
        t.setBackground(new RippleDrawable(ColorStateList.valueOf(Color.argb(55, 255, 255, 255)), shape, null));
        return t;
    }

    TextView button(String s, boolean primary, Runnable action) {
        TextView b = actionLabel(s, 23, primary ? BG : FG, primary ? GREEN : DARK);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, px(8), 0, px(8));
        page.addView(b, lp);
        b.setOnClickListener(v -> {
            if (!busy) action.run();
        });
        return b;
    }

    void field(EditText e) {
        e.setTextColor(FG);
        e.setHintTextColor(MUTED);
        e.setTextSize(0, px(21));
        e.setIncludeFontPadding(true);
        e.setPadding(px(12), px(16), px(12), px(16));
        e.setMinimumHeight(px(72));
        page.addView(e, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
    }

    CheckBox checkbox(String label, boolean checked) {
        CheckBox c = new CheckBox(this);
        c.setText(label);
        c.setTextColor(MUTED);
        c.setTextSize(0, px(21));
        c.setIncludeFontPadding(true);
        c.setMinimumHeight(px(56));
        c.setChecked(checked);
        page.addView(c);
        return c;
    }

    void confirm(String question, Runnable yes) {
        new AlertDialog.Builder(this)
                .setMessage(question)
                .setPositiveButton("Uygula", (d, w) -> yes.run())
                .setNegativeButton("Vazgeç", null)
                .show();
    }

    void message(String s) {
        if (isFinishing()) return;
        Dialog d = new Dialog(this, android.R.style.Theme_Material_NoActionBar);
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(BG);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.setPadding(px(62), px(55), px(62), px(78));
        scroll.addView(box);

        TextView title = new TextView(this);
        title.setText("IsıCep");
        title.setTextColor(GREEN);
        title.setGravity(Gravity.CENTER);
        title.setTextSize(0, px(24));
        title.setIncludeFontPadding(true);
        title.setPadding(0, px(8), 0, px(12));
        box.addView(title, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        TextView body = new TextView(this);
        body.setText(s);
        body.setTextColor(FG);
        body.setGravity(Gravity.CENTER);
        body.setTextSize(0, px(21));
        body.setIncludeFontPadding(true);
        body.setLineSpacing(px(3), 1.1f);
        body.setPadding(0, px(8), 0, px(15));
        box.addView(body, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        TextView ok = actionLabel("Tamam", 23, BG, GREEN);
        box.addView(ok, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        ok.setOnClickListener(v -> d.dismiss());

        d.setContentView(scroll);
        d.getWindow().setFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN | WindowManager.LayoutParams.FLAG_SECURE,
                WindowManager.LayoutParams.FLAG_FULLSCREEN | WindowManager.LayoutParams.FLAG_SECURE);
        d.show();
        d.getWindow().setLayout(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.MATCH_PARENT);
    }

    String temperature(double v) {
        return v == (int) v ? Integer.toString((int) v) : String.format(Locale.US, "%.1f", v);
    }
}
