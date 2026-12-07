# IsıCep 0.7

Huawei Watch 4 Pro üzerinden Midea / Beretta C3 ısı pompasının durumunu görüntüleyebilir, hedef sıcaklığını ayarlayabilir ve ısıtmayı açıp kapatabilirsiniz.

**[v0.7 APK’yı indir](https://github.com/deyanasenov86/IsiCep/releases/download/v0.7/IsiCep-v0.7.apk)** · [v0.7 sürüm notları](https://github.com/deyanasenov86/IsiCep/releases/tag/v0.7) · [Önceki sürüm v0.6](https://github.com/deyanasenov86/IsiCep/releases/tag/v0.6)

## v0.7’de neler değişti?

- **Oturumumu açık tut** seçiliyken uygulama, kayıtlı oturumun süresi dolduğunda saatten yeniden giriş yapabilir. Kapalıyken oturum kaydedilmez; uygulama kapanınca yeniden giriş gerekir.
- 9999 ve bilinmeyen sunucu hataları yeniden giriş denemesi başlatmaz.
- Cihaz listesi hesaba özeldir. Hesap değiştiğinde önceki hesabın pompa listesi temizlenir.
- Pompa komutu oturum hatası alırsa yeniden girişten sonra bir kez daha gönderilir. Komuttan sonraki durum kontrolünde oturum hatası alınırsa komut tekrarlanmaz.

## Saate kurulum

APK’yı telefona indirip Bugjaeger ile saate yükleyin. **Saatte önceki bir IsıCep sürümü yüklüyse önce kaldırmanız gerekir.** Yayımlanan APK’lar şimdilik her derlemede farklı bir anahtarla imzalanıyor (aşağıdaki imza sırları eklenene kadar). Kaldırma işlemi kayıtlı oturumu siler. Kurulumdan sonra saatte bir kez giriş yapıp pompanızı seçin.

## Derleme

Gerekenler: Android Studio (Ladybug veya yenisi) ya da JDK 17+ ve Android SDK 35.

```sh
./gradlew assembleDebug
# çıktı: app/build/outputs/apk/debug/app-debug.apk
```

Ya da Android Studio'da klasörü açıp **Build ▸ Build APK(s)** seç.

## GitHub Release (otomatik APK)

`main` dalına her gönderimde GitHub Actions APK'yı derler ve `app/build.gradle` içindeki `versionName` için `v<sürüm>` Release'ine ekler. Release yoksa oluşturulur. Açıklama `release-notes/v<sürüm>.md` dosyasından alınır.

Yeni sürüm çıkarmak için: `versionCode` ve `versionName` değerlerini artır, `release-notes/v<yeni>.md` dosyasını yaz ve `main`'e gönder.

**Kalıcı imza (önerilir):** Sonraki sürümlerin eskisinin üstüne kurulabilmesi için tüm sürümlerin aynı anahtarla imzalanması gerekir. Bir kez anahtar üret:

```sh
keytool -genkeypair -v -keystore release.jks -alias isicep -keyalg RSA -keysize 2048 -validity 10000
base64 -w0 release.jks   # çıktıyı kopyala
```

Sonra depoda **Settings ▸ Secrets and variables ▸ Actions** altına şu sırları ekle: `KEYSTORE_BASE64` (yukarıdaki çıktı), `KEYSTORE_PASSWORD`, `KEY_ALIAS` (`isicep`), `KEY_PASSWORD`. Sırlar yoksa APK debug anahtarıyla imzalanır. Bu APK kurulur ama sonraki sürüm üstüne kurulamayabilir. `release.jks` dosyasını saklı tut ve depoya ekleme.

## Dosyalar

- `Cloud.java`: MSmartHome bulut istemcisi (giriş, cihaz listesi, komut gönderme)
- `Protocol.java`: C3 durum ve komut çerçeveleri
- `SecureStore.java`: Keystore ile şifreli kasa (oturum ve hesap), cihaz önbelleği
- `Credentials.java`: hatırlanan hesap (şifre özetleri)
- `MainActivity.java`: arayüz, otomatik yeniden giriş, hata yönetimi
