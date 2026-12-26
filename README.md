# Jemini

Jemini adalah asisten AI yang menjalankan model bahasa kecil langsung di browser
menggunakan WebGPU. Tidak perlu API key dan percakapan tidak dikirim ke server
AI. Riwayat chat disimpan di penyimpanan lokal browser.

## Menjalankan

Gunakan browser modern yang mendukung WebGPU (misalnya Chrome atau Edge terbaru)
dan koneksi internet untuk mengunduh model saat pertama kali digunakan.

```sh
python3 -m http.server 8000
```

Buka <http://localhost:8000>, lalu pilih **Muat AI di perangkat ini**. Unduhan
model pertama sekitar 400 MB; setelah itu model dapat digunakan kembali melalui
cache browser. Komputer harus memiliki memori dan GPU yang cukup.

## Catatan

- Inferensi dilakukan di perangkat menggunakan Qwen 2.5 0.5B melalui WebLLM.
- Model kecil dapat memberikan jawaban yang kurang akurat dibanding layanan AI
  cloud. Periksa kembali informasi penting.
- File pustaka WebLLM dan bobot model diunduh dari CDN saat dibutuhkan; Jemini
  tidak memakai API AI eksternal.
