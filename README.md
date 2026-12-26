# Jemini

Jemini adalah aplikasi chat AI eksperimental yang memproses percakapan langsung
di perangkat. Repositori ini memiliki prototipe browser dan aplikasi Android
native. Inferensi chat tidak memerlukan API key dan tidak dikirim ke server AI.

## APK Android

APK dan model AI diunduh terpisah agar model besar tidak membebani instalasi.
Unduh model `.litertlm` yang kompatibel menggunakan browser atau pengelola
unduhan, lalu pilih file tersebut di Jemini. Koneksi internet hanya diperlukan
untuk mendapatkan APK dan model; chat berjalan lokal setelah model dimuat.

1. Buka workflow **Build Android APK** di GitHub Actions dan jalankan, atau
   unduh artifact APK dari workflow yang sudah selesai.
2. Pasang `app-debug.apk` di perangkat Android 8.0 atau lebih baru.
3. Unduh model `.litertlm` yang didukung LiteRT-LM, misalnya model Gemma dari
   [LiteRT Community di Hugging Face](https://huggingface.co/litert-community).
   Periksa lisensi dan kebutuhan perangkat di halaman model.
4. Di Jemini, pilih file `.litertlm`. Aplikasi menyalinnya ke penyimpanan
   privatnya dan memuat inferensi lokal.

Aplikasi ditujukan untuk ponsel dengan RAM sekitar 6 GB atau lebih. Kecepatan
dan kualitas jawaban bergantung pada model dan kemampuan perangkat; model lokal
yang lebih kecil bisa kurang cakap dibandingkan layanan AI cloud.

## Fitur Android

- Chat teks lokal dan riwayat percakapan yang tersimpan di perangkat.
- Ekspor jawaban terakhir ke TXT, file kode berdasarkan label bahasa, atau PDF.
- Ekspor jawaban sebagai slide HTML sederhana.
- Tidak ada API key; aplikasi tidak meminta izin internet.

Pembuatan gambar dan video belum disertakan. Fitur tersebut memerlukan model
terpisah dengan kebutuhan penyimpanan dan komputasi yang jauh lebih besar.

## Prototipe browser

Gunakan browser modern yang mendukung WebGPU dan koneksi internet untuk unduhan
model pertama:

```sh
python3 -m http.server 8000
```

Buka <http://localhost:8000>. Prototipe browser memakai WebLLM dan terpisah dari
runtime model Android native.
