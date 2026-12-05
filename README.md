# Çift Ses

Telefona bağlı **iki ses çıkışından (ör. iki Bluetooth kulaklık) aynı anda** ses çalan uygulama.

## Durum
- **Bilgisayar (site):** `site/index.html`. Chrome/Edge'de bir sekmenin (Windows'ta tüm sistemin) sesini yakalayıp seçilen çıkışlara verir. Adres: https://bilsemprojegrubu.github.io/Cift-ses/
- **Android:** çıkışları listeler, seçilen ikisine test sesi ya da müzik dosyası çalar. **Arka plan modu:** telefondaki diğer uygulamaların sesini yakalayıp seçili çıkışlara verir (Android 10+, bildirimli servis).
- **Masaüstü (Windows/macOS/Linux):** iskelet hazır, ses yönlendirme henüz yok.

## Nasıl çalışır
Her çıkış için ayrı bir oynatıcı açılır ve `setPreferredDevice` ile o cihaza yönlendirilir (`android/.../MainActivity.kt`).
Arayüz Flutter ile yazıldı (`lib/`).

## Bilinen sınırlar
- Arka plan modunda bazı uygulamalar (DRM'li yayın, bazı müzik/video uygulamaları) sesini yakalatmaz.
- Yakalanan ses, telefonun kendi çıkışına ek olarak çalar; bu yüzden ikinci kulaklık hafif geriden gelir (yaklaşık 0,1-0,3 sn).
- İki Bluetooth cihazın aynı anda bağlı kalması telefona ve Android sürümüne bağlıdır. Bu uygulama bunu zorla açamaz.
- İki cihaz arasında küçük bir gecikme farkı olabilir.
- Henüz gerçek bir telefonda denenmedi.

## Çalıştırma
```
flutter pub get
flutter run
```
