# IsıCep 0.6

Midea / Beretta C3 ısı pompası için Wear OS saat uygulaması. 0.5 APK'sından çözülerek yeniden yazıldı.

## 0.5'e göre değişenler

| Sorun (0.5) | 0.6 |
|---|---|
| Şifre saklanmıyordu, oturum düşünce elle giriş gerekiyordu | **"Şifreyi hatırla"** (varsayılan açık). Şifrenin kendisi değil, girişte kullanılan SHA-256 ve MD5(MD5) özetleri saklanır. Oturumla birlikte Android Keystore (AES-GCM) ile şifrelenir. |
| Sunucu `40002` gibi kodlarla isteği reddedince uygulama takılıyordu | Hata gelince **sessizce yeniden giriş** yapılır ve aynı işlem bir kez daha denenir. Hesabı kilitletmemek için en fazla dakikada bir kez denenir. Şifre hatası (3101/3102) ve kilit (7610) durumunda denenmez. |
| Her açılışta cihaz listesi isteniyordu | **Cihaz listesi önbelleğe alınır.** Son seçilen pompa açılışta doğrudan açılır. Liste yalnızca "Listeyi yenile" ile istenir. |
| 3106/3144 gelince kayıt anında siliniyordu | Şifre hatırlanıyorsa kayıt silinmez, yeniden giriş yapılır. Kayıtlı şifre reddedilirse (ör. şifre değişti) yalnızca şifre unutulur ve giriş ekranı açılır. E-posta dolu gelir. |
| Keystore geçici hataları | Anahtar ve kayıt okuma kısa aralıklarla 3 kez denenir. Kayıt hiçbir zaman kendiliğinden silinmez. |
| — | Kontrol ekranında "Cihaz listesi" düğmesi. Geri tuşu listeye döner. |

Protokol (C3 çerçeveleri) ve bulut istekleri 0.5 ile birebir aynıdır.

## Derleme

Gerekenler: Android Studio (Ladybug veya yenisi) ya da JDK 17+ ve Android SDK 35.

```sh
./gradlew assembleDebug
# çıktı: app/build/outputs/apk/debug/app-debug.apk
```

Ya da Android Studio'da klasörü açıp **Build ▸ Build APK(s)** seç.

## Saate kurulum

0.5 farklı bir anahtarla imzalandığı için **önce eski uygulamayı kaldır**. Aksi halde kurulum "imza uyuşmuyor" hatası verir. Saatte bir kez yeniden giriş yapman gerekir.

```sh
adb connect <saat-ip>:5555     # saatte ADB / Wi-Fi hata ayıklama açık olmalı
adb uninstall com.isicep.watch
adb install app/build/outputs/apk/debug/app-debug.apk
```

## Dosyalar

- `Cloud.java`: MSmartHome bulut istemcisi (giriş, cihaz listesi, komut gönderme)
- `Protocol.java`: C3 durum ve komut çerçeveleri
- `SecureStore.java`: Keystore ile şifreli kasa (oturum ve hesap), cihaz önbelleği
- `Credentials.java`: hatırlanan hesap (şifre özetleri)
- `MainActivity.java`: arayüz, otomatik yeniden giriş, hata yönetimi
