# NucDroid

Aplikasi Android native untuk pemindaian keamanan web berbasis binary **Nuclei ProjectDiscovery**. Pengguna tidak perlu menulis perintah shell: cukup menulis prompt bahasa natural, AI mengubahnya menjadi perintah `nuclei`, pengguna mengonfirmasi, lalu scan berjalan di background.

- **Package:** `com.nucdroid.app`
- **Min SDK:** 26 (Android 8.0)
- **Target/Compile SDK:** 34 (Android 14)
- **Bahasa:** Kotlin + Jetpack Compose Material 3
- **Tema:** hitam + hijau neon

## Fitur

- **Home / AI Scan** — status Nuclei (Ready/Not Found), versi, jumlah template, prompt besar, chip contoh termasuk preset **Cepat (Tes)**, streaming respons AI, kotak perintah monospace yang bisa diedit, RUN/STOP, terminal realtime berwarna per severity, dan tombol **TES KONEKSI**.
- **Animasi loading** — radar scan berputar, teks status berganti tiap 2 detik, progress bar indeterminate, counter waktu/temuan/log, efek typewriter, dan tombol **BATALKAN SCAN**; bisa dimatikan lewat toggle **Animasi Loading** di Settings.
- **Manual Mode** — tab kecil di Home untuk mengetik target dan flag Nuclei sendiri; preset Cepat (7 file template spesifik), Kerentanan, Misconfig + Exposure, CVE, Default Login, dan **DAST / Fuzzing (SQLi, XSS)** dengan flag `-dast` (rate limit 30, concurrency 10, disertai peringatan izin sebelum scan). Preset DAST punya toggle **Cari parameter otomatis** (default ON): crawler mengambil halaman target (timeout 5 detik, User-Agent sama dengan Nuclei), mengumpulkan semua href `<a>`, `src` frame/iframe, meta refresh, dan form GET (action kosong/relatif, kutip tunggal/ganda/tanpa kutip, tag huruf campuran), membuang path berbahaya (logout/signout/delete/remove/destroy/drop) dan file statis, lalu mengunjungi maksimal 10 halaman turunan berprioritas (kata search/product/detail/page/user, lalu .jsp/.php/.asp/.aspx) dengan total request crawler + verifikasi fallback maksimal 25. Crawler, verifikasi fallback, dan tombol **Cek Target** memakai `ScannerHttpClient` dengan trust-all khusus target scan (target bersertifikat self-signed/expired/rantai tidak dikenal tetap bisa diperiksa seperti Nuclei/Burp/ZAP), redirect maksimal 5x termasuk http ke https; kondisi sertifikat yang bermasalah dicatat di terminal dan di kartu Cek Target. Setiap halaman dicatat di terminal sebagai `[DAST-CRAWL] GET ... -> status ..., final URL ..., ukuran HTML ..., link ditemukan ..., form ditemukan ...` atau `-> GAGAL: ...`; total halaman menghitung setiap percobaan GET. Daftar URL dijalankan dengan `-l <daftar>`; jika crawler 0 hasil, daftar tebakan umum (termasuk varian .jsp/.php/.asp/.aspx) diverifikasi GET dulu, hanya status 404 yang dibuang, error jaringan dicatat terpisah. Preset memakai flag `-insecure`; jika binary Nuclei tidak mendukungnya (v3.11.1 menolak flag itu), flag dilewati dengan peringatan karena Nuclei sudah menerima sertifikat target tanpa verifikasi TLS secara default. Target yang sudah mengandung `?` melewati crawler. Hasil 0 temuan dijelaskan sebagai bukan bukti target aman (bukan centang hijau), kartu hasil menampilkan **Template dieksekusi: N** dan **HTTP connections**, serta temuan DAST menampilkan matched-at, parameter, dan payload (monospace, tekan lama untuk menyalin).
- **Results** — parsing JSONL menjadi daftar temuan, filter severity, pencarian, detail temuan, copy, share, export JSONL, tombol **Jelaskan dengan AI** per temuan (analisis disimpan di Room), **Analisis Ulang**, **Copy Analisis**, **Copy Prompt AI**, **Analisis Semua dengan AI** untuk temuan Medium ke atas di sesi terakhir, serta **Export Laporan** sesi aktif ke **HTML / Markdown / JSON** lewat Storage Access Framework dan **Pratinjau Laporan** HTML di WebView internal (JavaScript dimatikan). Render analisis mendukung `##`, **tebal**, *miring*, `kode` inline, bullet, daftar bernomor, dan blok kode.
- **History** — riwayat scan dari Room (target, prompt, command, tanggal, jumlah temuan, status termasuk CANCELLED/WARNING), scan ulang, hapus, dan **Export Laporan** per sesi ke HTML / Markdown / JSON serta **Pratinjau Laporan**.
- **Templates** — 9 kategori template beserta jumlahnya, update template, daftar file YAML, dan viewer isi YAML.
- **Settings** — bagian **AI**: Base URL (default `https://api.openai.com/v1`), API Key terenkripsi dengan tombol lihat/sembunyi, nama model bebas, **Fetch Models**, **Tes Koneksi AI** (kirim "Balas dengan kata OK" ke chat completions, timeout 30 detik, menampilkan waktu respons), temperature, max tokens, system prompt, default Nuclei (rate limit, concurrency, timeout, retries, proxy, custom header), toggle **Gunakan Resolver DNS Lokal** (default OFF), dan toggle **Animasi Loading** (default ON).
- **Background scan** — Foreground Service dengan notifikasi dan tombol STOP.

## Struktur Project

```
app/src/main/java/com/nucdroid/app/
├── ai/            NucleiKnowledge, AiClient, PromptCommandParser, CommandValidator
├── data/          SettingsStore (EncryptedSharedPreferences), ScanRepository, ExportUtils
│   └── local/     Room: AppDatabase (v3), ScanDao, ScanEntity, FindingEntity, FindingAnalysisEntity
├── report/        ReportGenerator (HTML/Markdown/JSON), ReportExporter (SAF + FileProvider)
├── nuclei/        NucleiManager, NucleiRunner, NucleiOutputParser, LocalDnsProxy, ScanStateHolder
├── service/       ScanService (foreground service + notifikasi)
├── viewmodel/     Home, Results, History, Templates, Settings, factory
└── ui/            tema, komponen, layar Compose, navigasi
```

## Build APK Debug

Prasyarat: JDK 17, Android SDK Platform 34, Build-Tools 34.0.0. Gradle wrapper sudah disertakan.

```bash
export JAVA_HOME=/path/ke/jdk-17
export ANDROID_HOME=/path/ke/android-sdk
./gradlew assembleDebug
```

APK dihasilkan di:

```
app/build/outputs/apk/debug/app-debug.apk
```

Perintah lain:

```bash
./gradlew testDebugUnitTest   # unit test validator, parser, dan local DNS proxy
./gradlew lintDebug           # Android lint
```

## Binary Nuclei

Binary yang dipakai adalah rilis resmi **linux/arm64 static** (rilis resmi Nuclei tidak menyediakan asset `android/arm64`). Binary sudah diletakkan di:

```
app/src/main/jniLibs/arm64-v8a/libnuclei.so
```

File tersebut adalah binary `nuclei` v3.11.1 yang di-rename menjadi `libnuclei.so`. `AndroidManifest.xml` sudah memakai `android:extractNativeLibs="true"`, dan `app/build.gradle.kts` memakai `useLegacyPackaging = true`.

Jika ingin mengganti binary secara manual:

1. Unduh `nuclei_<versi>_linux_arm64.zip` dari [GitHub ProjectDiscovery/nuclei](https://github.com/projectdiscovery/nuclei/releases).
2. Ekstrak file `nuclei` dari zip.
3. Salin menjadi `app/src/main/jniLibs/arm64-v8a/libnuclei.so` (pastikan executable: `chmod +x`).
4. Build ulang APK.

Binary dijalankan langsung dengan `ProcessBuilder` dari `applicationInfo.nativeLibraryDir + "/libnuclei.so"` (bukan `sh -c`). Semua proses Nuclei memakai environment yang sama: `HOME=filesDir/home`, `XDG_CONFIG_HOME=filesDir/home/.config`, `XDG_CACHE_HOME=filesDir/home/.cache`, `TMPDIR=cacheDir`, dan `SSL_CERT_FILE=filesDir/cacert.pem`. Path tersebut didefinisikan satu kali di `NucleiPaths.kt`.

> Jika repository di-clone memakai Git LFS, jalankan `git lfs install && git lfs pull` agar `libnuclei.so` ikut terunduh.

### Update Nuclei dari aplikasi

Tombol **Update Nuclei** mengambil rilis terbaru dari GitHub API `ProjectDiscovery/nuclei`, memilih asset `android_arm64` bila ada atau fallback `linux_arm64`, lalu mengunduhnya dengan progress. Binary dipasang ke `nativeLibraryDir` bila direktori tersebut bisa ditulis; jika tidak, ke `filesDir/bin/libnuclei.so`.

Catatan Android 10+: eksekusi file dari direktori aplikasi yang writable dapat diblokir oleh kebijakan W^X. Bila itu terjadi, aplikasi mendeteksinya, memberi pesan yang jelas, dan tetap memakai binary bawaan dari `nativeLibraryDir`. Untuk benar-benar mengganti binary bawaan, ganti `libnuclei.so` lalu build ulang APK.

### Template Nuclei

Template disimpan di `filesDir/home/nuclei-templates`. Tombol **Download / Update Template** di tab Templates (dan tombol yang sama di Home) menjalankan:

```
libnuclei.so -update-templates -nc
```

dengan `HOME=filesDir/home`, sehingga template tersimpan di `filesDir/home/nuclei-templates`. Flag `-duc` sengaja **tidak** dipakai di sini karena pada Nuclei 3.x flag tersebut membuat update template dilewati. Output stdout/stderr dialirkan realtime ke log/terminal.

Sebelum scan dimulai, `ScanService` memeriksa folder template:

1. Jika belum ada atau tidak berisi file `.yaml`/`.yml`, aplikasi otomatis menjalankan `-update-templates` dan menampilkan status **Mengunduh template Nuclei...** sampai selesai.
2. Jika folder tetap kosong, scan dibatalkan dengan pesan error yang jelas.
3. Jika template tersedia, perintah scan selalu memakai `-t <path absolut folder template>`. Flag `-t` dari AI atau input manual diganti dengan path absolut aplikasi.

Jika filter `-tags`/`-severity` tidak cocok dengan satu pun template, aplikasi menampilkan pesan agar filter dilonggarkan, bukan sekadar kode keluar 1.

## Tes Koneksi

Tombol **TES KONEKSI** di Home menjalankan perintah tetap berikut (tanpa `-silent`, `-proxy`, `-tags`, maupun `-severity`):

```
libnuclei.so -u https://example.com -t <path>/nuclei-templates/http/technologies/tech-detect.yaml -jsonl -nc -duc -timeout 10 -retries 1
```

- Jika `tech-detect.yaml` tidak ada di path tersebut, aplikasi mencari file bernama `tech-detect.yaml` secara rekursif di folder template.
- Terminal menampilkan perintah lengkap, seluruh stdout, seluruh stderr dengan prefix `[STDERR]`, dan exit code.
- Jika exit code 0 dan minimal satu baris JSON valid, aplikasi menampilkan banner hijau **TES BERHASIL: Nuclei, DNS, internet, dan parser normal.** dan menyimpan temuannya ke Results/History.
- Jika 0 JSON atau exit code bukan 0, status menjadi **FAILED** dan banner merah **TES GAGAL** menampilkan error asli dari stderr.

## Menjalankan Pertama Kali

1. Install APK debug.
2. Izinkan notifikasi (Android 13+) agar notifikasi scan background tampil.
3. Buka **Home**. Template akan diunduh otomatis saat scan pertama; bisa juga lewat tab **Templates → Download / Update Template**.
4. Buka **Settings**, isi konfigurasi AI, lalu kembali ke **Home**.

## Mengisi API Key, Base URL, dan Fetch Model

Di **Settings → AI**:

| Provider | Base URL |
|---|---|
| OpenAI | `https://api.openai.com/v1` |
| OpenRouter | `https://openrouter.ai/api/v1` |
| Groq | `https://api.groq.com/openai/v1` |
| Ollama (emulator Android) | `http://10.0.2.2:11434/v1` |
| Ollama (perangkat fisik) | `http://<IP-LAN>:11434/v1` |

Langkah:

1. Isi **Base URL**.
2. Isi **API Key** (field password, disimpan dengan `EncryptedSharedPreferences`). Untuk Ollama lokal boleh dikosongkan.
3. Tekan **Fetch Models**. Aplikasi memanggil `GET {baseUrl}/models` dengan header `Authorization: Bearer <APIKEY>` bila key diisi.
4. Pilih model dari dropdown, atau ketik nama model secara manual.
5. Tekan **Test Connection** untuk memastikan koneksi dan daftar model.
6. Atur Temperature, Max Tokens, System Prompt, dan default Nuclei bila perlu.
7. Tekan **Simpan Pengaturan**.

Chat memakai endpoint OpenAI-compatible `POST {baseUrl}/chat/completions` dengan `stream=true`.

## Contoh Prompt Pertama

```text
scan https://example.com cari xss dan sqli severity high critical
```

Contoh lain:

```text
scan https://example.com cek kerentanan CVE terbaru severity high critical
scan https://example.com cari exposed files dan sensitive files severity medium high critical
scan https://example.com cek subdomain takeover severity high critical
scan https://example.com lakukan full scan semua kategori severity medium high critical dengan rate cepat
```

Alur:

1. Tulis prompt lalu tekan **GENERATE COMMAND**.
2. AI streaming mengembalikan JSON:
   ```json
   {"command":"nuclei -u https://example.com -tags xss,sqli -severity high,critical -rl 50 -c 25 -timeout 10 -jsonl -v -nc -duc","explanation":"...","risk":"medium"}
   ```
3. Perintah tampil di kotak monospace dan bisa diedit.
4. Tekan **RUN**, periksa dialog konfirmasi, lalu **JALANKAN SCAN**.
5. Terminal menampilkan output realtime (stdout dan stderr). Tekan **STOP** atau **BATALKAN SCAN** untuk menghentikan proses Nuclei; status menjadi **CANCELLED**.
6. Buka **Results** untuk melihat temuan, lalu tekan **Jelaskan dengan AI** pada kartu atau detail temuan. Analisis Bahasa Indonesia (Ringkasan, Dampak, Bukti dari Scan, Cara Reproduksi, Cara Memperbaiki, Kemungkinan False Positive) disimpan di Room sehingga tetap ada setelah aplikasi dibuka ulang. **Analisis Ulang** menimpa analisis lama, **Copy Prompt AI** menyalin prompt lengkap untuk chatbot manual.
7. Tekan **Pratinjau Laporan** untuk melihat HTML laporan di WebView dalam aplikasi (JavaScript dimatikan) sebelum menyimpan, atau **Export Laporan** di **Results** (sesi yang sedang ditampilkan) / kartu **History**, pilih format HTML/Markdown/JSON, lalu pilih lokasi simpan lewat Storage Access Framework. Nama file default `NucDroid_<host>_<yyyyMMdd_HHmm>.<ext>` (mis. `NucDroid_demo.testfire.net_20261230_1501.html`). MIME CreateDocument dan share intent mengikuti format (`text/html`, `text/markdown`, `application/json`). Setelah tersimpan muncul toast dan tombol **Bagikan** lewat share intent FileProvider.

Preset **Cepat (Tes)** memakai:

```
-tags tech,misconfig,exposure -severity info,low,medium,high,critical -rl 50 -c 25 -timeout 10
```

## Cara Membaca Hasil Scan

- Baris stdout yang diawali `{` diparse sebagai temuan JSONL; baris lain dan seluruh stderr ditampilkan di terminal sebagai log (`[STDERR]` untuk stderr).
- `-silent` dihapus dan diganti `-v` agar log/error terlihat.
- Default severity adalah `info,low,medium,high,critical`; temuan info/low tidak dibuang.
- Target tanpa skema memakai `http://`; URL final ditulis di terminal (`[INFO] Target final: ...`).
- Jika 0 temuan tetapi log berisi error request (timeout, connection refused, no such host, proxy error), kartu hasil menampilkan peringatan kuning **0 temuan, tapi ada error request. Cek terminal / coba Tes Koneksi.**
- Jika exit code bukan 0, status menjadi **FAILED** dan error terakhir dari stderr ditampilkan di kartu hasil.

## Keamanan Perintah

Sebelum dijalankan, perintah divalidasi oleh `CommandValidator`:

- Harus diawali token `nuclei`.
- Menolak `;`, `&&`, `||`, `|`, backtick, `$(`, `$`, `>`, `<`, `&`, dan baris baru.
- Menolak perintah selain Nuclei.
- Menolak flag berbahaya seperti `-update-templates`, `-version`, `-h`, `-o`, dan `-output` pada mode scan.
- Wajib memiliki target `-u`/`-target`/`-l`.
- Membuang `-silent` bila ada dan selalu menambahkan `-jsonl -v -nc -duc` bila belum ada.
- Menambahkan default severity `info,low,medium,high,critical` bila `-severity` belum ada.
- Menormalkan target tanpa skema menjadi `http://`.
- Menambahkan default dari Settings hanya jika flag terkait belum ada.

Proses dijalankan dengan `ProcessBuilder` sebagai argumen terpisah, tanpa shell.

## Catatan Teknis

- **CA bundle:** binary Nuclei adalah build Linux, sehingga tidak otomatis memakai CA store Android. Aplikasi membawa `assets/cacert.pem`, menyalinnya ke `filesDir/cacert.pem`, dan mengisi `SSL_CERT_FILE` agar request HTTPS dan update template bisa memverifikasi sertifikat.
- **DNS lokal:** resolver Go pada build Linux membaca `/etc/resolv.conf`, yang tidak tersedia untuk aplikasi Android. NucDroid menyediakan `LocalDnsProxy` loopback yang meng-resolve hostname memakai resolver Android. Toggle **Gunakan Resolver DNS Lokal** di Settings default **OFF**; argumen `-proxy http://127.0.0.1:<port>` hanya ditambahkan saat toggle ON. Status proxy aktif/nonaktif selalu ditulis di terminal. Protokol `dns`/`network`/`ssl` yang tidak melewati HTTP proxy dapat membutuhkan resolver tambahan.
- **AI JSON:** AI diminta membalas hanya JSON valid. Parser tetap toleran terhadap code fence dan fallback perintah polos yang diawali `nuclei`.
- **Database:** Room v3 menyimpan `scans` (termasuk metadata preset, durasi, template dieksekusi, HTTP connections, versi template), `findings`, dan `finding_analyses` dengan foreign key cascade; migrasi 1 → 2 menambah tabel `finding_analyses` dan migrasi 2 → 3 menambah kolom metadata scan, sehingga data scan/temuan lama tidak hilang. Menghapus riwayat scan menghapus temuan dan analisisnya.
- **Laporan:** HTML mandiri tanpa JavaScript dengan CSS inline dan gaya cetak, seluruh teks temuan/analisis di-escape, header sensitif/cookie/path internal/API Key disaring sebelum file ditulis. Sebelum file ditulis, `ReportExporter` memvalidasi HTML diawali `<!DOCTYPE html>`, Markdown diawali heading, dan JSON dapat diparse; teks detail satu temuan (`ExportUtils.findingDetailText`) dipisahkan total dari laporan scan. Laporan JSON memuat field asli Nuclei yang tersimpan dalam `nuclei_raw`.
- **API Key:** disimpan di `EncryptedSharedPreferences` (AES256-GCM untuk value, AES256-SIV untuk key).

## Batasan

- Satu target `-u` per scan melalui UI; flag `-l` tetap dikenali oleh validator tetapi tidak ada pemilih file daftar target.
- Template headless membutuhkan browser/headless engine tambahan yang tidak dibundel.
- Analyze with AI membutuhkan provider yang kompatibel dengan OpenAI Chat Completions.
- Kualitas perintah bergantung pada model AI yang dipilih; pengguna tetap dapat mengedit perintah sebelum RUN.
