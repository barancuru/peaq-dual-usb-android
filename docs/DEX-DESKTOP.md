# DeX masaüstü ve kısmi güncelleme (v0.6, 28 Kasım 2026)

Bu belge `v0.6-dex-desktop` dalındaki işi özetler. v0.43 durumunun üzerine kurulur.

## 1. Sonuç

- İki panel artık iki bağımsız **Samsung DeX masaüstü** gösteriyor: başlatıcı, görev çubuğu, pencereler.
- Bluetooth fare iki panel arasında Android'in kendi ekran yerleşimiyle (display topology) geçiyor. Elle yazılmış KVM katmanı gerekmiyor.
- Telefon dokunmayla ayrı kullanılıyor; fare telefon ekranına geçmiyor (telefon yerleşimde değil).
- Kodlayıcı hızlandırıldı. Gözlenen değerler (0.48, iki panelde video): fare/arayüz 25–40 kare/sn, tam ekran video 17–24 kare/sn.

## 2. Sanal ekran bayrakları (Android 17, One UI)

Helper `dex` argümanıyla ekranları şu bayraklarla açar:

`VIRTUAL_DISPLAY_FLAG_PUBLIC | VIRTUAL_DISPLAY_FLAG_TRUSTED | (1<<17) ALLOWS_CONTENT_MODE_SWITCH | VIRTUAL_DISPLAY_FLAG_SUPPORTS_TOUCH`, 1920×1080, 160 dpi.

`OWN_CONTENT_ONLY`, `PRESENTATION` ve `SHOULD_SHOW_SYSTEM_DECORATIONS` **olmamalı**. Kural telefonun `services.jar` ve `framework.jar` dosyalarından rea + jadx ile okundu:

| Yer | Kural |
|---|---|
| `DisplayContent.allowContentModeSwitch` | Ekran `FLAG_ALLOWS_CONTENT_MODE_SWITCH` (32768) taşımalı, güvenilir ve özel olmamalı, `FLAG_SHOULD_SHOW_SYSTEM_DECORATIONS` (64) taşımamalı. |
| `RootWindowContainer.setShouldShowSystemDecorationsForNewDisplay` | Sistem süslemesi açılan ekran `onDisplayBelongToTopologyChanged` ile yerleşime eklenir; Samsung burada DeX başlatıcısını açar. |
| `DisplayTopologyCoordinator.isDisplayAllowedInTopology` | Sanal ekran (tip 5) genişletilmiş ekran izni açıkken kabul edilir. |
| `VirtualDisplayAdapter` | `touch = (flags & SUPPORTS_TOUCH) ? VIRTUAL : NONE`. Girdi viewport'u yoksa fare imleci çizilmez (`resourcesLoaded: false`). |

Girdi tarafına giden ilk yerleşim grafiği ikinci ekranı kaçırabiliyor (`AdjacentDisplays: []`). Helper bu yüzden READY'den 1,5 sn sonra yerleşimi yeniden gönderir ve B'yi A'nın soluna koyar (`TOPOLOGY B|A`). `ab` argümanı B'yi sağa koyar. Aynı iş için tek başına araç: `tools/dex-probe/TopoTool.java`.

Telefonda yapılan ayarlar: `force_desktop_mode_on_external_displays=1`, `enable_freeform_support=1` (geri almak için `settings put global … 0` ve `settings delete global enable_freeform_support`).

## 3. Akış hattı (0.44 → 0.50)

| Sürüm | Değişiklik | Etki |
|---|---|---|
| 0.44 | Yeni kare sınırı 10 → 30 fps; değişmeyen kare yine 10/s keep-alive | `KeepAliveTest` |
| 0.45 | Karo **konum önbelleği**: değişmeyen karo baytları yeniden kullanılır | Boştaki panel %90 → %4 işlemci |
| 0.46 | Değişen karolar paralel kodlanır | Video 7,8 → 19 fps |
| 0.47 | Ham RGBA kare halkası (kopya/ayrım yok), renk dönüşümü yalnız değişen karoda | Görüntü iş parçacığı %82 → %20 |
| 0.48 | libjpeg `jfdctint` tamsayı DCT, kelime tabanlı Huffman yazıcısı | Tek çekirdek 22,7k → 45k karo/sn |
| 0.49 | Sütun bayt önbelleği; kare birleştirme sütun başına tek kopya | 750 karo/kare: 15,0 → 11,6 ms |
| 0.50 | **Deneysel seyrek kip** (varsayılan kapalı, §4) | Model testinde veri ¼ |

Her adımın testi depoda: `IncrementalEncodeTest`, `AbgrFrameTest`, `DctTest`, `KeepAliveTest`, `SparseModelTest`; ölçüm: `EncodeBench`, `FrameOverheadBench`, `EncodeSame`.

## 4. Kısmi güncelleme (üretici `libjxenc1.0.so`, SHA-256 62ce0998…cab)

Ghidra 12.2 ile statik okundu. Üretici kodu depoya alınmadı; yalnız davranış:

- **Kare biçimi aynı:** `BlockEncoder::Compress` yalnız kodlama listesindeki karoları yazar. Liste girdisi `karo<<3 | tip`; tip 4 atlanır. Her kayıt: başlık + tarama. **Son yazılan** kaydın başlığına `0x08000000` eklenir. Kare `0xffffd9ff` ile 128 bayta tamamlanır.
- **Başlık:** `0xd0000000 | (karo&0xffff)<<10 | (boyut−4)&0x3fc | tip&3`. Tip 0 = 768 baytlık ham karo (`0xd00002fc`). `0x04000000` biti korunur ama ayarlandığı yer bulunmadı (0 kabul edildi).
- **Fazladan bayt:** `usbdev::Write` her zaman `uzunluk+1` gönderir. 128'in katı kare hiçbir zaman tam USB paketinde bitmez. Kodumuzdaki "anlamı çözülmemiş aktarım baytı" budur.
- **Normal kip seyrektir:** `EncodeEngine::Transmit` günlüğü "dirty-rect frames" der. Tam yenileme yalnız başta ve ardışık yazma hatalarından sonra.
- **İki tampon:** `BlockEncoder::ToggleScreen` iki ekran yapısını her karede değiştirir. `CheckFrameBufferBlock` yeni kareyi **iki kare önceki** yakalamayla karşılaştırır. Öbür tamponda yeni güncellenmiş bir karoyu, değişmemiş görünse de yeniden gönderir. 29 kareden uzun gönderilmeyen karoyu zorla yeniler.
- **Çıkarım (fiziksel doğrulama bekliyor):** panel iki çerçeve tamponu arasında her karede dönüşüyor. v0.20'deki seyrek deneme farkı yalnız son tam kareye göre hesapladığı için arka tampondaki eski içerik görünmüş olmalı.

0.50 `TileEncoder.encodeSparse` bunu uygular: her karo için içerik nesli, her tampon için "yazılı nesil" tutulur. Kare `p` tamponunda eksik olan her karoyu ve birkaç dönüşümlü tazeleme karosunu taşır. İlk iki kare tamdır. `SparseModelTest` çift tamponlu panel modeliyle 40 karede gösterilen tamponun her zaman tam kodlamaya eşit olduğunu doğrular.

**Fiziksel sonuç (28 Kasım 23:00–23:45):** seyrek kip panelde **bozulmasız** çalıştı; iki tampon varsayımı doğrulandı.

| Ölçüm (iki panelde video) | Normal kip 0.50 | Seyrek 0.50 (seri) | Seyrek 0.52 (paralel) | Hibrit 0.53 |
|---|---|---|---|---|
| A, Instagram (~750 karo/kare) | 30 yeni kare/sn | 23,5 | 27,5 | 25–26 |
| B, YouTube tam ekran | 30 | 10–11 | 18–20 | 9–11 (hepsi tam kare) |
| Sıcaklık | 36 °C | 39 °C | 42 °C | 44 °C |

Normal kip ölçümü serin telefonda alındı; sonraki ölçümler ısınmayla düştü, karşılaştırma kesin değil. Seyrek kipte boşta yalnız küçük tazeleme paketleri gider (normal kip boşta 10/s tam kare ≈ 5 MB/sn).
- 0.51: kodlama ve gönderme sıralı, kayıpsız kuyrukla paralel.
- 0.52: ayar `SharedPreferences` içinde kalıcı (süreç yeniden başlasa da korunur); her oturum `Kip: …` satırı yazar.
- 0.53: hedef tamponda karoların yarısından fazlası eksikse paket sütun önbelleğinden tam kare olarak gider (tamponu tümüyle yeniler).

Öneri: ofis kullanımı için seyrek kip, uzun tam ekran video için normal kip. Ayar (akış durmuşken):

```
adb shell am start -n tr.curu.peaqsender/.WorkspaceControlActivity --ez sparse true
```

Kapatmak için `--ez sparse false`. Görüntü bozulursa: "Çalışma alanlarını durdur", `--ez sparse false`, yeniden hazırla. Tam kare her şeyi yeniden yazar.

## 5. Şarj

Panelin PD portundaki adaptörle telefonun şarj olması takma sırasına bağlı: **önce adaptör panele, birkaç saniye sonra telefon kablosu.** Doğru durumda `dumpsys usb`: `current_mode=dfp`, `power_role=sink`; `dumpsys battery`: `USB powered: true`. Ters sırada telefon panellere güç verir ve pil hızla iner. `dumpsys usb set-port-roles port0 sink host` hub tarafından reddedildi.

Yoğun kodlamada (iki panelde video) şarjdayken bile net −1,8 A ve 45 °C gözlendi. Uzun video için güç ve ısı sınırı belirleyici. Ofis kullanımında yük düşük.

## 6. Linux derleme ve kurulum

- `tools/build-pattern-sender-linux.sh`: Windows betiğinin karşılığı. Gizli dosyalar depoda değil (`PEAQ_SECRETS`, varsayılan `~/.local/share/peaq-build`). Anahtar yoksa yenisini **üretmez**, imza sertifikasını (`ac950f8a…42c6`) doğrular.
- Helper: `tools/workspace-helper` + `WorkspaceProtocol.java`, `javac --release 17` + `d8 --min-api 34`. Telefonda `/data/local/tmp/peaq-helper-dex.jar`, başlatma: `app_process / tr.curu.peaqbridge.WorkspaceHelper persist dex`. Eski helper (`codex-peaq-workspace.jar`) dokunulmadan duruyor.
- `tools/deploy-dex.sh`: akışı durdur → helper/APK → kontrol ekranı → helper → hazırla. Bilinen eksik: odak DeX ekranındayken uiautomator telefon düğmelerini bulamıyor, koordinat gerekiyor.

## 7. GPU kodlama ve otomatik kip (0.54–0.59, 29 Kasım)

- `tools/gpu/tile_encode.comp` (GLES 3.1 compute, karo başına bir iş parçacığı) `TileEncoder.encodeTile`'ın birebir karşılığı: renk dönüşümü, int32 islow DCT, nicemleme, Huffman, değişiklik algılama. `tools/gpu/verify_tile_encode.py` Mesa llvmpipe'ta Java ile karo karo karşılaştırır (8100/8100 eşit).
- Uygulamada `GpuTiles` (EGL14/GLES31) `TileEncoder.Backend` olarak yalnız 1. aşamanın yerine geçer; 768 baytı aşan karolar CPU'ya düşer. Her oturum ilk gerçek kareyi GPU ve CPU'da kodlayıp karşılaştırır; farklıysa ya da GL açılamazsa CPU (`Kodlayıcı: …` satırı).
- Telefonda (iki panelde video): uygulama işlemcisi %310–520 → %83–93; pil akımı yaklaşık yarıya indi; tam ekran video ~20 kare/sn (GPU, video ve DeX çizimiyle paylaşılıyor). Karo başına iş grubu ve iki geçişli shader denendi, ikisi de daha yavaştı (14–24 ms yerine 22–36 ms), geri alındı.
- **0.59 varsayılanlar:** GPU açık, seyrek/hibrit kip açık, ısı sınırı (42 °C üstü yeni kare 20/sn, 40 °C altı 30/sn; yalnız seyrek döngüde). Ayarlar `--ez gpu|sparse true|false` ile değişir ve kalıcıdır.

## 8. Ölçüm (0.66, 29 Kasım 01:11–01:17)

İki panelde video (A Instagram, B YouTube tam ekran), 5 dakika, telefon şarjda, başlangıç %61 / 39,7 °C. Varsayılanlar: GPU, hibrit seyrek kip, karo başına kalite, ısı sınırı.

| | 0.54 GPU (ilk) | 0.66 |
|---|---|---|
| A paket/sn | ~20 | 29,2–29,4 |
| B paket/sn (tam kare) | ~20 | 27,3–28,7 |
| Kodlama/kare | 27–36 ms | 14–20 ms |
| Uygulama işlemcisi | %83–93 | %75–107 |
| Sıcaklık | 42–43 °C | 39,6–40,1 °C (sabit) |
| Pil akımı | −0,85…−1,6 A | −0,6…−0,8 A |

Boşta (ekranlar sabit): %13 işlemci, 15–19 KB/sn USB, pil +1,5 A şarj. Telefon ekranı kapatılabilir (§ 0.62); USB kesintisinden sonra yansıtma kendiliğinden sürer (0.63).

## 9. GPU profili, video sınırı ve boru hattı (0.72–0.73, 29 Kasım öğlen)

- **GPU profili** (`--ez gpuprofile true`): 8100 karonun tamamı için shader süresi renk 0,3–0,6 ms, +DCT/nicemleme 3,2–5,1 ms, tam kodlama 4,7–7,8 ms. Kare başına bekleme ise 18–39 ms idi: zaman GPU hesabında değil, video çözme/DeX çizimiyle paylaşılan kuyrukta ve eşitleme noktasında geçiyordu.
- **Tam ekran video sınırı:** hibrit paket tam kare olduğunda sonraki kare en çok 24/sn (`VIDEO_FPS`); ısı sınırıyla birlikte düşük olan geçerli.
- **Boru hattı** (seyrek kip + GPU, `--ez pipeline false` ile kapatılır): kare N gönderilir, N−1'in sonucu sonra toplanır (iki tampon takımı). Paket bir kare geriden gelir; değişiklik yoksa canlı tutma bekleyen kareyi boşaltır. Kodlama/kare A 18–32 → 10–11 ms, B 30–39 → 17 ms. `PipelineSparseTest` çift tamponlu panel modeliyle doğrular.
- Ölçüm sırasında telefon 44,8 °C idi; ısı sınırı (42 °C) yeni kareleri 20/sn'de tuttu.


## 10. Otomatik telefon ekranı ve pencere geri yükleme (29 Kasım)

- Oturum sürerken telefonun dokunmatik ekranına 30 sn dokunulmazsa telefon paneli kararır, ilk dokunuşta açılır (helper `getevent`, yalnız `ABS_MT_TRACKING_ID`; fare/klavye saymaz). Oturum bitince ekran her zaman açılır. Kararmış ekrana ilk dokunuş alttaki uygulamaya da gider.
- Paneller kapanırken helper her paneldeki uygulamaları not eder; yeni oturumdan 4 sn sonra telefon ekranında (display 0) kalan not edilmiş uygulamayı paneline taşır (`am display move-stack`). Not 10 dk geçerli; bilerek durdurup yeniden başlatmada da çalışır (kullanıcı kararı).
- Enerji ölçümleri (9V AFC şarj): iki tam ekran video −1,1 A (ekran kapalıyken de −0,9/−1,1 A), 45 °C; Twitter + Sheets −0,4 A'dan 14 dk içinde +1,9 A şarja geçti (38,6 °C, B 29 paket/sn).
- **Takılan Son uygulamalar (0.75 helper):** Panel ekranında One UI'nin son uygulamalar denetleyicisi pencere açıldıktan ~0,4 sn sonra bitiyor; görev çubuğu düğmesine ikinci basış pencereyi kapatamıyor ("no controller found"). Helper `logcat` içinde `isOverviewResumed[<panel>]=true` görünce 800 ms bekler, pencere hâlâ oradaysa kök görevini `am stack remove` ile kaldırır. Başlatıcı çalışmaya devam eder, sonraki basış yeniden açar. One UI kayıt metnine bağlıdır; güncellemede bozulursa geçici çözüm pencerenin dışına tıklamaktır.

## 11. Bilinen sınırlar ve sertleştirme (0.74, 29 Kasım)

- **Dışarıya açık bileşenler:** Başlatıcı girişi (`CaptureActivity`) dışındaki bütün activity'ler `android.permission.DUMP` ister. adb (shell kullanıcısı bu izne sahip) ve sistemin USB takma bildirimi bunları açmaya devam eder; telefondaki başka bir uygulama açamaz. Sağlayıcı (`WorkspaceBridgeProvider`) zaten DUMP korumalıydı.
- **Isı sınırı:** 42,0 °C üstünde yeni kare 20/sn'ye iner, 40,0 °C altında geri döner. 0.74'ten beri tam kare kipinde de geçerli (önce yalnız seyrek kipteydi).
- **Halka tampon:** Kodlayıcı, elindeki kareden daha yeni bir kareyle doldurulmuş yuvayı kilitleyebilir; o zaman yeni görüntüyü erken gönderir ve bir kez daha kodlar. Kilit yarım yazılmış yuvayı engeller ve yuva yalnız daha yeni bir kareyle dolar, bu yüzden görüntü geriye gitmez. Zararsız, bilerek bırakıldı.
- **Ekran kapalı ≠ kilitli:** Telefon ekranını kapatma düğmesi yalnız paneli karartır. Telefon kilitlenmez; akış sürerken cihaz uyanık ve kilidi açık kalır. Telefonu yanından ayırırken akışı durdurup telefonu kilitle.
- **Gizli API bağımlılığı:** DeX köprüsü ve helper gizli API'ler ve adb shell yetkisiyle çalışır. One UI ya da Android güncellemesi bunları bozabilir; güncellemeden sonra önce `tools/deploy-dex.sh` ile kurup iki paneli dene.
- **Pil:** İki panelde video oynarken şarjda bile pil net olarak azalır (−0,6…−0,8 A, § 8). Uzun video oturumu için bu bilinçli bir sınır; boşta pil şarj olur.
- **CI:** `tools/test-pattern-sender.sh` bütün kaynağı derler ve gizli varlık istemeyen 14 testi koşar. Kodlayıcı testleri (`TileEncoderTest`, `SparseModelTest` vb.) gizli video tablolarını istediği için elle koşulur; imzalı APK yalnız `tools/build-pattern-sender-linux.sh` ile yerelde üretilir.

## 12. İşlemci profili ve sıfır kopya (0.75–0.79, 29 Kasım akşamüstü)

`<profileable android:shell="true"/>` ile `simpleperf record --app tr.curu.peaqsender -e cpu-clock` çalışır (`-p` ve donanım sayaçları kabuğa kapalı). İki tam ekran videoda uygulamanın işlemci zamanı (çağrı ağacıyla, kapsayıcı):

| Yer | Pay |
|---|---|
| `TileEncoder.sharp` (yazı keskinliği, işlemcide her karo) | %20 |
| `FramePixels.abgrInto` (ImageReader → halka; önbelleksiz grafik belleğinden okuma) | %18 |
| `BulkWriter.send` (USB ioctl) | %11 |
| `System.arraycopy` (boru hattı kare yedeği vb.) | ~%12 |
| `GpuTiles.submit` / `collect` (yükleme / okuma) | %8 / %5 |

0.76: `applyBackend` karo başına `previous` kopyalarını (kare başına 64.800 çağrı) bıraktı; eşzamanlı yolda tek toplu kopya, boru hattında tampon takası. `applyBackend` %12 → %1. Serin telefonda (40 °C) iki video: A 29, B 23,5 paket/sn (video sınırı), net −1,16 A.

0.77: yazı keskinliği GPU'da. İşlemci sıcak karoyu bit 2 ile işaretler; shader `TileEncoder.sharp` kuralıyla (tek satırlar, komşu parlaklık farkı ≥48, 6 kenar) tabloyu seçer ve denetimi geri yazar (`GpuTiles.collect` okur). Doğrulama: llvmpipe'ta 8100 karonun seçimi Python'a aktarılmış kuralla aynı, baytlar Java ile aynı; `AdaptiveQualityTest` tablo seçen sahte arka uçla 24 karede CPU'ya eşit. Telefonda aynı yükte (20 paket/sn ısı sınırı) işlemci örneği 25.005 → 20.953 (−%16), B kodlama 17 → 12 ms; kalan yükün %55'i kopyalar (`memmove` %37, `System.arraycopy` %18).

0.78: GPU yolunda işlemci, gönderilen kareden sonra piksel tutmaz. İşlemcinin kodlayacağı karolar (taşma, ilk tarama) `GpuTiles.readTile` ile GPU'dan okunur; canlı tutma karelerinde sakin karolar `GpuTiles.reencode` ile son karenin GPU'daki pikselleriyle inceye kodlanır. Boru hattının 8 MB kare yedeği ve `previous` bu yolda yok.

0.79 sıfır kopya (`zerocopy` ayarı, varsayılan açık; GPU ve seyrek kip gerekir): hizmet her panel için ayrık bir `SurfaceTexture` kurar ve yüzeyini helper'a verir. `GpuTiles.attach` dokuyu kendi bağlamına bağlar; `submit(null, …)` bekleyen kareleri çeker (`updateTexImage`), küçük bir compute geçişi (`samplerExternalOES`, `texelFetch`, dönüşüm yok) dokuyu piksel tamponuna yazar. Telefondaki deneme: 2048/2048 piksel bayt bayt aynı. Açılış öz-testi yakalanan gerçek kareyi bir kez geri okuyup işlemciyle karşılaştırır; GPU açılamazsa ayar kapanır ve oturumun yeniden hazırlanması istenir. Aynı yükte (iki video, 20 paket/sn ısı sınırı) işlemci örneği 0.76'da 25.005, 0.77'de 20.953, 0.79'da 9.650 (−%61); A kodlama 6 ms, B 8–9 ms; uygulama işlemcisi %50.

- 0.79 kablo testi (29 Kasım 17:06): kesintiden 8 sn sonra oturum sıfır kopyayla kendiliğinden sürdü (yeni SurfaceTexture, öz-test geçti), helper 1 pencereyi paneline geri taşıdı.

## 13. Şarj yolu: USB-C hub (29 Kasım akşam)

Panel üzerinden şarjda telefon yalnız AFC 9V görür (`charger_type:1`, `online:19`, ~15 W); panelin şarj geçişi PD/PPS taşımaz. Çalışan düzen (Baseus CAHUB-CT0G 11'i 1 arada hub):

1. Hub'ın kendi kablosu telefona.
2. Adaptör hub'ın PD portuna.
3. Her panel: panelin **USB** çıkışından (PD çıkışı değil) USB-C kablo, öbür ucu hub'ın USB-A portuna.

Sonuç: telefon `dfp`, `data_role=host`, `power_role=sink`; şarj USB-PD (`charger_type:4`, `online:38`), yansıtma açık ve ekran durgunken +1,0 A. Panel PD çıkışına bağlıyken hub ile güç anlaşmasına girip telefonu `ufp/device` rolüne düşürüyordu (`dumpsys usb set-port-roles port0 sink host` reddedildi). Adaptörsüz hub'da telefon ana bilgisayar olur ama panelleri besleyemez. Telefonda "Süper hızlı şarj" ayarı açıldı (`settings put system super_fast_charging 1`).

Güncelleme (29 Kasım 19:05): Baseus CAHUB-CT0G kararsızdı. PPS'te ve panelleri ayrı beslerken de hub'ın tamamı sıfırlanıyordu (`AX88179A` dahil). Başka bir hub ile aynı düzen (hub kablosu telefona, adaptör PD portuna, paneller kendi USB çıkışından USB-A'ya) iki videoyla 7,5 dakika kopmadan çalıştı. Net akım +534 mA, sonra 2 dakikada +575 mA; pil %82 → %83, sıcaklık 40 °C. Şarj kipi 9V PD (`PDIC`, `online:19`); süper hızlı şarj açık olsa da bu hub PPS'e geçmedi.

## 14. Helper'ı telefondan başlatma: Shizuku (0.80–0.81, 2 Aralık)

- Helper telefon yeniden başlayınca kapanır. Önceki yol (Termux `RUN_COMMAND` ya da panodan yapıştırma, `tools/workspace-helper/termux/peaq-helper-start.sh`) bu telefonda çalışmıyor: Termux'un adb'si telefonun kendi adbd portuna bağlanamıyor (`127.0.0.1` ve Wi-Fi IP'si TCP zaman aşımı). Aynı port kabuktan açık, VPN Termux'u kapsamıyor, Termux'ta `ACCESS_LOCAL_NETWORK` verili; sebep bulunamadı. Termux Play sürümü (`targetSdk` 37) `RUN_COMMAND` sunmuyor.
- Shizuku (Play, 13.6.0) aynı telefonda kendi kablosuz hata ayıklama eşleştirmesiyle bilgisayarsız başladı (`shizuku_server`, UID 2000).
- 0.81: "Helper'ı telefondan başlat" önce Shizuku'yu dener. Shizuku çalışıyorsa izin ister (ilk sefer), sonra tek seferlik bir UserService (`ShizukuHelperStarter.Launch`, süreç `tr.curu.peaqsender:helperstart`) kabuk kullanıcısıyla `deploy-dex.sh` ile aynı `app_process … persist dex` komutunu çalıştırır ve kapanır (Shizuku'nun `destroy` çağrısında `System.exit`). Helper `setsid` ile ayrılır, ebeveyni init olur. Shizuku yoksa eski Termux yolu sürer.
- Yeniden başlatmadan sonra: Wi-Fi'a bağlan → Shizuku'da "Başlat" → uygulamada "Helper'ı telefondan başlat". Kablosuz hata ayıklama yalnız Wi-Fi'dayken açılır; başladıktan sonra Wi-Fi kopsa da Shizuku ve helper sürer.
- 0.80: "Helper'ı kapat" isteği tek seferlik (`WorkspaceHelperControl.takeShutdown`); önceden bayrak uygulama belleğinde kalıyor, sonra elle açılan helper'ı hemen kapattırıyordu.
- Kütüphane: `dev.rikka.shizuku` api/provider/aidl/shared 13.1.5 (MIT), `tools/pattern-sender/libs/` altında `classes.jar` olarak, `SHA256SUMS` ile derlemede doğrulanır. Maven Central `.sha1` ile karşılaştırılarak indirildi.
