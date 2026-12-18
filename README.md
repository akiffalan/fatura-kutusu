# Fatura kutusu

Outlook hesabına gelen fatura maillerini bulan, ay ay ve tür tür listeleyen, ayın faturalarını ekleriyle birlikte muhasebeciye ileten Android uygulaması.

## APK

`main` dalına her gönderimde GitHub Actions uygulamayı derler ve APK'yı **Releases** sayfasına koyar.

## Microsoft uygulama kaydı (bir kez)

Uygulama Outlook'a kendi girişiyle bağlanır; bunun için bir uygulama kimliği (Client ID) gerekir.

1. https://portal.azure.com adresinde Outlook hesabınla giriş yap, **App registrations** → **New registration**.
2. Ad: `Fatura kutusu`. Hesap türü: **Accounts in any organizational directory and personal Microsoft accounts**.
3. Redirect URI: platform **Public client/native (mobile & desktop)**, değer `faturakutusu://auth`.
4. Kayıttan sonra **Application (client) ID** değerini kopyala.
5. Uygulamada **Ayarlar** → Client ID alanına yapıştır → **Outlook hesabı ekle**.

İstenen izinler: `Mail.Read`, `Mail.Send`, `User.Read` (girişte onaylanır).

## Yapı

- `app/src/main/assets/` arayüz (HTML/JS)
- `app/src/main/java/.../MainActivity.java` Microsoft girişi ve Graph çağrıları
- `debug.keystore` yalnızca test derlemelerini imzalar; Play Store için ayrı bir anahtar gerekir.
