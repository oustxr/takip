# Takip

Copyright (C) 2026 oustxr

This project is licensed under the GNU Affero General Public License v3.0 or (at your option) any later version (AGPL-3.0-or-later).

See [LICENSE](LICENSE) for the full license text.

## Takip v1.1.0

20 Aralık 2026 güncellemesi, uzun görev listelerinde kaydırma, ondalıklı sayaçlar, siyah beyaz simge ve günlük koruması getirir. Uygulama kimliği `takip.assistant` olarak kaldı. Android 8.0 ve üzeri desteklenir.

### v1.0.0 kullanıcıları

GitHub'daki v1.0.0 bir debug sertifikasıyla imzalanmıştı. v1.1.0 kalıcı yayın sertifikasına geçtiği için eski APK'nın üzerine yüklenemez.

1. Eski uygulamada **Veri Yedekleme → Dışa Aktar** ile dosyayı uygulama klasörünün dışında saklayın. Boyutunu kontrol edin ve ikinci bir kopyasını güvenli bir yere alın. Eski dosya günlük anahtarını içerir. Başkalarıyla paylaşmayın.
2. Mümkünse ayrı bir cihazda içe aktarımı ve günlük PIN'ini doğrulayın. Okunabilir bir yedek olmadan eski uygulamayı kaldırmayın. İçe aktarma sınırı 16 MiB'dir.
3. Eski uygulamayı kaldırdıktan sonra yeni APK'yı kurun. **Veri Yedekleme → İçe Aktar** ile eski dosyayı seçin. Bu işlem yeni kurulumdaki kayıtların yerini alır.
4. Kayıtları kontrol edin ve eski PIN'inizle günlüğü açın. Bildirim ve alarm izinlerini yeniden kontrol edin. Yeni bir parola korumalı yedek oluşturun. Parolayı güvenli bir yerde saklayın.

### Derleme ve testler

JDK 17, Android SDK Platform 34 ve Build Tools 34.0.0 kullanılır. `ANDROID_HOME` SDK dizinini göstermelidir.

```sh
chmod +x gradlew
./gradlew testDebugUnitTest assembleDebug assembleDebugAndroidTest
# Test cihazı veya emülatör bağlıyken
./gradlew connectedDebugAndroidTest
./gradlew assembleRelease
```

Android testlerindeki `takip-v1-synthetic.json`, v1.0.0 APK'sının yapay test verileriyle oluşturduğu yedektir. Deneme PIN'i 1234'tür. Bu dosya yalnızca test APK'sında yer alır. Testler günlük geçişini, verinin bütünlüğünü, PIN değişimini, hatalı dosyaları ve 100 maddeli listede işaretlemeyi kapsar.

### Kendi APK'nızı imzalama

Herkes kaynak kodu derleyip kendi anahtarıyla imzalayabilir. Yeni bir anahtar için aşağıdaki komutu yalnızca bir kez çalıştırın. Parolayı repoya girmeyen ve yalnızca sizin okuyabildiğiniz ayrı bir dosyaya kaydedin. Sonraki sürümler için aynı anahtarı koruyun.

```sh
keytool -genkeypair -alias takip -keyalg RSA -keysize 4096 -sigalg SHA256withRSA \
  -validity 18263 -storetype PKCS12 -keystore "$HOME/Takip-release.p12"
export TAKIP_KEYSTORE="$HOME/Takip-release.p12"
export TAKIP_PASSWORD_FILE="$HOME/Takip-release-password.txt"
bash scripts/sign-release.sh
```

### Resmî APK'yı doğrulama

Yayın sertifikası [takip-release.pem](signing/takip-release.pem) dosyasındadır. `Takip.apk` dosyasını indirdikten sonra aşağıdaki komut imzayı, yayın sertifikasını, paket adını ve hizalamayı doğrular. Kendi anahtarınızla üretilen derlemelerin resmî sertifika doğrulamasından geçmemesi beklenir.

```sh
bash scripts/verify-release.sh Takip.apk
```

Yayın sertifikasının SHA-256 parmak izi

```text
3C:84:B6:D6:E4:2A:89:77:6D:11:26:99:FF:8F:B9:1F:74:60:7E:3B:05:97:C9:BF:C9:A1:84:C6:BC:5C:A6:60
```
