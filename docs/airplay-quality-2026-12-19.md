# AirPlay: chất lượng video và độ ổn định

Bản làm việc pdmvOS 4.1.8 / 40108, kiểm thử trực tiếp trên Sony BRAVIA 4K GB ATV3 (Android 9, armeabi-v7a). Chưa phát hành công khai.

## Thay đổi

- Chọn profile theo kích thước panel và khả năng giải mã AVC phần cứng, giới hạn 4K/60; Sony này được nhận diện 3840×2160@60. Đây là giới hạn quảng bá; nguồn Mac/iOS vẫn quyết định độ phân giải và tốc độ khung hình thực gửi.
- Video trên Sony dùng SurfaceView với buffer đúng kích thước nguồn, tách khỏi canvas giao diện 1080p. Giữ hình dạng, màu sắc giao diện Home. Riêng video Sony giữ khung toàn màn hình và toast phủ lên thay cho co/di chuyển lớp video, tránh đưa video qua lớp GPU 1080p khi animation.
- Không mở lại bộ giải mã khi nhận lặp cùng Surface; chỉ cấu hình lại khi Surface hoặc stream đổi. Gửi cấu hình ưu tiên giải mã thời gian thực và operating-rate theo profile; log Sony cho biết driver bỏ qua hai gợi ý này nên không quy cải thiện cho chúng. Không bật cờ low-latency khi codec không hỗ trợ (Sony này báo false).
- Thay MediaPlayer của đường phát URL/HLS bằng Media3 ExoPlayer 1.11.1, chạy trên HandlerThread riêng. HLS MPEG-TS và fMP4/CMAF, MP4 thường dùng chung luồng xử lý. Giữ giới hạn buffer hữu hạn, chọn track theo thiết bị, không ép HDR/codec vượt khả năng.
- Kiểm soát callback bằng generation token, gộp yêu cầu, giữ lần tua mới nhất trong retry; tái tạo Surface không tạo lại player. Retry hữu hạn cho lỗi mạng tạm thời; lỗi định dạng/quyền truy cập là lỗi kết thúc. Có watchdog startup/buffering.
- Cập nhật compile SDK 36, build tools 35.0.0, AGP 8.10.1, Gradle 8.11.1 và R8 8.10.24 để phù hợp Media3. minSdk 26, targetSdk 35 giữ nguyên. Khóa phiên bản/hash các thư viện và hỗ trợ build offline từ cache đã xác minh; bổ sung giấy phép.
- Cấu hình HTTP localhost khai báo rõ includeSubdomains=false để qua release lint; phạm vi cleartext không mở rộng.

## Kết quả đã đo

| Kiểm thử trên Sony | Kết quả |
| --- | --- |
| Media3 HLS MPEG-TS | PASS |
| Media3 HLS fMP4/CMAF | PASS; MediaPlayer cũ thất bại với cùng fixture |
| Media3 HEVC Main10 SDR 3840×2160@30 | PASS |
| AVC 3840×2160@60 trên SurfaceView thử nghiệm | PASS; 300 frame/5.0014 giây, khoảng 59.98 fps, 0 drop trong cửa sổ đo |
| AVC 3840×2160@60 trên chính AirPlaySurface của MainActivity | PASS; buffer 3840×2160, view 1920×1080; 301 frame/5.0025 giây, khoảng 60.17 fps, 0 drop trong cửa sổ đo |
| Pause, tua liên tiếp, hủy/tạo Surface, tái dùng ID, tua trong retry | PASS |
| HTTP 503 rồi phục hồi; lỗi mạng giả lập rồi retry; lỗi vĩnh viễn báo một lần | PASS |

Số fps là bộ đếm frame renderer của Media3 trong cửa sổ ngắn; sai số biên thời gian có thể cho kết quả hơi trên 60. Không đồng nghĩa không có drop lúc startup hoặc trong toàn phiên. Cửa sổ native-panel có maximumConsecutiveDrops=7 tính cả thời gian ngoài đoạn đo. Kiểm thử HTTP dùng fixture không mã hóa, server localhost thuộc bài kiểm thử.

SurfaceFlinger xác nhận lớp video nhận buffer 4K; điều này không tự chứng minh mọi điểm ảnh trên panel hoặc nguồn AirPlay thực tế đều là 4K. Không dùng upscale để gọi nguồn 1080p là 4K.

Phiên Mac trước nâng cấp profile: người dùng xác nhận đã thấy hình trên Sony; nguồn AVC 1920×1080, khoảng 176 giây, 7080 frame đưa ra Surface, 1 frame bỏ do trễ. Log codec output trung bình 140 ms, hàng đợi trước codec trung bình dưới 1 ms. Đây không phải phép đo độ trễ đầu-cuối Mac→panel. Phiên Mac mới đã được xác minh ở các độ phân giải trong phần dưới; chưa đo độ trễ đầu-cuối bằng thiết bị đo độc lập. Playout buffer 55 ms giữ nguyên cho đến khi có số đo nguồn thật.

## Phiên phản chiếu thực sau nâng cấp

Người dùng đã kết nối lại từ chính Mac và xác nhận: “Nét hơn, chuyển động mượt, độ trễ chấp nhận được”. Phiên chạy khoảng 109 giây, nguồn desktop biến thiên khoảng 45.0 fps (4901 frame nhận), không phải phép thử nguồn 60 fps cố định.

| Giai đoạn nguồn thực | Thời gian xấp xỉ | Frame đưa ra Surface / bỏ do trễ | Hàng đợi trước codec / codec output trung bình |
| --- | --- | --- | --- |
| 1920×1080 ban đầu | 14 giây | 657 / 7 | 1 / 120 ms |
| 3840×2160 | 20.5 giây | 796 / 0 | 3 / 98 ms |
| 3024×1964 theo màn hình Mac, buffer codec căn hàng 3024×1968 | 74 giây | 3429 / 2 | 2 / 61 ms |

Tổng 4882 frame đưa ra Surface và 9 frame bỏ do trễ trong các đoạn codec. Frame nhận và frame đưa ra Surface không bằng nhau do startup/chuyển cấu hình/kết thúc. Bộ giải mã phần cứng và SurfaceFlinger cùng xác nhận buffer 3840×2160 trong đoạn 4K; không phải chỉ nâng profile quảng bá hoặc upscale nguồn 1080p. Nguồn có thể đổi độ phân giải theo chế độ phản chiếu và màn hình nguồn của Mac.

Các số queue/codec là số nguyên từ log, không phải độ trễ đầu-cuối hay thời gian xử lý VPU thuần. Không suy ra phần trăm cải thiện từ hai phiên có nội dung, kích thước và nhịp nguồn khác nhau. Người dùng đã nghiệm thu cảm nhận; chưa có soak test nhiều giờ hoặc phép đo photon-to-photon.

## Xác minh bản cài cuối

- Gradle assembleRelease (kèm release lint): PASS.
- Build offline, tools/validate.sh (36 bài Rust và các kiểm tra Java/chuyển động/media), tools/check-public.py, git diff --check: PASS.
- Bản release cài lên Sony: menu AirPlay/Wi-Fi và final-ui đều PASS.
- SHA-256 APK thử nghiệm: `9c904e65a79ecb9fb275c8e511cc8ca47c211f23c7b3a57f8c75d949e1ddd0aa`.
- APK phát hành cũ trong dist giữ nguyên. Chưa commit/push/phát hành.

## Giới hạn và phần cần nghiệm thu

- Mac đã nghiệm thu hình ảnh và cảm nhận độ trễ. Còn cần iPhone/iPad, kiểm thử âm thanh đồng bộ, phép đo độ trễ đầu-cuối và chạy dài trên mạng thật. Chưa kiểm thử iOS trong đợt này.
- TV báo HDR10/HLG nhưng các fixture hiện là SDR; HEVC Main10 không đồng nghĩa HDR đã được nghiệm thu. Chưa xác minh Dolby Vision, Atmos, passthrough/bit-perfect, multiroom hoặc AWDL.
- Apple TV app/nội dung có bảo vệ chưa được tái hiện và chưa được xác nhận hoạt động. Các thay đổi không cung cấp chứng nhận Apple TV/AirPlay, không thay đổi xác thực, mã hóa hay cơ chế bảo vệ nội dung. Khả năng phát nội dung được bảo vệ cần đường tích hợp được cấp phép phù hợp.
- Không cam kết hỗ trợ mọi chuẩn hoặc độ trễ bằng không. Kết quả codec/media trực tiếp không thay thế bài kiểm thử AirPlay thực từ từng thiết bị nguồn.

## Nguồn kỹ thuật

- [Media3 release notes](https://developer.android.com/jetpack/androidx/releases/media3)
- [Media3 supported formats](https://developer.android.com/media/media3/exoplayer/supported-formats)
- [SurfaceView và TextureView](https://developer.android.com/media/media3/ui/surface)
- [AGP 8.10 compatibility](https://developer.android.com/build/releases/agp-8-10-0-release-notes)

Bằng chứng chi tiết được giữ trong thư mục QA cục bộ `.local/airplay-next/`; không đưa log thiết bị và dữ liệu phiên lên kho công khai.
