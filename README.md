# Fatura kutusu

Mail hesaplarına gelen faturaları bulan, ay ay ve tür tür listeleyen, ayın fatura dosyalarını telefonda derleyip paylaşmaya ya da ZIP olarak indirmeye hazırlayan Android uygulaması.

- Gmail, Outlook/Hotmail, iCloud, Yahoo, Yandex ve IMAP destekleyen diğer sağlayıcılar
- Her şey telefonda çalışır; uygulama mail sağlayıcısı dışında hiçbir sunucuya bağlanmaz
- Günde bir kez kendiliğinden kontrol eder, yeni fatura bulursa bildirim gösterir
- İstenirse yalnızca seçilen gönderenlerin mailleri aranır

## APK

`main` dalına her gönderimde GitHub Actions uygulamayı derler ve APK'yı **Releases** sayfasına koyar.

## Yayıncının bir kez yapması gerekenler

Kullanıcılar yalnızca sağlayıcının izin ekranını görür. O ekranların açılabilmesi için uygulamanın Google ve Microsoft'a kayıtlı olması gerekir.

### Google (Gmail)

1. https://console.cloud.google.com → yeni proje → **APIs & Services** → **Gmail API**'yi etkinleştir.
2. **OAuth consent screen**: External; kapsam yalnızca `gmail.readonly` (uygulama mail göndermez). Test aşamasında kendi adresini **Test users**'a ekle.
3. **Credentials** → **Create credentials** → **OAuth client ID** → **Android**:
   - Package name: `com.akiffalan.faturakutusu`
   - SHA-1: `8E:24:07:76:0F:7E:34:16:C5:C4:3D:99:4C:D1:30:E2:39:52:03:35` (depodaki test anahtarı; Play Store anahtarı için ayrıca eklenir)

Koda kimlik yazmak gerekmez. Herkese açık yayın için Google'ın doğrulama süreci gerekir (`gmail.readonly` kısıtlı kapsamdır).

### Microsoft (Outlook, Hotmail)

1. https://portal.azure.com → **App registrations** → **New registration**.
2. Hesap türü: **Accounts in any organizational directory and personal Microsoft accounts**.
3. Redirect URI: **Public client/native (mobile & desktop)**, değer `faturakutusu://auth`.
4. **Application (client) ID** değerini `Ms.java` içindeki `DEFAULT_CLIENT_ID` alanına yaz. (Denemek için uygulamada Ayarlar'daki geliştirici alanına da girilebilir.)

### iCloud, Yahoo ve diğerleri

Kayıt gerekmez. Kullanıcı hesabından bir uygulama şifresi üretir; şifre telefonda Android Keystore ile şifrelenerek saklanır.

## Yapı

- `app/src/main/assets/` arayüz (HTML/JS)
- `MainActivity.java` giriş ekranları ve arayüz köprüsü
- `Ms.java` Microsoft Graph, sınıflandırma, ortak yardımcılar
- `Gm.java` Gmail API
- `Im.java` IMAP
- `DailyJob.java` günlük kontrol ve bildirim
- `debug.keystore` yalnızca test derlemelerini imzalar; Play Store için ayrı bir anahtar gerekir.
