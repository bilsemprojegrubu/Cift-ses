# Çift Ses

Telefona bağlı **iki ses çıkışından (ör. iki Bluetooth kulaklık) aynı anda** ses çalan uygulama.

## Durum
- **Android:** çalışan ilk sürüm. Çıkışları listeler, seçilen ikisine test sesi ya da müzik dosyası çalar.
- **Masaüstü (Windows/macOS/Linux):** iskelet hazır, ses yönlendirme henüz yok.

## Nasıl çalışır
Her çıkış için ayrı bir oynatıcı açılır ve `setPreferredDevice` ile o cihaza yönlendirilir (`android/.../MainActivity.kt`).
Arayüz Flutter ile yazıldı (`lib/`).

## Bilinen sınırlar
- İki Bluetooth cihazın aynı anda bağlı kalması telefona ve Android sürümüne bağlıdır. Bu uygulama bunu zorla açamaz.
- İki cihaz arasında küçük bir gecikme farkı olabilir.
- Henüz gerçek bir telefonda denenmedi.

## Çalıştırma
```
flutter pub get
flutter run
```
