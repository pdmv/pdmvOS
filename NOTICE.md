# Ghi nguồn tài nguyên

## Google Sans Flex

Copyright 2015 The Google Sans Flex Authors.

Ba bản static Regular, Medium và SemiBold được tạo từ Google Sans Flex để dùng trên các phiên bản Android TV hỗ trợ. Phân phối theo SIL Open Font License 1.1, kèm toàn văn tại `app/src/main/assets/fonts/OFL.txt`.

Nguồn [Google Fonts](https://github.com/google/fonts/tree/main/ofl/googlesansflex) và [Google Sans Flex](https://github.com/googlefonts/googlesans-flex).

## Solar Icons

Solar Icons của 480 Design, gói `@solar-icons/static` 2.3.3, phong cách Linear. Các SVG được chuyển thành Android VectorDrawable, giữ hình học đường nét gốc. Phân phối theo Creative Commons Attribution 4.0 International.

Nguồn [Solar Icons](https://github.com/saoudi-h/solar-icons) và [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/). Bản ghi nguồn kèm tài nguyên nằm tại `app/src/main/assets/solar/CREDITS.txt`.

## Ảnh nền và hiệu ứng âm thanh

Phân phối cùng dự án theo xác nhận của chủ dự án. Điều khoản nằm trong [ASSETS_LICENSE.md](ASSETS_LICENSE.md).

## Tên và biểu tượng ứng dụng

Biểu tượng ứng dụng được lấy từ các gói đã cài trên thiết bị. Các tên và nhãn hiệu xuất hiện trong ảnh chụp thuộc những chủ sở hữu tương ứng.

## Gradle Wrapper

Mã Gradle Wrapper được tạo từ Gradle 8.9, phân phối Gradle 8.11.1 được ghim checksum. Wrapper được cung cấp bởi dự án Gradle, theo Apache License 2.0. Mã wrapper và bản giấy phép nằm trong `gradle/wrapper/`.

Nguồn [Gradle 8.9](https://github.com/gradle/gradle/tree/v8.9.0).

## Bộ thu AirPlay

Phần giao thức AirPlay liên kết tĩnh với bản `shairplay` 0.13.0 đã chỉnh sửa tại `rust/third_party/shairplay/`, do tác giả thư viện công bố theo LGPL-3.0-or-later. Toàn văn GPL-3.0 và LGPL-3.0 đi kèm trong `app/src/main/assets/licenses/`. Tệp `pdmvOS-VERSION-source.tar.gz` trên trang phát hành chứa mã nguồn đúng bản dựng, các phụ thuộc Rust và hướng dẫn dựng lại với thư viện đã sửa đổi.

[Mã nguồn và giấy phép](https://docs.rs/crate/shairplay/0.13.0/source/LICENSE) · [Ghi chú nguồn gốc FairPlay](https://github.com/metaneutrons/shairplay-rust/blob/main/docs/fairplay-provenance.md)

Âm thanh AAC‑ELD dùng bộ giải mã AAC từ FFmpeg 7.1.5, dựng với các thành phần LGPL. Gói mã nguồn phát hành kèm mã nguồn FFmpeg đúng phiên bản và cấu hình dựng. [Mã nguồn FFmpeg](https://ffmpeg.org/releases/ffmpeg-7.1.5.tar.xz)


## AndroidX Media3 và phụ thuộc Java

Nhánh phát HTTP/HLS dùng AndroidX Media3 1.11.1 (Android Open Source Project), Guava/failureaccess (Google), AndroidX Concurrent Futures/ExifInterface/Annotations, Kotlin và JetBrains annotations. Phân phối theo Apache License 2.0; toàn văn và các thông báo có trong `app/src/main/assets/licenses/APACHE-2.0.txt` và `THIRD-PARTY-MEDIA.txt`. Danh sách phiên bản/checksum chính xác nằm trong `gradle/media3-artifacts.lock.json`. R8 8.10.24 chỉ là công cụ build, không được đóng gói vào ứng dụng.

Nguồn [AndroidX Media3](https://github.com/androidx/media), [Guava](https://github.com/google/guava), [Kotlin](https://github.com/JetBrains/kotlin) và [JetBrains annotations](https://github.com/JetBrains/java-annotations).
