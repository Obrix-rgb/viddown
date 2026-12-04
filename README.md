# viddown

Android için video indirici. Linki yapıştır ya da uygulama içindeki tarayıcıda videoyu oynat; indir.

Kotlin arayüz + Chaquopy üzerinde Python (yt-dlp) çekirdeği + gömülü ffmpeg.
Tek APK, arm64, sunucu yok, hesap yok, reklam yok.

---

## Özellikler

- **Bağlantıdan indirme** — YouTube, TikTok, Instagram, X ve yt-dlp'nin tanıdığı ~1800 site
- **Yerleşik tarayıcı** — videoyu oynatırken HLS/DASH akışını yakalar; tanınmayan siteler için tek yol
- **Akış yakalama** — `shouldInterceptRequest` ile ağ trafiği izlenir; JSON içine gizlenmiş manifestler de bulunur
- **Yakalama anında manifest önbelleği** — kısa ömürlü token'lar süresi dolmadan çözülür
- **Biçim seçimi** — MP4 (her yerde oynar) · MKV (en uyumlu) · M4A (sadece ses)
- **Kalite seçimi** — alt sayfa (bottom sheet), boyut tahmini ve ses dili ile
- **Kuyruk + bildirim** — foreground service, ilerleme yüzdesi, hız, kalan süre
- **Geçmiş** — cihazda JSON, son 200 kayıt
- **Cihazdan silme** — MediaStore kaydı + dosya + liste kaydı birlikte
- **Paylaş menüsü** — başka uygulamadan `Paylaş → viddown`
- **Paylaşımdan "sadece ses"** — ayrı paylaşım hedefi: `viddown: sadece ses` (M4A)
- **Site profilleri** — her site için User-Agent / Referer / çerez bir kez öğrenilir, tekrar kullanılır
- **Uzak filtre listesi** — `filtre.json` ile reklam listesi APK güncellemeden yenilenir
- **Dosyayı yeniden adlandır / taşı** — indirdikten sonra, SD kart dahil
- **Bildirimden duraklat / devam / iptal** — kuyruk duraklatılınca işler kaybolmaz
- **Uzun bas → bağlantıyı indir** — tarayıcıda bağlantıya uzun bas
- **Kademeli çözüm zinciri** — önbellek → HLS → yt-dlp → sayfa içi fetch → sayfa taraması
- **Yatay mod** — solda dikey gezinme rayı, listelerde iki sütun
- **TalkBack** — liste ve düğmelerde ekran okuyucu etiketleri
- **Oynatma listesi / kanal** — tek video yerine tüm girdiler ayrı işler
- **Çoklu bağlantı** — birden fazla adresi tek seferde yapıştır
- **Site kalite hafızası** — bir sitede seçtiğin kalite sonraki bölümde otomatik
- **Takip listesi** — dizi sayfasını izler, yeni bölüm çıkınca kuyruğa ekler (indirme akışı ayrı kalır)
- **Site başına eşzamanlılık sınırı** — 429/ban riskini azaltır
- **Depolama kuralları** — dizi başına son N bölüm, boş alan eşiğinde temizlik
- **Tek kopya** — dosya yalnızca `Downloads/Viddown` (veya seçtiğin klasörde) tutulur; uygulama içinde kopya bırakılmaz
- **Tarayıcı geçmişi** — gezilen sayfalar diske yazılır; Geçmiş sekmesinde "Tarayıcı" bölümünde listelenir, adres çubuğuna uzun basınca son sayfalar çıkar
- **Oturum hatırlama** — uygulama son açık sekmede ve tarayıcıdaki sekmelerle açılır
- **Çerez desteği** — YouTube "bot değilsiniz" hatası için Netscape formatı `cookies.txt`
- **Tanı aracı** — yakalanan adresler + çökme kaydı, tek düğmeyle paylaşılabilir
- **Karanlık tema**, Material 3, tek elle kullanım

## Kurulum

En son APK: [Releases](https://github.com/Obrix-rgb/viddown/releases/latest)

`viddown-<sürüm>.apk` dosyasını indir, kur. Yalnızca **arm64-v8a** (64 bit) cihazlar desteklenir.

> 4.9 ve sonrası tüm sürümler aynı imza anahtarıyla çıkar; güncellemeler üzerine kurulur.
> 4.8 ve öncesinden geliyorsanız eski sürümü bir kez kaldırmanız gerekir.

## İzinler ve neden istendiği

| İzin | Neden |
|---|---|
| `INTERNET` | Video indirme, sayfa açma |
| `ACCESS_NETWORK_STATE` | Ağ durumu kontrolü |
| `POST_NOTIFICATIONS` | İndirme bildirimi (Android 13+) |
| `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_DATA_SYNC` | Uygulama arka plandayken indirmenin sürmesi |
| `WRITE_EXTERNAL_STORAGE` (yalnız ≤ Android 9) | Eski sürümlerde Downloads klasörüne yazma |

Depolama izni Android 10+ için **istenmez**; dosyalar MediaStore ile yazılır.
Uygulama hiçbir veriyi sunucuya göndermez, hesap açmaz, analitik/reklam SDK'sı içermez.

## İndirilenler nerede

- `Downloads/Viddown/` — herkese açık, galeriden erişilebilir
- `/Android/data/dev.viddown/files/Download/` — çalışma kopyası

## Derleme

Gerekenler: JDK 17, Android SDK 35, Gradle 8.9.

```bash
gradle assembleDebug
# çıktı: app/build/outputs/apk/debug/app-debug.apk
```

CI her `main` push'unda derler ve başarılıysa `viddown-<sürüm>.apk` olarak Releases'e yükler.
Derleme kırılırsa `build-log.txt` repoya yazılır.

### Mimari

```
app/src/main/java/dev/viddown/
  MainActivity.kt        alt gezinme, 4 sekme, paylaşım girişi
  IndirmelerFragment.kt  kuyruk listesi + bağlantı ekleme
  GecmisFragment.kt      tamamlananlar
  TarayiciFragment.kt    WebView + ağ yakalama + içerik denetimi
  AyarlarFragment.kt     çerez, klasör, tanı
  DownloadService.kt     foreground servis, sıralı kuyruk, bildirim
  Sniffer.kt             yakalama, sınıflandırma, gövde tarama
  Arayuz.kt              diyaloglar, kalite/biçim seçimi, Python köprüsü
  Medya.kt               MediaStore yazma/silme
  Veri.kt                Is / Isler / Depo / Yol
  Link.kt                adres normalleştirme
  VdApp.kt               Chaquopy başlatma + çökme kaydı
app/src/main/python/viddown_core.py
  hls_info / hls_metin / hls_metin çözümleme
  ytdlp_info / download (yt-dlp + ffmpeg)
  sayfa_tara (HTML + iframe tarama)
```

## Sınırlar — dürüst liste

| Durum | Sonuç |
|---|---|
| DRM korumalı içerik (Netflix, Exxen, BluTV, Disney+) | **İndirilemez.** Hiçbir araç indiremez |
| Widevine/PlayReady şifreli HLS | İndirilemez |
| Bazı sitelerin MSE + WASM oynatıcıları | Yakalanamaz; manifest JSON içinde saklanıyorsa kısmen çalışır |
| Canlı yayınlar | Deneysel |
| Duraklat / devam | Henüz yok |
| Uygulama kapanınca bekleyen kuyruk | Kaybolur |
| YouTube bot kontrolü | Çerez (`cookies.txt`) gerekir |
| yt-dlp'nin tanımadığı siteler | Yalnızca tarayıcı yakalaması ile denenebilir |

## Yasal uyarı

Bu araç yalnızca **kendi içeriğinizi** veya indirmeye izin verilen içerikleri kaydetmek içindir.
Telif hakkıyla korunan içerikleri izinsiz indirmek birçok ülkede yasa dışıdır.
Sorumluluk kullanıcıya aittir; geliştirici bu kullanım için sorumluluk kabul etmez.

## Lisans

GPL-3.0 — [LICENSE](LICENSE) dosyasına bakın.

Uygulama gömülü **FFmpeg** ikilisi içerir (LGPL/GPL, bkz. [NOTICE](NOTICE)).
