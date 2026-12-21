# AgaBridge — Masaüstü Uygulaması

[![Java](https://img.shields.io/badge/Java-25-orange.svg)](https://openjdk.org/)
[![Platform](https://img.shields.io/badge/Platform-Linux%20%7C%20Windows-blue.svg)](#platform-desteği-ve-paketleme)
[![Releases](https://img.shields.io/badge/İndir-Releases-brightgreen.svg)](https://github.com/AgaBridge/desktop/releases)
[![Encryption](https://img.shields.io/badge/Şifreleme-ECDH%20%2B%20AES--256--GCM-green.svg)](#güvenlik-ve-haberleşme-protokolü)
[![License: GPL v3](https://img.shields.io/badge/Lisans-GPL--3.0-blue.svg)](LICENSE)
[![Android Repo](https://img.shields.io/badge/Android-AgaBridge%2Fandroid-3DDC84.svg)](https://github.com/AgaBridge/android)

**AgaBridge**, Linux ve Windows bilgisayarlar ile Android cihazlar arasında bulut veya üçüncü parti sunucuya ihtiyaç duymadan doğrudan yerel ağ (Wi-Fi/LAN) veya Bluetooth üzerinden çalışan açık kaynaklı cihaz köprüsüdür.

Bu depo, Java 25 ve özel çizimli koyu temalı Swing arayüzü ile geliştirilen **masaüstü sunucu ve istemci arayüzünü** barındırır. Android istemci ve yardımcı eklenti kaynak kodları [AgaBridge/android](https://github.com/AgaBridge/android) deposunda yer alır.

---

## İçindekiler

- [Öne Çıkan Özellikler](#öne-çıkan-özellikler)
- [Güvenlik ve Haberleşme Protokolü](#güvenlik-ve-haberleşme-protokolü)
- [Masaüstü Arayüzü ve Sayfalar](#masaüstü-arayüzü-ve-sayfalar)
- [Gereksinimler](#gereksinimler)
- [Kurulum ve Çalıştırma](#kurulum-ve-çalıştırma)
- [Arka Plan Servisi ve Tek-Örnek Yönetimi](#arka-plan-servisi-ve-tek-örnek-yönetimi)
- [Platform Desteği ve Paketleme](#platform-desteği-ve-paketleme)
- [Proje Yapısı](#proje-yapısı)
- [Doğrulama Testleri](#doğrulama-testleri)
- [Lisans](#lisans)
- [Geliştirme Süreci ve Yapay Zeka Desteği](#geliştirme-süreci-ve-yapay-zeka-desteği)

---

## Öne Çıkan Özellikler

### Bağlantı, Keşif ve Eşleştirme
- **QR Kod ve 6 Haneli Kod ile Eşleştirme:** `agabridge://pair?...` URI formatıyla QR kod üretir. 6 haneli eşleştirme kodu tireli (`XXX-XXX`) veya tiresiz olarak kabul edilir.
- **Yerel Ağ (Wi-Fi/LAN) Otomatik Keşif:** Periyodik yoklama (polling) yapmadan KDE Connect benzeri olay tabanlı UDP keşfi (`PROBE` / `ANNOUNCE`, port `8766`) kullanır. Daha önce eşleştirilmiş cihaz ağa bağlandığında kayıtlı token ile otomatik olarak yeniden bağlanır.
- **Bluetooth RFCOMM Desteği:** Aynı ağda bulunulmayan durumlar için Linux üzerinde BlueZ D-Bus (`ProfileManager1`) ve Windows üzerinde Winsock2 `AF_BTH` (Java 25 FFM) üzerinden yerel TCP sunucusuna şeffaf Bluetooth RFCOMM köprüsü kurar. Bluetooth eşleştirme bilgisi QR kodun içine de gömülür.
- **Canlı Gecikme Ölçümü:** `PING` / `PONG` paketleriyle gerçek zamanlı ağ gecikmesi (ms) takibi.

### Pano Senkronizasyonu
- **Çift Yönlü Anlık Pano Paylaşımı:** Bilgisayar ve telefon arasında 64 KB'a kadar metin içeriklerini anlık eşitler.
- **Linux Wayland Odak-Bağımsız Pano Desteği:** Wayland ortamlarında pencere odakta değilken bile pano okuyup yazabilmek için öncelikle `wl-paste` / `wl-copy` kullanır, uygun değilse AWT `Toolkit` yedeğine geçer.
- **Çevrimdışı Yakalama ve Kronolojik Gönderim:** Telefon bağlı değilken kopyalanan öğeler `synced = false` işareti ve zaman damgasıyla `~/.agabridge/history.jsonl` dosyasına kaydedilir; bağlantı kurulduğunda eskiden yeniye saat sırasıyla aktarılır.

### Dosya Aktarımı
- **Parçalı ve Şifreli Transfer:** Dosyaları 48 KB'lık Base64 parçaları (`FILE_START`, `FILE_CHUNK`, `FILE_END`) halinde mevcut şifreli kanal üzerinden çift yönlü aktarır.
- **Sürükle-Bırak Arayüzü:** Kesikli çerçeveli sürükle-bırak alanı, dosya kaldırma ve transfer geçmişi yönetimi sunar.

### Ekran Yansıtma ve Uzaktan Kontrol
- **Düşük Gecikmeli H.264 Ekran Yansıtma:** Android cihazdan `MediaProjection` + donanım H.264 (`MediaCodec`) ile gönderilen AES-256-GCM şifreli ikili video akışını yerel `ffmpeg` süreciyle çözerek masaüstünde canlı olarak görüntüler.
- **Masaüstünden Telefona Dokunma ve Kontrol:** Android tarafında [AgaBridge Plugin](https://github.com/AgaBridge/android) erişilebilirlik servisi etkinse masaüstü ekranından telefona doğrudan tıklama, sürükleme, kaydırma, gezinme ve metin gönderme (`SCREEN_TOUCH`) yapılabilir.

### Uzak Fare (Touchpad) ve Klavye
- **Güvenlik Öncelikli İzin Mekanizması:** Uzak fare/klavye kontrolü varsayılan olarak kapalıdır; masaüstünden açıldığında telefona `MOUSE_STATE` (`ENABLED` / `DISABLED`) bildirilir.
- **Yerel Sürücü Katmanı:**
  - **Linux (Wayland ve X11):** Java 25 Foreign Function & Memory (FFM) API ile doğrudan `/dev/uinput` üzerinden sanal fare ve klavye oluşturur.
  - **Windows:** `user32.dll` `SendInput` API'sini FFM üzerinden doğrudan çağırır.
  - **Yedek:** Uygun yetki yoksa `java.awt.Robot` yedeğine düşer.
- **Klavye Düzeni ve Kısayollar:** Türkçe Q ve İngilizce Q karakter eşlemesi, özel tuşlar, kısayol kombinasyonları (`Ctrl+...`, `Alt+...` vb.), hassasiyet, kaydırma hızı ve doğal kaydırma (natural scroll) ayarları desteklenir.

### Sanal Oyun Kolu (Gamepad)
- **Çoklu Sürücü Desteği:**
  - **Linux:** `/dev/uinput` üzerinden sanal Xbox 360 kumandası (`Microsoft X-Box 360 pad`).
  - **Windows:** ViGEmBus (Xbox 360) ve vJoy (Genel Joystick) desteği; uygulama içinden Windows sürücü kurulum yardımcısı (`WindowsGamepadDriverInstaller`).
  - **Sürücüsüz Mod:** Her platformda çalışan Klavye & Fare (WASD + fare bakışı) eşleme modu.
- **Canlı Önizleme ve Ölü Bölge (Deadzone):** Analog çubuklar, tetikler, D-Pad ve basılı tuşlar masaüstü ekranında canlı olarak izlenebilir; ölü bölge yüzdesi ayarlanabilir.

### Bildirim ve Medya Kontrolü
- **Çift Yönlü Bildirim Aktarımı:**
  - Telefondan gelen uygulama bildirimleri ve gelen/cevapsız arama olayları masaüstünde yerel sistem bildirimi (`notify-send`, sistem tepsisi veya Windows Toast) olarak gösterilir ve bildirim geçmişinde saklanır.
  - Linux üzerinde `dbus-monitor` (`org.freedesktop.Notifications`) ile masaüstü bildirimleri dinlenip AgaBridge'in kendi bildirimleri filtrelenerek telefona iletilir.
- **Medya Bilgisi ve Oynatma Kontrolü:** Linux'ta MPRIS2 (D-Bus), Windows'ta SMTC (`GlobalSystemMediaTransportControls` + `scripts/win_media_helper.ps1`) üzerinden çalan parça bilgisi, albüm kapağı ve süre konumu telefona aktarılır; telefondan oynat/duraklat, ileri/geri sarma ve parça değiştirme komutları çalıştırılır.

---

## Güvenlik ve Haberleşme Protokolü

AgaBridge tüm cihazlar arası iletişimi harici kriptografi kütüphanesi gerektirmeden standart Java güvenlik API'leriyle uçtan uca şifreler:

1. **Anahtar Anlaşması (`KEY_EXCHANGE`):** Her yeni oturumda geçici (ephemeral) `ECDH (secp256r1)` anahtar çifti ve rastgele 16+ byte nonce takas edilir.
2. **Anahtar Türetme (KDF):** Paylaşılan gizli anahtar, istemci/sunucu nonce'ları ve `AgaBridge-AES256-GCM-v1` etiketi `SHA-256` ile işlenerek 256-bit AES oturum anahtarı ve kanal bağlama özeti (`channelBinding`) üretilir.
3. **Kimlik Doğrulama (`PAIR_REQUEST` / `PAIR_OK`):** Eşleştirme kodu veya kayıtlı token düz metin olarak değil, `HMAC-SHA256` tabanlı kanal-bağlı doğrulama kanıtıyla (`computeAuthProof`) doğrulanır.
4. **Satır ve Akış Şifreleme:**
   - Kontrol ve veri mesajları `AES-256-GCM` (128-bit kimlik doğrulama etiketi) ile şifrelenir (`ENC:<base64>`).
   - Her yön için nonce'dan türetilen 4 byte oturum ön eki + 8 byte monoton artan sayaçtan oluşan benzersiz 96-bit IV kullanılır; geriye dönük veya tekrar eden paketler (replay saldırıları) reddedilir.
   - Ekran yansıtma gibi ikili akışlar için oturum anahtarından türetilen ayrı alt anahtarlarla (`deriveSubKey`) ikili `AES-256-GCM` şifrelemesi uygulanır.
5. **UDP Gizliliği:** UDP keşif paketlerinde (port `8766`) hiçbir zaman eşleştirme kodu veya token yayınlanmaz.

### Ağ Portları ve Kalıcı Dosyalar

| Bileşen | Değer / Konum | Açıklama |
| --- | --- | --- |
| TCP Veri Kanalı | `8765` (varsayılan) | Şifreli JSON mesajları ve ikili akışlar |
| UDP Keşif Kanalı | `8766` | `PROBE` / `ANNOUNCE` yerel ağ keşfi |
| Bluetooth Servis UUID | `e4c9f8b0-7d2a-4c3e-9a1b-5f6e7d8c9a0b` | RFCOMM köprü profili |
| Ayarlar | `~/.agabridge/settings.properties` | Uygulama ve bağlantı tercihleri |
| Eşleştirme | `~/.agabridge/pairing.properties` | Eşleştirme kodu, kalıcı token ve son cihaz |
| Pano Geçmişi | `~/.agabridge/history.jsonl` | Kronolojik ve çevrimdışı pano kaydı |
| Dosya Aktarım Geçmişi | `~/.agabridge/transfers.properties` | Masaüstünde yerel son 100 aktarımın adı, yönü, durumu ve zamanı; dosya içeriği saklanmaz. |
| Örnek Koordinasyonu | `~/.agabridge/instance.info` | Tek-örnek (single-instance) kilit ve devralma bilgisi |

---

## Masaüstü Arayüzü ve Sayfalar

Karo 2.0 ana sayfasındaki kartlardan veya sağ üstteki dört kareli menüden (**Ctrl+B**) sekiz ekrana ulaşabilirsin. **Ctrl+1** ile **Ctrl+8** arasındaki kısayollar aşağıdaki sırayı izler. Sol üstteki AgaBridge simgesi ana sayfayı açar.

- **Ana sayfa (`HomeView`):** Bağlantı durumu, QR kod ve 6 haneli eşleştirme kodu, Bluetooth ve Wi-Fi bilgileri. Telefon bağlıyken cihaz veya Medya kartı kontrol merkezini açar.
- **Pano (`ClipboardView`):** Çift yönlü pano geçmişi, arama, kopyalama ve metin gönderimi.
- **Dosyalar (`FilesView`):** Sürükle-bırak dosya gönderme ve gelen dosya listesi.
- **Bildirimler (`NotificationsView`):** Telefondan gelen bildirim ve arama geçmişi.
- **Ekran Yansıtma (`ScreenMirrorView`):** Canlı H.264 telefon ekranı, kalite/FPS kontrolleri ve fare/klavye etkileşimi.
- **Uzak Fare (`RemoteMouseView`):** Uzak fare/klavye izni, sürücü durumu, hassasiyet, kaydırma ve klavye düzeni ayarları.
- **Oyun Kolu (`RemoteGamepadView`):** Oyun kolu izni, sürücü modu seçimi (Otomatik, ViGEm/uinput, vJoy, Klavye & Fare), ölü bölge ve canlı kontrolcü önizlemesi.
- **Ayarlar (`SettingsView`):** Cihaz adı, port, arka plan servisi kurulumu, başlangıç seçenekleri ve genel tercihler.

Ayarlar ekranındaki vurgu rengi seçimi hemen uygulanır ve `~/.agabridge/accent` içinde saklanır. Ana sayfa, aktarım ilerlemesini ve Bildirimler ekranı son açıldığından beri gelen telefon bildirimlerinin sayısını gösterir. Medya kartındaki dalgalar oynatma durumuna göre hareket eder. Karttaki düğme oynatmayı başlatır veya duraklatır.

Android’deki AgaBridge, pil yüzdesini mevcut bağlantı üzerinden doğrudan masaüstüne gönderir. Windows ve Linux’ta ana sayfadaki bağlı cihaz kartında görünür; ek uygulama veya ikinci bir eşleştirme gerekmez. Eski Android sürümleri pil verisi göndermediğinde yüzde gizlenir.

Dosya aktarımı, alıcı dosyayı kaydettiğini bildirdiğinde **Tamamlandı** olur. Eski karşı sürüm onay göndermiyorsa dosya ulaşmış olabilir, ancak gönderici **Onay alınamadı** gösterir. Telefonun aldığı dosya önce AgaBridge’e kaydedilir; İndirilenler klasörüne taşımak için telefondaki **İndir** düğmesi kullanılır.

Ayrıca pencere içinde **`Ctrl+K`** ile açılan hızlı **Komut Paleti** (`CommandPaletteDialog`), dinamik arayüz yakınlaştırma (`UiZoom`), özel pencere başlık çubuğu ve sistem tepsisi entegrasyonu (`TrayBridge` — KDE Plasma / Linux üzerinde `PySide6` tabanlı native StatusNotifierItem `scripts/tray_helper.py`, diğer ortamlarda AWT `SystemTray`) bulunur.

---

## Gereksinimler

### Son Kullanıcılar İçin (Hazır Kurulum Paketleri)
- **Windows (64-bit):** Hazır kurulum dosyası (`AgaBridge-Setup-*.exe`) gömülü Java 25 çalışma zamanı ile gelir; **ayrıca Java/JDK kurmanıza gerek yoktur**.
- **Linux (64-bit):** Hazır AppImage / RPM paketleri gömülü çalışma zamanı ile gelir.

### Kaynaktan Derleme ve Geliştirme
- **JDK 25** (`build.gradle` Java 25 toolchain kullanır)
- **Gradle Wrapper** (`./gradlew` / `gradlew.bat` depoya dahildir)

### İsteğe Bağlı Sistem Araçları (Özellik Bazlı)
- **Ekran Yansıtma:** Sistem `PATH` üzerinde `ffmpeg` (Windows'ta `ffmpeg.exe` uygulama klasörüne veya `PATH`'e eklenebilir)
- **Linux Wayland Pano:** `wl-clipboard` (`wl-copy`, `wl-paste`)
- **Linux Sistem Tepsisi (KDE/Wayland):** `python3` ve `PySide6`
- **Linux Bluetooth Köprüsü:** `python3`, `dbus-python`, `PyGObject` (`gi`) ve BlueZ
- **Linux Sanal Fare / Oyun Kolu:** `/dev/uinput` yazma erişimi (`input` / `uinput` grubu veya udev kuralı)
- **Linux Bildirimler:** `libnotify` (`notify-send`) ve `dbus-monitor`
- **Windows Sanal Oyun Kolu:** ViGEmBus veya vJoy (isteğe bağlı; uygulama içinden kurulabilir veya sürücüsüz Klavye & Fare modu kullanılabilir)

---

## Kurulum ve Çalıştırma

### Hazır Kurulum Dosyaları (Önerilen)

En güncel kurulum dosyalarını [GitHub Releases](https://github.com/AgaBridge/desktop/releases) sayfasından indirebilirsiniz:

- **Windows (`.exe` Kurulum):** `AgaBridge-Setup-*.exe` dosyasını indirip çalıştırın. Gömülü Java 25 içerdiği için harici Java kurulumu gerektirmez. Kurulum sihirbazı Türkçe ve İngilizce dil desteği, yönetici yetkisi gerektirmeden kurulum, masaüstü kısayolu ve Windows açılışında sistem tepsisinde otomatik başlatma (`--minimized`) seçenekleri sunar.
- **Linux:** AppImage veya `.rpm` paketini indirip doğrudan çalıştırabilir veya sisteminize kurabilirsiniz.

### Kaynaktan Çalıştırma

```bash
# Depoyu klonlayın
git clone https://github.com/AgaBridge/desktop.git
cd desktop

# Uygulamayı derleyip başlatın
./gradlew run
```

Windows üzerinde:

```bat
gradlew.bat run
```

### Komut Satırı Seçenekleri

- Normal arayüzle başlatma: `./gradlew run`
- Sistem tepsisinde küçültülmüş başlatma: `--minimized` veya `--tray`
- Penceresiz (headless) arka plan servisi: `--service` (veya `--daemon`, `--headless`)

---

## Arka Plan Servisi ve Tek-Örnek Yönetimi

AgaBridge, pencere kapalıyken bile pano, bildirim, medya ve dosya senkronizasyonunu sürdürebilir. `InstanceCoordinator` sayesinde aynı makinede birden fazla örneğin `8765`/`8766` portlarında veya Bluetooth profilinde çakışması engellenir:

- Zaten çalışan bir GUI örneği (sistem tepsisinde gizli olsa dahi) varken uygulama tekrar açılırsa mevcut pencere öne getirilir.
- Arka planda `--service` çalışırken masaüstü arayüzü açıldığında, GUI portları ve Bluetooth profilini temiz şekilde devralır.

### Servis Kurulum Betikleri

- **Linux (`~/.config/autostart/agabridge.desktop` — varsa eski `systemd --user` servisini temizler):**
  - Kurulum: `./scripts/install-service.sh`
  - Kaldırma: `./scripts/uninstall-service.sh`
- **Windows:**
  - Kurulum: `scripts\install-service.bat`
  - Kaldırma: `scripts\uninstall-service.bat`

Aynı işlemler masaüstü uygulamasındaki **Ayarlar** sayfasından (`ServiceInstaller`) tek tıkla da yönetilebilir.

---

## Platform Desteği ve Paketleme

Depoda dağıtım paketleri üretmek için hazır betikler bulunur (`jpackage` / JDK 25 gerektirir):

| Hedef | Betik | Çıktı / Açıklama |
| --- | --- | --- |
| Linux AppImage | `./scripts/build-appimage.sh` | Taşınabilir `AgaBridge` AppImage paketi |
| Linux RPM (Fedora vb.) | `./scripts/build-rpm.sh` | `rpmbuild` + `jpackage` ile `.rpm` paketi |
| Windows Kurulum (Windows'ta) | `scripts\build-windows-setup.bat` | `jpackage` (gömülü Java 25) + Inno Setup (`AgaBridge-Setup-0.1.1.exe`) |
| Windows Kurulum (Linux'tan çapraz) | `./scripts/build-windows-installer.sh` | `makensis` + NSIS (`AgaBridge-Lite-Setup-0.1.1.exe`, harici Java 25 gerektirir) |
| Dağıtım Klasörü | `./gradlew installDist` | `build/install/AgaBridge/` altında çalışmaya hazır paket |

---

## Proje Yapısı

```text
.
├── assets/                     # Uygulama logosu ve statik varlıklar
├── scripts/                    # Sistem tepsisi, Bluetooth, medya yardımcısı, servis ve paketleme betikleri
├── src/agabridge/
│   ├── Main.java               # Giriş noktası (GUI ve --service modu)
│   ├── model/                  # Ayar, bağlantı durumu, pano ve bildirim veri modelleri
│   ├── protocol/               # SyncMessage, PairingPayload, DiscoveryPacket, SessionCrypto
│   ├── service/                # LAN/Bluetooth taşıma, pano, fare, oyun kolu, ekran yansıtma, medya, bildirim servisleri
│   └── ui/                     # Özel çizimli koyu tema, Bento sayfaları, komut paleti, zoom ve tepsi köprüsü
├── test/agabridge/
│   └── CoreVerificationTest.java
└── build.gradle
```

---

## Doğrulama Testleri

Masaüstü çekirdek katmanı (`PairingPayload`, `SyncMessage`, `DiscoveryPacket`, `SessionCrypto`, ayar/pano kalıcılığı, gerçek LAN TCP soketi, UDP keşfi, yeniden bağlanma, ekran yansıtma akışı ve tek-örnek koordinasyonu) `test/agabridge/CoreVerificationTest.java` ile doğrulanır:

```bash
./gradlew test
```

Alternatif olarak doğrudan `javac` / `java` ile çalıştırmak için:

```bash
./gradlew installDist
mkdir -p build/test-classes
javac -cp "build/install/AgaBridge/lib/*" -d build/test-classes test/agabridge/CoreVerificationTest.java
java -ea -cp "build/test-classes:build/install/AgaBridge/lib/*" agabridge.CoreVerificationTest
```

---

## Lisans

Bu proje **GNU General Public License v3.0 (GPL-3.0)** ile lisanslanmıştır. Ayrıntılar için [LICENSE](LICENSE) dosyasına bakabilirsiniz.

---

## Geliştirme Süreci ve Yapay Zeka Desteği

Bu proje geliştirilirken **yapay zeka araçlarından aktif olarak yardım alınmıştır**. Mimari tasarım kararları, protokol ve şifreleme implementasyonu, Linux/Windows düşük seviye sistem entegrasyonları (FFM, `/dev/uinput`, BlueZ D-Bus, Winsock2, MPRIS2/SMTC), özel çizimli arayüz bileşenleri, hata ayıklama ve test süreçlerinin büyük bir bölümü yapay zeka destekli eşli programlama (AI-assisted development) yaklaşımıyla geliştirilmiş ve insan denetiminde gerçek cihazlar üzerinde test edilerek şekillendirilmiştir.

Projenin Android tarafı için: [github.com/AgaBridge/android](https://github.com/AgaBridge/android)
