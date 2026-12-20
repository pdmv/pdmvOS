# Phát triển

## Môi trường

- JDK 17.
- Android SDK platform 36, build-tools 35.0.0 và Android NDK 27.
- Rust (`rustup`, `cargo`) kèm các target Android (`aarch64-linux-android`, `armv7-linux-androideabi`, `x86_64-linux-android`).
- Python 3.9 trở lên.
- Android Platform Tools để làm việc với thiết bị.

Đặt `JAVA_HOME`, `ANDROID_HOME` theo môi trường của bạn. Gradle Wrapper ghim Gradle 8.11.1 và kiểm tra checksum của bản phân phối.

```sh
./tools/validate.sh
./gradlew :app:assembleDebug
# Windows
# gradlew.bat :app:assembleDebug
```

APK debug nằm ở `app/build/outputs/apk/debug/app-debug.apk`. Khóa debug dành cho môi trường phát triển; bản release chính thức dùng chứng chỉ ký riêng.

## Build offline và Media3

Nhánh HTTP/HLS dùng Media3 1.11.1. `gradle/media3.properties` và `gradle/android-toolchain.properties` dùng chung cho Gradle và công cụ build SDK. Min SDK 26 và target SDK 35 được giữ nguyên.

Tải cache phụ thuộc từ Google Maven/Maven Central một lần, sau đó build không cần mạng:

```sh
./tools/fetch-media-deps.sh
./tools/build-offline.sh release
```

`gradle/media3-artifacts.lock.json` khóa tên/phiên bản/SHA-256 của JAR/AAR và dexer; Gradle còn dùng lockfile và verification metadata tại `tools/media-deps/`. Công cụ offline xác minh cache và yêu cầu compile SDK đáp ứng metadata AAR trước khi dùng. JDK/SDK/NDK và khóa ký vẫn phải được chuẩn bị theo môi trường phát triển.

APK source bundle do `tools/package-release-source.sh` tạo kèm cache Maven đã khóa để có thể dựng lại offline. Khi thay thư viện, cập nhật cả dependency lock, checksum và thông báo giấy phép; không sửa artifact để bỏ kiểm tra tương thích.

## Cấu trúc

| Đường dẫn | Nội dung |
| --- | --- |
| `app/src/main/java/dev/pdmv/os/` | Activity, renderer, cầu nối JNI (`NativeCore`) và trạng thái hệ thống Android |
| `rust/` | Nhân Rust (`pdmvos-core`): xử lý ảnh/blur, vật lý lò xo, hình học bố cục và chính sách miền |
| `app/src/main/assets/` | Font, hình nền, nguồn biểu tượng và thông tin giấy phép |
| `app/src/main/res/` | Icon Android, âm thanh, manifest resources |
| `tools/` | Build, ký, vận hành ADB và phát hành |
| `tests/` | Kiểm tra Java thuần, Python và bộ kiểm thử thiết bị |
| `docs/` | Hướng dẫn và ảnh chụp công khai |
| `version.properties` | Phiên bản dùng chung cho Gradle, build offline và bộ cài |

`MainActivity` phối hợp input và vòng đời. `NativeSurfaceView` dùng Choreographer và render node của Android. Các lớp `SpringValue`, `MotionProfile`, `DrawerFlow`, `FocusMotion` xử lý chuyển động; `WallpaperStore` chuẩn bị ảnh trên worker; `UiSounds` phát hiệu ứng; `TileRepository` đọc và sắp xếp ứng dụng.

## Kiểm tra

`tools/validate.sh` chạy kiểm tra Python, mô hình chuyển động Java và các ràng buộc tài nguyên/giao diện. CI cũng dựng APK debug từ Gradle.

Bộ kiểm thử thiết bị dùng instrumentation và cần chữ ký phù hợp với APK đích.

```sh
./tools/build-tv-tests.sh
adb -s SERIAL install -r app/build/tv-instrumentation/tv-tests.apk
adb -s SERIAL shell am instrument -w -e mode rapid-sequence -e cycles 24 dev.pdmv.os.tests/.TvAcceptance
```

Để thử APK release bằng khóa phát hành, đặt `PDMVOS_TEST_SIGNING=release` khi dựng test. Mode `interaction-soak` chạy chuỗi phím trước/sau mở ứng dụng, hủy mở và thử thiếu RAM. `-e expect-recovery true` bật xác nhận phục hồi bộ đệm; `-e run-id TEN_LUOT` lưu báo cáo trong thư mục riêng.

Các phép thử có thể thay đổi trạng thái UI tạm thời. Bộ kiểm thử sao lưu và khôi phục cấu hình khi kết thúc. Nên dùng thiết bị thử và lưu riêng cấu hình cần giữ.

## Fork và bản ký riêng

Một fork có thể dựng debug ngay với Gradle. Để phát hành bằng khóa của fork, chọn danh tính ứng dụng/phân phối phù hợp và thay `release-signing.json` bằng chứng chỉ của fork theo quy trình tại [releasing.md](releasing.md). `PDMVOS_RELEASE_REPOSITORY=OWNER/REPO` chọn nơi tải release cho công cụ cài đặt.


### Khóa debug khi dựng offline

Bộ nguồn không chứa khóa ký. `build-offline.sh debug` dùng khóa debug có sẵn ở `~/.android/debug.keystore` hoặc biến `PDMVOS_DEBUG_KEYSTORE`; nó không tự thay danh tính ký. Nếu máy chưa có khóa, có thể để Gradle tạo khóa debug trong lần dựng đầu hoặc tự tạo khóa phát triển riêng rồi truyền đường dẫn cho build offline. Không dùng khóa debug làm bản phát hành: `check-release.py` kiểm tra đúng pin chứng chỉ production.

Gói ứng viên bao gồm crate Rust đã vendor, artifact Maven đã đối chiếu hash và FFmpeg source archive. Vẫn cần cài JDK 17, SDK/NDK và Rust targets theo hướng dẫn. Cache source đa nền tảng dùng `cargo fetch --locked --manifest-path rust/Cargo.toml`; sau khi đầy đủ, `PDMVOS_GRADLE_OFFLINE=1 tools/prepare-release.sh` dựng ứng viên mà không tải phụ thuộc.
