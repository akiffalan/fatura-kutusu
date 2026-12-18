# Fatura kutusu

Faturaları tek yerde toplayan ve ay sonunda tek PDF olarak göndermeyi kolaylaştıran Android uygulaması.

## Nasıl çalışır

1. Fatura mailinin ekran görüntüsünü al ya da faturanın fotoğrafını çek.
2. **Paylaş**'a bas, listeden **Fatura kutusu**'nu seç; türünü ve ayını işaretleyip kaydet.
3. Ay sonunda **PDF yap ve gönder**: özet sayfası ve her fatura bir sayfa olacak şekilde tek PDF oluşur; paylaşılır ya da telefona kaydedilir.

- Görsel ve PDF paylaşımı kabul eder (PDF sayfaları görsele çevrilir). Uygulama içinden kamera ve galeri de kullanılabilir.
- Ay başında, geçen ayın faturaları gönderilmediyse bir bildirim hatırlatır.
- Hesap, şifre ya da mail bağlantısı yoktur. Veriler yalnızca telefonda saklanır; uygulama internete bağlanmaz.

## APK

`main` dalına her gönderimde GitHub Actions uygulamayı derler ve APK'yı **Releases** sayfasına koyar.

## Yapı

- `app/src/main/assets/` arayüz (HTML/JS). Tarayıcıda açılırsa örnek verilerle önizleme olarak çalışır.
- `MainActivity.java` paylaşım, kamera, dosya seçici ve arayüz köprüsü
- `Store.java` kayıtlar ve görseller
- `Pdf.java` PDF çıktısı
- `Remind.java` aylık hatırlatma
- `debug.keystore` yalnızca test derlemelerini imzalar; Play Store için ayrı bir anahtar gerekir.
