# viddown

Android için video indirici. Linki yapıştır ya da uygulama içindeki tarayıcıda videoyu oynat; indir.

Kotlin arayüz + Chaquopy üzerinde Python (yt-dlp) çekirdeği + gömülü ffmpeg.
Tek APK, arm64, sunucu yok, hesap yok, reklam yok.

---

## Özellikler

- **Bağlantıdan indirme** — YouTube, TikTok, Instagram, X ve yt-dlp'nin tanıdığı ~1800 site
- **Sosyal bölümü (hesapla giriş)** — Instagram, TikTok ve Facebook'a uygulama içinden giriş yap; dışarıdan görünmeyen (hesap isteyen, gizli, kişiye özel) videolar açılır ve indirilir. Giriş bilgileri yalnızca telefondaki çerez deposunda kalır
- **Fotoğraf indirme** — Instagram/TikTok/Facebook gönderilerindeki fotoğraflar (`.jpg/.png/.webp/.gif`) ve sayfadaki doğrudan video adresleri
- **Yerleşik tarayıcı** — videoyu oynatırken HLS/DASH akışını yakalar. **Site desteği sınırlı değil:** kendi akışını sunan film/dizi siteleri dâhil, yt-dlp'nin tanımadığı her siteden indirebilir
- **Akış yakalama** — `shouldInterceptRequest` ile ağ trafiği izlenir; JSON içine gizlenmiş manifestler de bulunur. Yakalanan akışlar **sürüklenebilir yuvarlak baloncuktan** açılır (dokun: akışlar, uzun bas: tüm istekler); baloncuğun sol üstündeki sayı kaç akış yakalandığını gösterir
- **Yakalama anında manifest önbelleği** — kısa ömürlü token'lar süresi dolmadan çözülür
- **İndirmeden önce bilgi** — akış listesinde süre, kaliteler (Mbps) ve tahmini MB; kaliteyi oradan seçip doğrudan indir
- **Bağlantı kopyalama** — akış listesinde satıra uzun bas (ya da "Tümü kopyala")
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
- **Tarayıcıdan çıkınca video durur** — İndirmeler / Geçmiş / Ayarlar sekmesine geçince ya da uygulama arka plana alınınca WebView'de çalan video ve ses duraklar (kaldığın yer korunur, geri dönünce oynat'a basarsın)
- **Tarayıcı geçmişi** — gezilen sayfalar diske yazılır; Geçmiş sekmesinde "Tarayıcı" bölümünde listelenir, adres çubuğuna uzun basınca son sayfalar çıkar
- **Oturum hatırlama** — uygulama son açık sekmede ve tarayıcıdaki sekmelerle açılır
- **Arka plan takibi** — WorkManager 6 saatte bir takip listesini kontrol eder; uygulama kapalıyken de yeni bölüm bulunur
- **Gerçek duraklat / devam** — HLS'te inmiş parçalar saklanır, devam ederken baştan indirilmez; düz dosyalarda HTTP Range kullanılır
- **Altyazı** — istenirse videoya gömülür, ayrıca yanına `.srt`/`.vtt` yazılır; oynatıcı bu dosyayı gösterir (CC düğmesi)
- **YouTube altyazı seçimi** — kalite penceresinde dil listesi (elle yazılan + otomatik); seçim hatırlanır, dosya videonun yanına iner
- **Hata görüntüleyici** — başarısız işe dokun: hatanın **tamamı** kaydırılabilir metin olarak açılır; kopyala / paylaş (sürüm + ffmpeg durumu eklenir)
- **ffmpeg çalışmıyorsa birlestirme yine olur** — video ve ses ayrı iner, Android'in kendi `MediaMuxer`'ı ile birleştirilir (yeniden kodlama yok, kalite kaybı yok)
- **Arka planda ses** — M4A/MP3 dosyaları ekran kapalıyken bildirimden yönetilerek çalar
- **Dizilere göre gruplama** — Geçmiş → Diziler: aynı dizinin bölümleri tek başlık altında katlanır
- **Tek dokunuşla indir** — kalite penceresini atlar, site hafızasındaki kaliteyle kuyruğa ekler
- **Toplu kuyrukta durdur** — sezon kuyruğu başladıktan sonra da durdurulabilir
- **Otomatik yedek** — haftada bir geçmiş `Downloads/Viddown/Yedek/` içine JSON olarak yazılır
- **ffmpeg 7.x gömülü** — APK içinde `libffmpeg7.so` olarak gelir (TLS 1.3, opus/vp9 → mp4 kopyalama, yeni HLS). Android 10+ yazılabilir klasörden program çalıştırmayı engellediği için güncelleme, ikiliyi APK'ya gömer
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
| `FOREGROUND_SERVICE_MEDIA_PLAYBACK` | Arka planda ses çalma |
| `VIBRATE` | İndirme bitince kısa titreşim (kapatılabilir) |
| `WRITE_EXTERNAL_STORAGE` (yalnız ≤ Android 9) | Eski sürümlerde Downloads klasörüne yazma |

Depolama izni Android 10+ için **istenmez**; dosyalar MediaStore ile yazılır.
Uygulama hiçbir veriyi sunucuya göndermez, hesap açmaz, analitik/reklam SDK'sı içermez.

## İndirilenler nerede

- `Downloads/Viddown/` — herkese açık, galeriden erişilebilir (**tek kopya**)
- `Downloads/Viddown/Yedek/` — haftalık geçmiş yedeği (JSON)
- `/Android/data/dev.viddown/files/Download/` — yalnızca indirme sırasında kullanılan geçici alan

İndirme biter, `Downloads/Viddown`'a kopyalanır, boyutu doğrulanır ve **uygulama içindeki kopya silinir**.
Ayarlar → "Uygulama içi kopyalar" ile artık kalanlar elle de temizlenebilir.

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
  MainActivity.kt        alt gezinme, 5 sekme, paylaşım girişi
  IndirmelerFragment.kt  kuyruk listesi + bağlantı ekleme
  GecmisFragment.kt      tamamlananlar
  TarayiciFragment.kt    WebView + ağ yakalama + içerik denetimi
  SosyalFragment.kt      sosyal bölüm: Instagram/TikTok/Facebook'a giriş, medya yakalama
  AyarlarFragment.kt     çerez, klasör, tanı
  DownloadService.kt     foreground servis, paralel kuyruk, bildirim
  Takip.kt               dizi takibi (yeni bölüm -> kuyruk)
  TakipIsi.kt            WorkManager: 6 saatte bir arka plan kontrolü
  Profil.kt              site profilleri + site başına kalite hafızası
  Temizlik.kt            depolama kuralları (dizi başına N bölüm, boş alan eşiği)
  TarayiciGecmisi.kt     gezinme geçmişi (diske yazılır)
  Oturum.kt              son sekme + tarayıcı sekmeleri
  SesServisi.kt          arka planda ses çalma
  Altyazi.kt             SRT/VTT çözücü
  PlayerActivity.kt      yerel oynatıcı (hız, atlama, altyazı)
  Sniffer.kt             yakalama, sınıflandırma, gövde tarama
  Arayuz.kt              diyaloglar, kalite/biçim seçimi, Python köprüsü
  Medya.kt               MediaStore yazma/silme
  Veri.kt                Is / Isler / Depo / Yol
  Link.kt                adres normalleştirme
  VdApp.kt               Chaquopy başlatma + çökme kaydı
app/src/main/python/viddown_core.py
  hls_info / hls_metin / hls_metin çözümleme
  akis_bilgi (süre / kalite / tahmini boyut, indirmeden önce)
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
| Duraklat / devam | HLS segment yolu ve düz dosyalarda çalışır; AES-128 şifreli akışta ffmpeg başa döner |
| Başlangıç / bitiş (kesit) | HLS parça yolunda **yalnız istenen aralığın parçaları** iner, MP4 edit list ile kare-hassas kırpılır. YouTube'da dosya tamamen iner, sonra kırpılır (ffmpeg'siz kırpma). Kod çözme/`-reencode` yapılmaz |
| Uygulama kapanınca bekleyen kuyruk | Diskten geri yüklenir (duraklatılmış işler dahil) |
| Arka plan takibi | 6 saatte bir; Android pil kısıtlaması olan cihazlarda gecikebilir |
| Hız sınırı | yt-dlp ve segment yolunda çalışır; gömülü ffmpeg `-bandwidth` desteklemez |
| Tekrar deneme | Yalnızca geçici ağ hatalarında; yarım parçalar **ve birleştirilmiş `v.ts/a.ts`** saklandığı için yeniden deneme ne indirme ne de birleştirme aşamasında **baştan başlamaz** |
| YouTube + eski uydu alıcısı | YouTube ses+video **saf Python MP4 birleştirici** ile yazılır (B-kare zamanlaması doğru). Eski cihazlarda 60 fps / High profil açılmazsa **Ayarlar → Eski cihaz uyumu** anahtarını aç |
| ffmpeg | APK'da 7.x gömülü. Uygulama her açılışta `-version` ile **gerçekten çalışıyor mu** diye test eder; çalışmayan ikili kullanılmaz. Çalışmıyorsa video+ses ayrı iner ve **6.14'ten itibaren saf Python `ts_mp4()`** ile doğrudan MP4 üretilir (ffmpeg de MediaMuxer de gerekmez; H.264 ve **HEVC** video, AAC ses). Ayarlar'daki ffmpeg düğmesi durumu gösterir ve 30 MB boşuna indirmez |
| YouTube bot kontrolü | Çerez (`cookies.txt`) gerekir |
| yt-dlp'nin tanımadığı siteler | Yalnızca tarayıcı yakalaması ile denenebilir |

## Sürüm notları

**6.43**
- **`UnboundLocalError: cannot access local variable 'parca'` düzeltildi.** 6.42'de eklenen "eşzamanlı parça sayısı" ayarı `download()` içinde `isci=parca` olarak kullanılıyordu ama `parca` hiçbir yerde tanımlanmamıştı — bu yüzden 6.42'de **her indirme** bu hatayla düşüyordu. Artık `download()` işin içindeki `parca` alanını okuyor (`j.get("parca")`, yoksa 0 → varsayılan 8); ses-only ve parçalı HLS yolları yeniden çalışıyor. Ayrıca `download()` gövdesi tanımsız yerel ad için tarandı: başka kaçak ad yok.
- Yalnız `viddown_core.py` + `versionName` değişti; diğer her şey **6.42 ile aynı**.

**6.42**
- **Sayaç/hız artık doğru.** 6.41'den sonra ekran görüntüsünde uygulama "11,37 MB/s" derken telefonun kendi sayacı "1,02 MB/s" gösteriyordu. Sebep: **hız, indirmenin BAŞINDAN BERİ ortalamaydı** ve devam eden indirmede diskte hazır olan baytlar da paya giriyordu (26%'da 725 MB hazır → 725/63 sn = 11 MB/s). Artık hız **son ~1 saniyelik pencerenin** ortalaması; MB ve yüzde de **aynı ölçüye** (bayt) göre: yüzde artık `indirilen bayt / tahmini toplam` (tahmin: master'daki `AVERAGE-BANDWIDTH × süre`). Kartta artık `725,0 / 2900 MB · 1,02 MB/s · kalan 32 dk` görünür ve telefonun sayacıyla uyuşur. Ölçüm (yerel, yavaşlatılmış sunucu): uygulama **7,98 MB/s** ↔ gerçek **8,22 MB/s**; devam eden indirmede hız **0'dan** başlıyor (şişmiyor).
- **İndirme hızlandı: aynı akıştan eşzamanlı parça 6 → 8**, üstelik **parça parça (256 KB'lik dilimlerle) yazılıyor** → RAM'de 128 MB'lık parça tutulmuyor ve ilerleme her dilimde güncelleniyor (yüzde artık segment başına sıçramıyor).
- **Yeni ayar: Ayarlar → "Parça sayısı (eşzamanlı)"** (4 · 6 · 8 · 12 · 16 · 24; varsayılan 8). Sunucu 429/ban verirse düşürülür, hız artmıyorsa yükseltilir. Değer işin içine (`parca`) yazılır; 24'e kadar izin veriliyor.
- Video + ses ayrı akışlarda ilerleme aralığı düzeltildi (video 0–50%, ses 50–95% — eskiden 45–95'ti ve yüzde geriye atlıyordu).
- `_seg` artık `_ka_dosya()` kullanıyor: keep-alive bağlantı + doğrudan dosyaya akıtma; `Content-Length`'dan az geldiyse "eksik indirme" diye tekrar dener (sessiz yarım parça olmaz). Hata olursa sayaç negatif düzeltmeyle geri alınır.
- Yalnız `viddown_core.py`, `Tercih.kt`, `AyarlarFragment.kt`, `DownloadService.kt`, `fragment_ayarlar.xml` değişti; arayüzün geri kalanı, Cloudflare doğrulama mantığı ve MP4 yazıcısı **6.41 ile aynı**.

**6.41**
- **"Hız testi 3 MB/s veriyor ama uygulama 500 KB/s ile indiriyor"** — iki ayrı sebep bulundu.
  - **① Hız sınırı ayarı 512 KB/s'de kalmış olabilir** (Ayarlar → Hız sınırı listesinde tam 512 KB/s var). Ölçüm: sınır 512 KB/s iken bariz hız **0,50 MB/s** = 500 KB/s. Artık bu görünür: indirme listesinin üstündeki özet satırında **"hız sınırı 512 KB/s"** yazar, ise başlarken `Ayarlar → Olay kaydı`'na `indirme · hiz siniri: 512 KB/s (Ayarlar)` düşer. Ayrıca **eski bir ayarlı iş kaydında kalan `hiz` değeri** ayar "sınırsız"a çekilse bile o işi yavaş bırakıyordu — artık her iş başlarken `hiz` değeri ayarlardan tazeleniyor (0 ise kayıttan siliniyor).
  - **② Her parça için yeni TCP+TLS bağlantısı açılıyordu.** Kısa parçalı HLS'te (2–5 sn'lik parça = 0,5–2 MB) bağlantı kurma süresi aktarım süresine yakın. Ölçüm (700 KB'lik parçalar + her yeni bağlantıda 120 ms gecikme taklidi): eski yol **18,1 MB/s**, kalıcı bağlantı **151 MB/s**. Artık her iş parçacığı **kendi HTTP(S) bağlantısını yeniden kullanıyor** (`_ka_get`, `http.client`, `Connection: keep-alive`); aynı sahne _indir_pl ile **~57 MB/s**. Yönlendirme, `Connection: close`, 403/404 ve bayat bağlantı durumları ayrıca ele alındı (hata yolları test edildi).
  - **③ Aynı anda indirilen parça sayısı 4 → 6.** (Yerel ölçüm: 40 parça / 40 MB, 1,08 sn.)
  - Hız sınırı açıkken beklemek **0,5 sn'lik dilimlerle** yapılıyor → Durdur hemen etki ediyor; `IncompleteRead`, `RemoteDisconnected`, `BadStatusLine` gibi bağlantı hataları da artık **geçici** sayılıp yeniden deneniyor.

**6.40**
- **"Son 20 dakika yok, video bitmiş gibi sonraki bölüme geçiyor" düzeltildi — sebep: TS içinde PID değişimi.** HLS parçaları farklı kodlayıcılardan / CDN'lerden gelince her parçanın TS başlığı (PAT/PMT) yeniden yazılır ve **video/ses PID'leri değişir**. MP4 yazıcımız PID'i yalnız ilk PMT'den okuyup **tek PID** takip ediyordu → PID değiştiği andan sonraki tüm paketler okunmuyordu; dosya orada bitiyordu (ileri sarınca oynatıcı sonraki bölüme atlıyordu). Ölçüm: PID'i 15. saniyede değişen sentetik akışta eski kod **15,08 sn / 375 kare** (yarısı) üretiyordu. Artık dosya baştan sona taranıp **tüm video/ses PID'leri** bulunuyor (`_tsm_pid_tara`, `_tsm_pid_sec`) ve sırayla gelenlerin hepsi okunuyor → 30,5 sn / 725 kare, decode temiz. (Aynı anda iki paralel iz varsa yalnız en çok paket taşıyan seçilir.)
- **TS okuma hızlandı ve hizalama bozulmasına dayanıklı hale geldi.** Okuma artık 188 bayt yerine **bloklarla** (770 KB) yapılıyor (100 MB dosyada PES okuma 0,47 sn) ve bir paketin başlangıç baytı (`0x47`) bozulursa dosya baştan taranarak senkron geri kazanılıyor. Eskiden tek bir bozuk bayt sonrası **kalan dosya sessizce atlanıyordu**; ölçüm: dosyanın ortasına 5 çöp bayt eklendiğinde eski kod yarısını kaybederdi, yeni kod **498/498 kare** yazıyor, decode temiz.
- Regresyon: tek PID'li normal akış, sesli-sessiz, kesitli (`bas 5 · son 15` → 10,004 sn) ve 10 dk'lık akış testleri 6.39 ile **birebir aynı** sonucu veriyor (kareler `framemd5` aynı, ses MD5 aynı).
- Yalnız `viddown_core.py` değişti; arayüz, Cloudflare doğrulama mantığı, indirme akışı ve ayarlar **6.39 ile aynı**.

**6.39**
- **Uzun filmlerde 40–45. dakikada görüntü donuyordu (ses devam ediyordu) — sebep: aşırı büyük `stco` tablosu.** MP4 yazıcımız her örneği ayrı bir *chunk* olarak yazıyordu (video ve ses örnekleri dosyada sırayla karışık olduğu için dosya konumu hiç bitişik değildi → `ac()` her seferinde yeni chunk açıyordu). 45 dakikalık bir bölümde video izinin `stco` tablosu **~67.000**, ses izininki **~116.000** girdi oluyordu. Ucuz TV / uydu alıcıları bu tabloyu **16-bit** sayaçla okuduğu için 65535 girdiden sonra (25 fps'te **65535/25 = 2621 sn ≈ 43,7 dk**) görüntü duruyor, ses ise başka bir tablodan geldiği için devam ediyordu. **Çözüm:** örnekler artık 1 saniyelik **zaman kovalarına** gruplanıp yazılıyor — bir kovada önce tüm video kareleri bitişik, sonra o kovanın ses örnekleri bitişik. Chunk sayısı **25 kat** azaldı (ölçüm: 10 dk'lık akışta 15.000 → **600** chunk, `stsc` girdisi 8.319 → **81**), `moov` da ~200 KB küçüldü. Kareler ve ses **birebir aynı** (`framemd5` 14998/14998).
- **İki parça halinde indirmede 2. parçanın sesi kayıyordu — sebep: kesit (başlangıç/bitiş) hesabında sesin kendi başlangıcı yok sayılıyordu.** Kod kesim noktasını `a_kip = kb90 × sr / 90000` diye veriyordu ve `aoff90` (ses akışının videoya göre kayması) hiç hesaba katılmıyordu. Video ve ses **ayrı HLS listelerinden** geldiği için ilk parçaları aynı anda başlamaz → ses sabit bir miktar erken/yada geç oturuyordu. **Çözüm:** kesit artık **iz bazlı** hesaplanıyor: her izin `media_time`'ı ve gerekiyorsa **boş edit list** (`elst`, media_time = −1) ile kendi başlangıç farkı yazılıyor; `film_ms` de iki izin gerçek bitişine göre. Ölçüm: sesi 2,31 sn geç başlayan bir akışta 5–15 sn kesitinin çıktısı **video 10,004 sn · ses 10,000 sn**, decode temiz; eski kod sesi 2,31 sn erken koyuyordu. Kesit yoksa davranış 6.38 ile **birebir aynı** (kareler aynı).
- Doğrulama için 6.14'ten beri kullanılan ffmpeg `framemd5` ölçümleri tekrarlandı: tam dosya, sesli-sessiz, B-kareli, kesitli ve kesitsiz — hepsi çıktı **değişmedi** (video kareleri birebir aynı, ses MD5 aynı, `ffmpeg -f null -` uyarı yok).
- Arayüz, doğrulama (Cloudflare) mantığı, indirme akışı ve tüm diğer özellikler **6.38 ile birebir aynı** — yalnız `viddown_core.py` içindeki MP4 yazıcısı değişti.

**6.38**
- **6.37'nin otomatik kurtarması GERİ ÇEKİLDİ** — asıl hata oradaydı. 6.37, doğrulama 9 saniyede bitmezse `cf_clearance` çerezini silip sayfayı yeniliyordu. Oysa Cloudflare'in "precursor/interstitial" doğrulaması birkaç saniyeden uzun sürebiliyor (Turnstile iframe'i, yavaş ağ); kendi elimizle çerezi silip yenilemek doğrulamayı baştan başlatıp **sonsuz döngüye** sokuyordu → "güncellemeden sonra yine açılmadı, yine verileri silmem gerekti". Artık doğrulama sürerken **hiçbir şey silinmiyor, sayfa yenilenmiyor**.
- **Tek otomatik işlem: UA değiştiyse.** Doğrulamayı geçen UA, `cf_ua` tercihlerinde host başına saklanır; bir sonraki doğrulamada UA farklıysa (bir sürümde UA değişmişse eski `cf_clearance` geçersizdir) yalnız o host'un `cf_clearance/__cf_bm/cf_chl_*` çerezleri silinip sayfa **bir kez** yenilenir. Bu, "her güncellemeden sonra veri silmek gerekiyordu" durumunun kendiliğinden çözülmesini sağlar.
- **Doğrulama 18 saniyeyi geçerse** (kendiliğinden geçmezse) pencere açılır: **"Tarayıcı verilerini temizle ve yenile"** · **"Dışarıda aç"** · **"Bekle"**. Pencere en fazla 45 saniyede bir açılır; kullanıcı "Bekle" derse doğrulama kendi hâline bırakılır (böylece uzun süren gerçek doğrulama da bozulmaz).
- **"Verileri temizle" artık sosyal girişleri korur:** `Arayuz.webVeriTemizle` temizlemeden önce Instagram/TikTok/Facebook/YouTube/X çerezlerini saklar ve geri yazar. İndirmeler, geçmiş, ayarlar da silinmez — yani "Ayarlar → Uygulama verilerini sil" ile aynı etki, ama hesap/veri kaybı olmadan.
- Sekme/geçmiş davranışı, 6.36'nın UA'sı ve tüm diğer özellikler aynen korunuyor.

**6.37**
- **Cloudflare doğrulama döngüsünün gerçek sebebi bulundu: bayat çerez.** Test sonucu net: 6.36 kurulduktan sonra da doğrulama döngüde kalıyordu; **Ayarlar → Uygulama verilerini sil** yapınca sayfa açıldı. Yani sorun tarayıcı kodu değil, eski UA'ya bağlı **`cf_clearance` çerezi** (Cloudflare çerezleri oluşturuldukları UA + IP'ye bağlar). 6.36'da eklenen çerez temizliği kurtarması ise hiç çalışmıyordu: doğrulama adresini Cloudflare'in kendi betiği `history.replaceState` ile yazıyor, bu da **yeni belge yüklemediği için `onPageFinished` tetiklemiyor**.
- **Adres yoklaması (yeni):** tarayıcı görünürken 1,5 sn'de bir `web.url` okunur; adres `__cf_chl` / `/cdn-cgi/challenge` / `turnstile` içeriyorsa doğrulama döngüsü başladığı anlaşılır. Aynı kontrol `Kopru.sayfaDegisti` (JS köprüsü) içinden de yapılır.
- **Kademeli kurtarma (artık gerçekten çalışıyor):** doğrulama 9 sn'de geçmezse ① o host'un Cloudflare çerezleri (`cf_clearance`, `__cf_bm`, `cf_chl_*`) silinir + WebView önbelleği temizlenir + sayfa bir kez yeniden yüklenir; ② hâlâ geçmiyorsa pencere açılır: **"Verileri temizle ve yenile"** (bütün site çerezleri + tarayıcı deposu silinip sayfa yeniden yüklenir — "uygulama verilerini sil" ile aynı etki, daha hafifi), **"Dışarıda aç"**, **"Kapat"**. Olay `Ayarlar → Olay kaydı`'na `web · dogrulama takildi: …` / `web · dogrulama gecmedi: <host> · UA=Chrome/…` olarak yazılır.
- **Ayarlar → Tarayıcı → "Tarayıcı verilerini temizle (çerez + önbellek)"** düğmesi eklendi (onay pencereli). Sosyal hesapların girişi kapanır; indirmeler/geçmiş/ayarlar silinmez.
- Doğrulama geçince (`web.url` artık doğrulama adresi değil) döngü durumu sıfırlanır, çerezler diske yazılır.

**6.36**
- **Sabit User-Agent kaldırıldı** — Cloudflare doğrulamasının takılmasının nedeni. Uygulama 6.0'dan beri WebView'e sabit bir UA veriyordu: `Mozilla/5.0 (Linux; Android 14; Pixel 7) … Chrome/124.0.0.0 Mobile Safari/537.36`. Oysa gerçek motor yeni Chromium'dur ve her istekte kendi **istemci ipuçlarını** (`Sec-CH-UA`, `Sec-CH-UA-Model`, `Sec-CH-UA-Platform-Version`) gönderir. Sabit UA (Chrome **124** + "Pixel 7" + "Android 14") ile bu başlıklar (ör. Chromium **146**, model `A059`, platform 17) birbirine uymaz; Cloudflare'in yönetilen doğrulaması bunu "sahte tarayıcı" sayar → doğrulama "başarılı" görünür ama **adres `?__cf_chl_rt_tk=…` olarak kalır, sayfa hiç çizilmez** (siyah ekran). Artık UA **WebView'in kendi UA'sından türetilir**: yalnız `; wv)` ve `Version/4.0 ` parçaları çıkarılır → aynı Chromium ana sürümüyle tutarlı mobil Chrome UA'sı. Masaüstü modu ve Sosyal sekmesi de aynı sürümden türetilir.
- **Doğrulama sürerken yakalayıcı tamamen devre dışı.** Adres bir Cloudflare/CAPTCHA sayfasıysa `shouldInterceptRequest` hiçbir şeye karışmaz: reklam engelleme yok, ek ağ isteği (`arkaTara`) yok, JS enjeksiyonu yok, sayfa duraklatma yok. Doğrulama kendi script/fetch'lerini engelsiz yürütür.
- **Bayat `cf_clearance` temizleniyor.** Doğrulama 9 saniyede geçmezse Cloudflare'in oturum çerezleri (`cf_clearance`, `__cf_bm`, `cf_chl_*`) silinip sayfa bir kez yeniden yüklenir (eski UA'ya/depoya bağlı bayat çerez doğrulama döngüsünün nedeni olabiliyor). Hâlâ geçmezse `Ayarlar → Olay kaydı`'na `web · dogrulama gecmedi: <host> · UA=Chrome/…` yazılır ve tek seferlik bir ipucu gösterilir.
- **Cihaz saati teşhisi.** Doğrulama sayfası açılınca sunucunun `Date` başlığıyla cihaz saati karşılaştırılır; sapma 5 dakikadan fazlaysa `web · saat: cihaz sunucudan N sn …` satırı yazılır ve "Cihaz saati ~N dk hatalı görünüyor — site doğrulaması geçmez" uyarısı verilir (cihaz saati yanlışsa Cloudflare doğrulaması hiçbir sürümde geçmez).
- **Sekme listesi ve "Son sayfalar" artık doğrulama adresini yazmıyor** (sekme etiketi anlamsız token olmuyor, "geri" de doğrulama döngüsüne düşmüyor).
- **Bağlantı menüsüne "Dış tarayıcıda aç"** eklendi (uzun bas → bağlantı).

**6.35**
- **"Sayfa boş görünüyor" diyaloğu kaldırıldı.** 6.34'te eklenen boş sayfa kurtarma (JS ölçüm + "Sayfa boş görünüyor" penceresi) tamamen geri çekildi; tarayıcı yine 6.30'daki gibi sessizce sayfayı yükler (boş sayfa uyarısı / otomatik filtre kapatma yok).
- **Güvenlik doğrulama sayfalarına JS enjeksiyonu yapılmıyor (yeni).** Adres Cloudflare/CAPTCHA doğrulamasıysa (`?__cf_chl_rt_tk=…`, `/cdn-cgi/challenge`, `challenges.cloudflare.com`, `turnstile`, `recaptcha`, `hcaptcha`, `captcha`) yakalayıcı betikler (`JS_KANCA` — XHR/fetch/responseText sarmalayıcıları, `JS_ADRES`, `JS_UZUN`) **enjekte edilmez**; doğrulama bitip asıl sayfaya geçilince normal enjekte edilir. (Bu sarmalayıcılar Cloudflare Turnstile tarafından "bot" işareti sayılıp doğrulama geçse bile sayfanın boş kalmasına yol açabiliyor.) Olay `Ayarlar → Olay kaydı`'na `web · dogrulama sayfasi: JS enjekte edilmedi` diye yazılır.
- Tarayıcı davranışı (6.34'te 6.30'a döndürülen) aynen korunuyor: `pauseTimers` yok, üçüncü taraf çerezleri açık, ana çerçeve reklam filtresiyle engellenmiyor, güvenlik doğrulaması adresleri beyaz listede.

**6.34**
- **Tarayıcı motoru 6.30 davranışına geri alındı.** 6.32'de eklenen `WebChromeClient` (JS alert/confirm pencereleri + konsol kaydı) ve `onReceivedError` geri çekildi; sayfa yükleme yolu 6.30'daki hâline döndü. Korunanlar: `pauseTimers` global çağrısı kaldırılmış hâli, üçüncü taraf çerezleri, ana çerçevenin filtreyle engellenmemesi, güvenlik doğrulaması adreslerinin beyaz listede olması.
- **Boş/siyah sayfa kurtarma (yeni):** sayfa açılıp 2,6 sn içinde **içerik gelmediyse** (gövde metni < 25 karakter, görünür medya yok) uygulama bunu fark eder: önce **reklam filtresini bu oturumluk kapatıp sayfayı bir kez daha yükler** (filtre bir kaynağı engelliyorsa sayfa boş kalıyordu); yine boş kalırsa **"Sayfa boş görünüyor"** penceresi açılır: **Yenile** · **Masaüstü modu** · **Dışarıda aç**. Olay `Ayarlar → Olay kaydı`'na `web · bos sayfa: …` olarak yazılır.
- **"Başka akış dene" ve kalite listesinde çözünürlük + süre:** `akis_bilgi` her seçenek için **`cozunurluk`** (`1920x800`), **`fps`** ve **`sure`** döndürür; ana kalite satırları `1080p · 1920x800 · 8.0 Mbps · ~996 MB · 1h36m46s · .ts` biçiminde, 1DM listesi de `~996.5 MB · 5805 parça · 1080p · 1920x800 · 1h36m46s · Dil: Türkçe` biçiminde görünür.

**6.33**
- **Ana sayfa (ana çerçeve) artık hiçbir zaman reklam filtresiyle engellenmiyor.** Eskiden filtre yalnızca adrese bakıyordu: yolunda `/ad/`, `/promo/`, `/interstitial` gibi bir parça geçen veya engel listesindeki bir alan adında duran **sayfanın kendisi** boş yanıtla yükleniyor → **bembeyaz/siyah boş sayfa** kalıyordu. Artık `shouldInterceptRequest` yalnızca **alt kaynakları** (script/görsel/iframe) engelliyor; sayfa her koşulda açılır.
- **Güvenlik doğrulaması adresleri engel listesinin dışında:** `challenges.cloudflare.com`, `challenge-platform`, `cdn-cgi/challenge`, `turnstile`, `recaptcha`, `captcha`, `hcaptcha` hiçbir zaman engellenmez — doğrulama "başarılı" deyip donmasın.
- (6.32'de düzeltilen asıl sebebin üstüne güvenlik ağı: `pauseTimers()` global çağrısı 6.32'de kaldırılmıştı.)

**6.32**
- **"Güvenlik doğrulaması başarılı diyor ama siyah ekranda takılıyor" düzeltildi.** Kök neden: 6.24'te eklenen "sekmeden çıkınca videoyu durdur" kodu `web.pauseTimers()` çağırıyordu — bu çağrı **tüm uygulamadaki WebView'lerin JavaScript zamanlayıcılarını** durdurur (global). Tarayıcı sekmesinden çıkıldığında 140 ms sonra bu çağrı geliyor, ama Sosyal sekmesi kendi WebView'ini o sırada çoktan uyandırmış oluyor → sayfadaki tüm JavaScript (Cloudflare doğrulaması, giriş yönlendirmesi, oynatıcı) donuyor ve sayfa **siyah** kalıyordu. Aynı şey bir WebView duraklatıldığında diğer tüm sayfaları da etkiliyordu ("hiçbir sitede açılmıyor").
- Artık `pauseTimers()` / `resumeTimers()` hiç çağrılmıyor. Sadece o WebView'un kendi `onPause()` / `onResume()`'u + `<video>/<audio>` öğelerini duraklatan JS kullanılıyor (video yine durur, sayfa donmaz).
- **Üçüncü taraf çerezleri açıldı** (Tarayıcı sekmesi): Cloudflare Turnstile / reCAPTCHA doğrulaması iframe içinden çerez yazar; çerez kabul edilmezse doğrulama geçer ama sayfa yüklenmez.
- **JS `alert`/`confirm` pencereleri artık görünüyor** (`WebChromeClient`) — WebView'de varsayılan olarak hiç görünmezlerdi; bazı siteler/pop'lar orada bekler.
- **Yükleme hataları artık sessiz kalmıyor:** ana çerçeve yüklenemezse `Ayarlar → Olay kaydı`'na `web · yuklenemedi: …` yazılır + kısa bir uyarı gösterilir. Konsol hataları da kayda düşer.

**6.31**
- **"Başka akış dene" listesi baştan yazıldı (1DM tarzı).** Her satırda artık: **akış adı**, **mavi adres** (dokun → tarayıcıda açılır), ve altında **bilgi satırı** — `~996.5 MB · 5805 parça · 1080p · 1h36m46s · Dil: Türkçe`. Bilgiler liste açılırken arka planda **`akis_bilgi`** ile tek tek alınır ve satırlar dolar (önce "Sorgulanıyor…" yazar).
- **Sırala:** listenin altındaki **"Sırala: …"** düğmesi → *Boyut (büyük → küçük)* · *Süre (uzun → kısa)* · *Ad (A → Z)* · *Parça sayısı* · *Varsayılan (en iyi aday önce)*. Varsayılan: boyut.
- **Linkler mavi ve tıklanabilir:** akış listesi, yakalanan istek penceresi ve adres bilgi penceresindeki URL'ler **mavi** gösterilir; dokununca sistem tarayıcısında açılır (tarayıcı yoksa adres panoya kopyalanır).
- Satıra dokunma eskisi gibi o akışı **seçmeye** (kalite penceresine) devam eder; **uzun bas** adresi kopyalar.
- Python `akis_bilgi`: master akışlar için artık **`parca`** (segment sayısı) ve **`diller`** (ayrı ses gruplarının dilleri) alanlarını da döndürür.

**6.30**
- **`URLError: <urlopen error [Errno 7] No address associated with hostname>` artık bir hata değil, geçici bir kesinti.** Bu, alan adının bir an çözülemediğini söyler (Wi-Fi kopması, DNS gecikmesi, çok sayıda paralel bağlantıda çözümleyicinin yorulması). Eskiden tek parça indirilemeyince koca film **hemen "Hata"** oluyordu.
- **Parça indirme artık DNS/bağlantı hatalarında daha çok ve daha uzun bekliyor** (`_seg`: 5 deneme, artan bekleme 1,5 → 4 → 8 → 15 sn). Bekleme sırasında **Durdur** da dinleniyor. Kalıcı hatalarda (`HTTP 403/404`, DRM, AES) hiç beklenmiyor, hemen düşüyor.
- **Manifest isteği de tekrar deniyor:** yeni `_get_tekrar()` (4 deneme, 1 → 3 → 7 sn) — ilk `.m3u8` isteği DNS'e takılırsa indirme başlamadan düşmüyor.
- **İş seviyesinde otomatik yeniden deneme:** `DownloadService.yenidenDenenir()` artık DNS hatalarını (`no address associated`, `getaddrinfo`, `errno 7`, `network is unreachable` …) **geçici** sayıyor → iş 2 kez daha denenir (25 sn, 50 sn bekleyerek) ve **kaldığı yerden** devam eder (inmiş parçalar saklanır, `devam` klasörü kullanılır).
- **Anlaşılır hata metni:** hata satırı artık "İnternet bağlantısı koptu ya da alan adı çözülemedi (Wi-Fi/veri bir an kesilmiş olabilir). Yeniden dene'ye bas — indirilmiş parçalar saklanır, kaldığı yerden devam eder." ipucunu da yazıyor (hem görev kartında hem hata görüntüleyicide).

**6.29**
- **Güncelleme diyaloğu modernleştirildi.** Eski düz `AlertDialog` (başlık + tek parça uzun metin) gitti; yerine **yuvarlak köşeli kart**: üstte indirme ikonu, büyük başlık **“Güncelleme gerekli”**, altında **sürüm rozeti** (`v6.29`), kısa açıklama, **biçimlendirilmiş sürüm notları** (kaydırılabilir) ve altta **“Çıkış” + “İndir”** düğmeleri (yeşil hap). En altta küçük “Şu anki sürüm: v6.28 · 49,4 MB” satırı.
- **Sürüm notları artık okunur hale geliyor:** `Guncelleme.notlariBicimle()` — `### başlık` → kalın+büyük, `- madde` → `•`, `**kalın**` → kalın, `` `kod` `` → düz, `[metin](adres)` → **yeşil tıklanabilir bağlantı** (LinkMovementMethod). Uzun notlarda liste en çok ekranın %34'ü kadar yüksek olur, içinden kaydırılır.
- Davranış aynı: diyalog **kapatılamaz**, düğmeler diyaloğu kapatmaz (güncelleme kurulana kadar kapı kapalı); dışına dokunma / geri tuşu etkisiz; `onResume`'da yeniden açılır.
- Yeni kaynaklar: `layout/dialog_guncelleme.xml`, `drawable/dialog_kart.xml` (28dp kart), `drawable/ic_guncelleme.xml`, `drawable/guncelleme_rozet.xml`, `style/Tema.Viddown.Guncelleme` (şeffaf pencere + koyu karartma).

**6.28**
- **Sosyal bölümünden YouTube girdisi kaldırıldı.** YouTube zaten “Bağlantıdan indir” ile çalışıyor ve girişli videolar için Tarayıcı sekmesi + çerez (`cookies.txt`) yolu var; sosyal ekranda ayrı bir YouTube giriş kartı gereksizdi. Kalan kartlar: **Instagram, TikTok, Facebook**.
- Başlık açıklaması, bağlantı kutusu ipucu ve README bu listeye göre güncellendi. `Cerez.kt`'nin YouTube çerezlerini `cookies.txt`'e yazması **duruyor** (Tarayıcı'da YouTube'a giriş yapılırsa yt-dlp yine kullanır).

**6.27**
- **Servis listesine dönmenin görünür yolu eklendi.** Sosyal bölümünde üst çubuğa **`☰` (Servisler)** düğmesi geldi: sayfa geçmişi ne olursa olsun tek dokunuşla servis kartlarına döner. **Servis adına** (üst çubuktaki yazı) dokunmak da listeye döndürür.
- **Android geri tuşu artık Sosyal bölümünde çalışıyor:** önce sayfa geçmişinde geri gider, geçmiş bitince servis listesine döner, listede de değilse eskisi gibi İndirmeler sekmesine geçer. (Önceden geri tuşu doğrudan İndirmeler'e atlıyordu.)
- Liste ekranındayken geri tuşu servis listesine "takılıp kalmıyor" (normal sekme davranışına düşüyor).
- Not: **"ilk serviste takılı kalma" hatası 6.26'da düzeltildi** (servis açılırken WebView uyandırılıyor: `onResume` + `resumeTimers`, `stopLoading`, `clearHistory`). 6.26 kurulu değilse önce onu kurmak gerekir.

**6.26**
- **“Sosyal bölümünde ilk girdiğim serviste takılı kalıyor” düzeltildi.** Sebep: servis listesine dönerken (`‹ Geri`) WebView duraklatılıyor (`onPause` + `pauseTimers`); başka bir karta dokununca WebView hiç uyandırılmadığı için yeni sayfa yüklenmiyor, ekranda **önceki servisin sayfası** kalıyordu (Instagram'a gir → çık → YouTube'a bas → yine Instagram). Artık `ac()` başında WebView uyandırılıyor (`onResume` + `resumeTimers`), süren yükleme durduruluyor (`stopLoading`), önceki servisin sayfa geçmişi temizleniyor (`clearHistory`) ve servisin ilk sayfası bitince geçmiş yeniden temizleniyor — böylece `‹ Geri` başka bir servisin sayfasına değil doğrudan servis listesine döner. İlk sayfa hâlâ yükleniyorken Geri'ye basılırsa yükleme iptal edilip listeye dönülür.

**6.25**
- **Yeni “Sosyal” sekmesi** (alt menüde, Tarayıcı'nın yanında): Instagram, TikTok ve Facebook için uygulama içinden **hesaba giriş** yapılan gömülü tarayıcı. Kart üzerinde hesabın bağlı olup olmadığı görünür (çerezden okunur: Instagram `sessionid`, TikTok `sessionid/sid_tt`, Facebook `c_user`).
- **Neden gerekli:** bazı videolar dışarıdan (hesap olmadan) görünmez — gizli profiller, üyelere özel YouTube videoları, yaş sınırlı içerik, arkadaşlara açık Facebook gönderileri. Giriş aynı WebView'de yapıldığı için siteye normal tarayıcıdan girer gibi gezilir.
- **Giriş bilgisi yt-dlp'ye geçer:** `Cerez.kt` artık her zaman sosyal alan adlarını (`instagram.com`, `tiktok.com`, `facebook.com`, `youtube.com`, `x.com` …) `cookies.txt`'e yazar; böylece “Bu sayfayı indir” dediğinde yt-dlp **hesap oturumuyla** çalışır. Çerezler yalnız cihazda kalır, hiçbir sunucuya gönderilmez.
- **Fotoğraf indirme** (`kind=resim`): Instagram/TikTok/Facebook gönderilerindeki fotoğraflar. Python'da yeni `gorsel_indir()` — içerik-tipinden uzantı seçer (`.jpg/.png/.webp/.gif/.avif`), gerekli `Referer`/`Origin` başlıklarını ekler. `Medya.mime()` ve temizlik listesi fotoğraf uzantılarıyla genişletildi.
- **Sayfadaki medyayı topla:** Sosyal bölümündeki tarayıcıda sayfa açılınca JS ile `<video>`/`<source>`/`<img>`/`og:image`/`og:video` ve `.mp4` bağlantıları toplanır; sağ altta **sürüklenebilir baloncuk** kaç medya bulunduğunu gösterir (konum `balon_sosyal` prefs'te hatırlanır). Baloncuğa dokun → “Bu sayfayı indir (hesap oturumuyla)”, yakalanan HLS/DASH akışları (kalite penceresi) ve sayfadaki videolar/fotoğraflar.
- **Hızlı bağlantı:** Sosyal başlıktaki “Bağlantıyı yapıştır” alanı, normal “Bağlantıdan indir” akışına devreder (kopyala‑yapıştır ile de indirebilirsin).
- **Sekme değişince video durur:** Sosyal tarayıcı da 6.24'teki kurala uyar — başka sekmeye geçince veya arka plana alınınca WebView'deki ses/video duraklar.
- Doğrulama: `gorsel_indir` yerel HTTP sunucusuyla denendi (PNG → `Deneme fotosu.png`, 2012 bayt, `tip: image/png`; 404 → temiz `{"hata": "HTTPError..."}`). Python `py_compile` temiz, XML'ler ayrıştırıldı, CI yeşil.

**6.22**
- **"Yeni video indirirken önceki videonun adı yazıyor ve 'bu zaten indirildi' diyor" düzeltildi.** Kök neden tek satır: `Depo.yinelenen()` adres karşılaştırması için `url.substringBefore("?")` yapıyordu, yani **sorgu kısmını tamamen atıyordu**. YouTube'da video kimliği tam da sorgudadır (`watch?v=5fsczyAZ7tQ`) → **bütün YouTube videoları** `https://www.youtube.com/watch` olarak görünüyor, ilk indirdiğin video her yeni videoda "zaten indirildi" diye karşına çıkıyordu (uyarıda da eski kaydın adı yazıyordu).
- Yeni `Depo.urlKimlik(url)`: şema/host/künye korunur (host küçültülür), sorgu parametrelerinden yalnız **imza/token/izleme** parametreleri atılır (`s`, `o`, `token`, `sig`, `expires`, `t`, `ref`, `utm_*`, `fbclid`, …), **kimlik taşıyanlar** (`v`, `list`, `id`, …) aynen kalır. YouTube'un aynı videoya giden bütün adresleri (`youtu.be/ID`, `/shorts/ID`, `/embed/ID`, `m.youtube.com/watch?v=ID`, `&t=45s`) tek kimliğe indirilir.
- `Depo.yinelenen` artık ad benzerliğini **yalnız aynı sitede** ve ad anlamlıysa dikkate alıyor (6.19'daki "genel ad" kuralı duruyor: `master`, `index`, `video` gibi adlar asla sayılmaz).
- `DownloadService.anahtar` da aynı kimliği kullanıyor → aynı video farklı bir bağlantı biçimiyle (`youtu.be/...`) ikinci kez kuyruğa eklenmiyor.
- Doğrulama (Java ile aynı mantık, 18 vaka): YouTube farklı videolar **ayrı**, aynı video (`youtu.be`/`&t=`/`m.`/`shorts`) **aynı**; bir film sitesindeki farklı filmler **ayrı**, aynı film (`?ref=1` farkıyla) **aynı**; aynı başlıklı iki video farklı sitede **ayrı**; `master 1080p` gibi genel adlar **sayılmaz**. Ekran görüntüsündeki durum (eski kayıt "Tarihin EN BÜYÜK Borç Krizi", yeni "Türkiye Zengin AMA Sen Hariç") artık **yinelenen sayılmıyor**.
- Başka hiçbir ayar/davranış değiştirilmedi (6.21'deki kesit ve iki-parça akışı aynen çalışıyor).

**6.21**
- **"Başlangıç / bitiş süresi belirleme çalışmıyor" düzeltildi.** Kök neden: `bas`/`son` değerleri yalnızca **ffmpeg** yolunda (`_ffmpeg_hls`) ve yt-dlp'nin `download_ranges` seçeneğinde kullanılıyordu. Cihazda ffmpeg çalışmadığı ve film siteleri **parça (segment) yolundan** indiği için kesit hiçbir şey yapmıyordu. Artık:
  - `parse_m3u8` her parçanın süresini (`EXTINF`) saklar; `_indir_pl` yalnız **istenen aralığı kapsayan parçaları** indirir (2 saatlik filmde 30 dk'lık bölüm için tamamı inmez).
  - `_mp4_yaz`/`ts_mp4`/`mp4_birlestir` **kesit kırpma** destekler: başlangıç için kareler silinmez (B-kareli akışta çözme bozulur), MP4 **edit list** (`elst media_time`) ile ilk `bas` saniye atlanır; bitişten sonraki örnekler hiç yazılmaz. Yani yeniden kodlama olmadan kare-hassas kesim.
  - YouTube'da yt-dlp'nin `download_ranges` seçeneği ffmpeg istediği için artık oraya kırpma VERİLMEZ; dosya indirilir, kesit kendi muxer'ımızda uygulanır.
  - Tek dosya (`kind=dosya`) ve fMP4 (`.m4s`) akışlarda da kesit kırpılır.
  - Kesit varsa dosya adına aralık eklenir (`Oluduren Sis 1080p [0:30-1:30]`) — aynı filmin iki parçası birbirinin üzerine yazılmaz.
- **Aynı video indirilirken tekrar eklenebilir.** `DownloadService.ekle` yinelenen kontrolü artık `adres + baslangic + bitis + bicim` anahtarına bakıyor; aynı filmi **iki parca** halinde (ör. 0–1:00 ve 1:00–2:00) arka arkaya kuyruğa ekleyebilirsin. Tamamen aynı aralık ikinci kez eklenirse yine "Bu adres zaten kuyrukta" der.
- Doğrulama (sandbox, 60 sn'lik HLS test akışı, 15+16 parça): kesit `10-30 sn` → yalnız **12 parça** indirildi (tamamı 31'di), çıktı **20,0 sn**; kareler tam videonun 10–30 sn dilimiyle **500/500 aynı**; ses hizası 0,0 sn (örnek bazlı doğrulama). Uç durumlar: `bas=48` → 12 sn, `son=12` → 12 sn, `bas>son` → "Bitis zamani baslangictan kucuk", `bas=200` → "Aralikta parca yok (video 60 sn)". YouTube (ffmpeg'siz): `10-25 sn` → **15,007 sn**, 450 karenin **450'si referansla birebir aynı**.

**6.20**
- **YouTube videoları eski uydu alıcılarında (Botech BS 5000HD vb.) açılmıyordu — kök neden bulundu.** YouTube'un DASH dosyaları **parçalı (fragmented) MP4**'dir ve H.264 **B-kare** içerir. 6.7'den 6.19'a kadar ses+video Android'in `MediaMuxer`'ı ile birleştiriliyordu; MediaMuxer örnek zamanlarının **artan** olmasını zorunlu tuttuğu için `kopyala()` fonksiyonu "geri giden" damgalı kareleri **atıyordu**. Ölçüm: indirilen videoda 22450 karenin **10057'si (%44,8)** (720p60'da 44900 karenin **22193'ü, %49,3**) eleniyordu → dosya bozuk/oynatılamaz. film/dizi sitelerinden gelen HLS akışları ise `TS → ts_mp4` yolundan geçtiği için doğru üretiliyordu ve cihazda açılıyordu. **Çözüm:** yeni saf-Python MP4→MP4 birleştirici (`_M4Oku` / `_M4VK` / `_M4AK` / `mp4_birlestir`): fMP4 (`moof`/`trun`/`tfdt`) **ve** düz MP4 (`stbl`) okuyucu; `avcC`/`hvcC`/`esds` girdiden birebir korunur, **DTS/PTS (ctts) doğru** yazılır (`_mp4_yaz`). Doğrulama: 144p ve 720p60 YouTube videoları için çıktı **ffmpeg'in kendi remux'u ile framemd5'te birebir aynı** (22450/22450 ve 44900/44900 kare), ses md5 aynı, decode hatasız. Yedek yol (MediaMuxer) için de `kopyala()` artık kare **atmıyor**, damgayı ileri zorluyor.
- **Ayarlar → "Eski cihaz uyumu (uydu alıcısı / TV)"** anahtarı eklendi. Açıkken YouTube indirmeleri **H.264 Main profil, en çok 30 fps, en çok 1080p** ve AAC ses seçilir (eski alıcılar 60 fps ve High profil (avc1.6400xx) akışları çözemez). Kalite düşebilir — istenmezse kapatılır. HLS (film siteleri) akışlarında kodlayıcı parametresine dokunulmaz.
- Doğrulama (sandbox): `download()` ffmpeg'siz uçtan uca çalıştırıldı → `{"dosya": "…/Deneme.mp4"}` (15,7 MB), `MP4'e ceviriyor` aşaması görüldü; `uydu` seçicileri yt-dlp simülasyonuyla doğrulandı (fps ≤ 30 + `avc1.4d` Main tercih ediliyor; 720p60'lık videoda 480p30'a düşüyor — beklenen sonuç).

**6.19**
- **"Farklı video indirsem de önceki videonun adını yazıp 'bu video zaten indirildi' diyor" düzeltildi.** Kök neden iki katmanlıydı: (a) tarayıcı yakalamasında dosya adı **manifest dosyasının adından** geliyordu (`master.txt`, `index.m3u8`, `videoplayback`) — film/dizi sitelerinde her film aynı adı alıyordu; (b) `Depo.yinelenen` ad **benzerliğini** de "yinelenen" saydığı için ikinci film ilk filmin kaydıyla eşleşiyordu. Artık ad **sayfa başlığından / adresin son parçasından** üretiliyor (`Ad.kt`), ve yinelenen kontrolü adı yalnız **anlamlı** ise dikkate alıyor (`master`, `index`, `video` gibi genel adlar sayılmaz).
- **Film/dizi adı otomatik yazılıyor.** Sayfa başlığı temizlenir (`izle`, `full hd`, `türkçe dublaj`, `| site adı`, `- site adı` gibi ekler atılır); dizi ise sezon/bölüm kalıbı bulunup ada yazılır: `Dexter 1. Sezon 5. Bölüm izle | ...` → **`Dexter S01E05`**; film ise adı olduğu gibi kalır: `Bir Film (2024) Full HD izle` → **`Bir Film (2024)`**. Desteklenen kalıplar: `S01E05`, `1x05`, `1. Sezon 5. Bölüm`, `Sezon 1 Bölüm 5`. Kalite eki (`720p`) yine sona eklenir. **Değiştirmek istersen** kalite penceresinden sonra çıkan "Dosya adı" penceresinde metin düzenlenebilir (eskiden olduğu gibi).
- **YouTube `Requested format is not available` düzeltildi.** Bazı YouTube videoları **yalnız DASH** (video-only + audio-only) format sunar; tek dosyada ses+video (`best`) hiç yoktur. ffmpeg çalışmayan cihazlarda eski kod `best[...]` seçicisine düşüyor, o seçici hiçbir zaman eşleşmediği için bu mesaj çıkıyordu ve **asıl sebep gizleniyordu**. Artık parçalı indirme kademeli seçicilerle denenir (önce `avc1/mp4`, sonra her kodek, sonra tek dosya), her parça **3 kez** tekrar denenir (YouTube ara sıra 403 veriyor), ve başarısız olursa **gerçek hata** (ör. `HTTP Error 403`) gösterilir.
- **Arka plan sağlamlaştırması.** Servis çalıştığı sürece CPU uyanık tutulur (servis seviyesi `PARTIAL_WAKE_LOCK`; iş başına kilit 2 saat → 6 saat), `stopWithTask="false"`, uygulama son uygulamalar listesinden kapatılırsa olay kaydına yazılır ve indirmeler sürer. Ayrıca tanı için: arka plana geçerken kaç işin sürdüğü ve birleştirmenin başladığı **Olay kaydı**'na yazılır.
- Doğrulama (sandbox): `Ad` mantığı Java ile aynı regex'lerle test edildi (11 örnek: `Dexter S01E05`, `Bir Film (2024)`, `generikMi("master 1080p")=true`, `generikMi("Dexter S01E05")=false`); gerçek YouTube videosu (`5fsczyAZ7tQ`, DASH-only) ile `_indir_parcali` ve `download()` ffmpeg'siz çalıştırıldı → `v.mp4` (h264, 748 sn) + `a.m4a` (aac) indi, `{"parcalar": [...], "birlestir": 1}` döndü.

**6.18**
- **"Birleştirmeye gelince MP4 yapmıyor, sonra %0'a dönüp videoyu tekrar indiriyor" düzeltildi.** Kök neden: parçalar tek dosyaya birleştirildikten sonra `.part` dosyaları siliniyor; birleştirme (MP4) adımı düşünce hata yanıtında `devam` **boş** dönüyordu (eski kod yalnız `.part` dosyalarına bakıyordu). Böylece "Yeniden dene" yeni bir geçici klasör açıp **1,4 GB'lık filmi baştan** indiriyordu. Artık: (a) birleştirilmiş `v.ts/a.ts` dosyaları **imzalı bir "hazır" işaretiyle** diskte kalır (`<ad>_hazir.txt`), sonraki denemede segmentler **hiç indirilmez**; (b) hata yanıtı birleştirilmiş dosya varken de `devam` döndürür; (c) `ts_mp4`/`ts_birlestir` neden düştüğü `mp4_hata` alanıyla uygulamaya bildirilir → **Ayarlar → Olay kaydı**'nda `mp4 cevrilemedi: ...` satırı görünür.
- **Uygulama kapanırsa da devam eder.** Python artık kullandığı geçici klasörü `son_klasor(url)` ile bildirir; uygulama bunu işin kaydına (`devam`) yazar. İndirme/birleştirme sırasında uygulama kapatılsa bile açılışta iş **kaldığı yerden** sürer.
- **`ts_mp4` artık HEVC (H.265) da yazıyor.** Eskiden HEVC akışta "video kodegi H.264 degil" deyip düşüyordu; artık `hvc1` + `hvcC` (VPS/SPS/PPS, `nuh_layer_id`/profil/level SPS'ten okunur, bit derinliği ve kroma biçimi dahil) üretiliyor.
- **Zaman damgası düzeltmeleri:** PES başlığında PTS/DTS olmayan kareler artık `TypeError` atmıyor (önceki kareden devam eder); geriye atlayan DTS (kesinti/sahne geçişi) nominal kare süresi kadar ileri otelenir; `PTS < DTS` durumu "negatif zaman damgası farkı" hatası vermez. Üçü de eskiden **tüm** birleştirmeyi düşüren durumlardı.
- Doğrulama (sandbox): (1) 75+76 parçalı 1080p H.264/AAC akış, birleştirme 2,6 sn, çıktı ffmpeg ile çözülüyor; (2) birleştirme yapay olarak bozuldu: 1. deneme 154 parça isteği, `devam` döndü → 2. deneme **3 istek** (yalnız playlist'ler), 0,8 sn'de `.mp4`; (3) 37 parça + aynı 37 parça (PTS sıfırdan başlıyor, kesinti): 7400 kare, 300 sn, çözümleme hatasız; (4) HEVC 720p: `framemd5` ffmpeg remux'u ile **500/500 kare birebir aynı**, ses md5 aynı.

**6.17**
- **"Devam edince sıfırdan indiriyor" düzeltildi.** `_indir_pl()` bekleyen parçaları korumak için bir "plan imzası" tutuyor (`v_plan.txt`); imza **parça yollarını da** içeriyordu. CDN'ler imzalı (token'lı) yollar verdiği için ikinci istekte yollar değişince "playlist değişti" sanılıp **tüm `.part` dosyaları siliniyor**, indirme sıfırdan başlıyordu. Artık imza yalnız **parça sayısı + uzantı** (`20|.ts`); eski md5 biçimi de geçerli sayılır (yükseltmeden sonra bir kez silinmesin).
- **Birleştirme sırasında "Durdur" artık gerçekten durduruyor.** `ts_mp4()` içine iptal denetimi + ilerleme bildirimi eklendi (`%96 → %99,5`). Eskiden birleştirme sırasında Durdur'a basmak işi kesmiyordu; birleştirme bitiyor, sonra uygulama geç gelen duraklatmayı işleyip işi "duraklatıldı" sayıyor, geçici klasör silinmiş olduğu için "Devam" **sıfırdan** indiriyordu. Şimdi: birleştirme iptal edilir, parçalar diskte kalır, "Devam" kaldığı yerden (parçalar hazır) birleştirir.
- **Dosya hazırsa geç gelen Durdur dosyayı çöpe atmaz** (`hazirDosya` denetimi): birleştirme bittikten sonra gelen duraklat/iptal yok sayılır, iş tamamlanmış sayılır.
- **Temizlik, duraklatılmış işlerin parça klasörlerine dokunmaz** (`Medya.temizle` → `Bekleyen` içindeki `devam` yolları korunur). Eskiden 6 saatlik `.tmp_` kuralı, ertesi gün "Devam" dendiğinde klasörü silinmiş buluyordu.
- Doğrulama (sandbox, sahte HLS + gerçek H.264/AAC TS): token'lı yollarla 20 parçalı akışta duraklat → devam: **20 değil 8 istek** (12 parça korundu); eski md5 imza dosyası olan klasör de 8 istek; parça sayısı değişince 20 istek (doğru silme). Birleştirme sırasında `iptal`: `IPTAL:duraklat` + `devam` klasörü (`v.ts`, `a.ts`), devam edince `Film.mp4` (60 sn, h264+aac, ffmpeg doğruladı).

**6.16**
- **İndirme kartında "Durdur" düğmesi.** İndirmeler listesindeki her kartta artık **Durdur** var (yanında Sil). Durdurulan işin yarım parçaları diskte kalır; kart "Duraklatıldı" olur ve düğme **Devam**'a döner — devam edince **kaldığı yerden** iner (HLS segment checkpoint'i, düz dosyada HTTP Range). Diğer indirmeler etkilenmez: durdurma **URL bazlı** kapsandı (`iptal(neden, url)`), aynı anda inen diğer videolar çalışmaya devam eder.
- Uzun bas menüsüne "Durdur (kaldığı yerden devam eder)" ve "Devam ettir" eklendi. "Sil" artık çalışan indirmeyi de iptal eder (eskiden arka planda devam ediyordu). Üst özet satırı "N duraklatıldı" gösterir.
- Duraklatılan işler uygulama kapanıp açılınca kaybolmaz (kart olarak geri gelir). Yalnızca **tüm** işler duraklatılmışsa kuyruk global duraklamış sayılır.
- **Eşzamanlı indirme sınırı 4 → 10.** Ayarlar → "Aynı anda indirme" kaydırıcısı 1–10 arası (eski 4 tavanı yüzünden 10 isteyen kullanıcı olamıyordu); iş havuzu da 10 iş parçacığına çıkarıldı. "Aynı siteden eşzamanlı" listesi de 1–10 (veya "sınır yok").
- Doğrulama (sandbox, yerel HLS sunucusu): iki paralel indirmeden biri URL ile durduruldu → durdurulan `IPTAL:duraklat` + `devam` klasörü döndü, **diğeri başarıyla indi**; durdurulan iş `devam` ile tekrar başlatılınca 8/10 parça hazır olduğu için 0,5 sn'de tamamlandı (baştan indirseydi ~4 sn).

**6.15**
- **"Bölümleri topla" düzeltildi.** WebView `evaluateJavascript` sonucu JSON olarak kodlar; JS `JSON.stringify(dizi)` döndürünce Kotlin'e gelen şey JSON dizisi değil **kaçışlı bir string**'di → `JSONArray(sonuc)` her seferinde hata veriyor, "Bağlantı bulunamadı" diyordu. Artık sonuç `JSONTokener` ile iki adımda çözülüyor. Ayrıca toplayıcı JS genişletildi: bağlantı metni "Bölüm/Sezon" olanlar, `data-url/data-href/data-src/data-episode`, `option value` gibi gizli adresler de toplanıyor; `.js/.css/.png` gibi dosyalar eleniyor.
- **Geçmiş → "İndirilen veri" kartı.** Kullanıcının gördüğü ilk satır: toplam indirilen boyut, kaç video, en çok içerik indirilen 2 site, geçmişteki kayıt toplamı ve boş alan. Karta dokununca site site tam döküm + en büyük dosya açılır.
- **Zorunlu güncelleme.** Yeni sürüm yayınlandığında uygulama açılmıyor: ekranı kaplayan, kapatılamayan bir diyalog çıkıyor ("Güncelleme gerekli: vX.Y") — "İndir" APK'yı açar, "Çıkış" uygulamayı kapatır. Uygulama içi "atla / sonra" düğmeleri kaldırıldı. Karar bir kez "zorunlu" diye kaydedilir; **internet olmasa da** geçerlidir. Sunucuya hiç ulaşılamıyorsa ve kayıt yoksa uygulama normal açılır.
- **GitHub üzerinden hata / istek.** Ayarlar → Geri bildirim: "Hata bildir (GitHub)" ve "Özellik iste (GitHub)" — GitHub'ın önceden doldurulmuş `issues/new` formu açılır (sürüm, Android, cihaz, ffmpeg, boş alan, son olaylar gövdeye eklenir; silinebilir). Hata görüntüleyicideki "Paylaş" artık "GitHub'a hata bildir" seçeneğini de sunuyor. Hesap/anahtar gerekmez; gönderim tarayıcıda GitHub oturumunla yapılır.

**6.14**
- **MP4 artık saf Python üretiliyor** (ffmpeg'siz, MediaMuxer'siz). Cihazda ffmpeg çalışmadığı için video (H.264) + ses (AAC/ADTS) TS parçaları okunup **doğrudan `.mp4`** yazılır (`ts_mp4()`): PES → AVCC dönüşümü, `avcC` (SPS/PPS), `esds`/AudioSpecificConfig, `stts`/`ctts`/`stss`/`stsc`/`stsz`/`stco`, düzenleme listesi (B-kare gecikmesi kırpılır), 90kHz video + örnekleme hızı ses zaman tabanı.
- Böylece "MP4 seçtim .ts indi" ve "dosya oynatılamıyor" sorunları biter: `.ts` çıktısı Android'in ayrıştırıcısında geçmiyordu, MediaMuxer'in ürettiği dosya da bu cihazda açılmıyordu.
- Doğrulama: `ffmpeg`'in kendi remux'u ile **kare kare aynı** (`framemd5` 899/899 eşleşme) ve ses `md5` aynı; 25 fps ve 29.97 fps, 44.1/48 kHz, mono/stereo, B-kareli, HLS parçalı akışlarda test edildi.
- Desteklenmeyen kodek (HEVC, AC-3…) → eski yol: iki TS birleştirilir (`.ts`) ve MediaMuxer ile MP4 denenir; veri kaybı yok.

**6.13**
- Ayarlar'daki ffmpeg düğmesi artık **30 MB indirmez**: çalışan ffmpeg varsa sürümünü söyler ("ffmpeg hazır: 7.0.2 (gomulu)"), yoksa nedenini yazar (gömülü ikili de bu cihazda başlamıyor → MediaMuxer/`ts_mp4` yolu kullanılıyor).

**6.12**
- **"MP4 seçtim, .ts indi" düzeltildi.** `.ts` → MP4 çevirisi (MediaMuxer remux) izleri **sırayla** okuyordu; bir izin sonuna gelince okuma konumu dosyanın sonunda kalıyor, ikinci iz (ses) hiç okunmuyordu. Muxer'da ornek yazilmamis iz kaldigi icin `stop()` patliyor ve dosya `.ts` olarak kaliyordu.
- Artık tüm izler **birlikte seçilir**, ornekler geliş sırasına göre (`sampleTrackIndex`) yazılır.
- İki deneme: (1) zaman damgaları olduğu gibi, (2) olmazsa monotonik düzeltme (`+1 µs`).
- Çeviri başarısız olursa neden artık kayda geçer (`ornek yazilamadi: ... (iz, #n)` / `iz bos kaldi: n`).
- `.ts` çıktı `.mp4`'e dönüşürse eski `.ts` silinir.

**6.11 — yeni arayüz**
- Yeni palet: derin yeşil-siyah zemin (`#0A0F0C`), canlı yeşil vurgu (`#3FBE76`), yumuşak yüzeyler
- Alt menü: üst köşeleri yuvarlatılmış yüzen çubuk, seçili öğede hap biçimli gösterge
- Başlıklar büyütüldü (26sp, sıkı harf aralığı), sürüm rozeti ve özet tek satırda
- Arama kutusu hap biçiminde, büyüteç simgesiyle; 48dp dokunma yüksekliği
- İndirme kartları: 18dp köşe, 76dp kapak, sağda yüzde, altta ince ilerleme çubuğu
- Tarayıcı: hap adres çubuğu, yuvarlak "Git" düğmesi, işlemler hap düğmeler oldu
- Geçmiş: hap biçimli sekme seçici, ikonlu arama
- Boş durum: halka içinde simge + açıklama
- Ayarlar bölümleri 18dp yuvarlatılmış kartlara alındı
- Tüm `id`'ler ve davranışlar aynı: işlevsellik bozulmadı

**6.10**
- **Sessiz `.ts` düzeltildi** (ayrı ses / “Orijinal Audio”): Python'a gerçek bir **MPEG-TS birleştirici** eklendi. İki TS (video + ses) PTS sırasına göre tek programa, iki PID'ye (0x100 video / 0x101 ses) yazılır; PAT+PMT yeniden üretilir. Böylece tek dosyada **hem görüntü hem ses** olur.
- Eski “iki dosyayı bayt bayt ekle” yedeği kaldırıldı — oynatıcılar ilk programı açtığı için **sessiz** dosya üretiyordu.
- `.ts` çıktı otomatik **MP4'e remux** denenir (MediaMuxer, iki iz birlikte); olmazsa sesli `.ts` kalır.
- MediaMuxer başarısız olursa artık sessiz dosya değil, Python TS birleştirici devreye girer.

**6.9**
- **Birleştirme hatası düzeltildi** (`Error during stop(), muxer would have stopped already`): zaman damgaları normalize edilir, kodek desteği önceden kontrol edilir, hata olursa **TS bayt birleştirme** yedeğine düşülür — dosya her durumda sesli ve oynatılabilir çıkar
- **Ayrı ses indirme**: sesi ayrı akış olarak sunan sitelerde kalite listesinde “Ses — Türkçe / Orijinal” satırı çıkar; ses akışı indirilip **MediaMuxer ile m4a**'ya paketlenir (ffmpeg gerekmez)
- **`.txt` manifest desteği**: `master.txt`, `sublist_2.txt`, `index.txt` gibi manifest adları artık yakalanır ve kalite/süre/boyut bilgisi gösterilir
- **Kalite listesinde uzantı**: her satırda `.ts` / `.m4s` / `.mp4` etiketi
- **Altyazıları .srt indir**: VTT ve `sublist*.txt` altyazı listeleri indirilip birleştirilir, **ffmpeg olmadan** SRT'ye çevrilir; videonun yanına ve `Downloads/Viddown`'a yazılır
- Altyazı adresleri yakalama listesinde ayrı gösterilir; tek bir VTT'ye uzun bas → “Altyazı (.srt) indir”

**6.8**
- **"Tekrar tekrar indiriyor" düzeltildi** (film/dizi siteleri): hata alınca yarım kalan parçalar artık silinmez; yeniden deneme **kaldığı yerden** sürer
- HLS'te strateji baştan seçilir: şifresiz akış → parça yolu (devam edebilir), AES-128 → ffmpeg. Çalışmayan ffmpeg ile boşuna indirmeye başlanmaz
- ffmpeg çalışmasa bile **ayrı sesli HLS** indirilir: video+ses ayrı iner, MediaMuxer birleştirir (`Ses ayri akista: ffmpeg gerekli` hatası bitti)
- fMP4/CMAF (`EXT-X-MAP`) desteği: init segmenti parçalardan önce yazılır
- Aynı adres kuyrukta/çalışıyorsa **ikinci kez eklenmez**
- Kalıcı hatalarda (403, DRM, izin, birleştirme) yeniden deneme yapılmaz; sadece geçici ağ hatalarında denenir
- Geçici klasör temizliği 6 saatten eskilerle sınırlandı (devam eden filmin parçaları silinmiyor)
- Playlist değişirse (bölüm sayısı/yolları farklı) eski parçalar otomatik atılır

**6.7** (özet)
- YouTube altyazı seçimi (elle + otomatik diller), `.srt`/`.vtt` videonun yanına
- Hata görüntüleyici (tam metin, kopyala/paylaş)
- ffmpeg gerçekten çalışıyor mu testi + MediaMuxer ile birleştirme (`ffmpeg is not installed` bitti)

**6.5**
- Arka plan takibi (WorkManager, 6 saatte bir) — uygulama kapalıyken de yeni bölüm bulunur
- Gerçek duraklat/devam: HLS'te inmiş parçalar saklanır, düz dosyalarda HTTP Range
- Altyazı: videoya gömme + ayrı `.srt`; oynatıcıda CC düğmesi
- Arka planda ses çalma (bildirimden duraklat/devam/kapat)
- Geçmiş → Diziler: bölümler dizi başlığı altında katlanır
- Tek dokunuşla indir, toplu kuyrukta durdur
- Haftalık otomatik yedek (`Downloads/Viddown/Yedek`)
- Uygulama içinden ffmpeg güncelleme (6.x statik ikili, `-bandwidth` desteği)
- Paralel indirme düzeltmesi (6.4.1): bloklamayan dağıtıcı, varsayılan 3 eşzamanlı

## Yasal uyarı

Bu araç yalnızca **kendi içeriğinizi** veya indirmeye izin verilen içerikleri kaydetmek içindir.
Telif hakkıyla korunan içerikleri izinsiz indirmek birçok ülkede yasa dışıdır.
Sorumluluk kullanıcıya aittir; geliştirici bu kullanım için sorumluluk kabul etmez.

## Lisans

GPL-3.0 — [LICENSE](LICENSE) dosyasına bakın.

Uygulama gömülü **FFmpeg** ikilisi içerir (LGPL/GPL, bkz. [NOTICE](NOTICE)).
