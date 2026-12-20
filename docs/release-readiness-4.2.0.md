# Hồ sơ ứng viên pdmvOS 4.2.0

**Ứng viên cục bộ đã dựng và kiểm thử; chưa commit/tag/push/công bố.** Giao diện được giữ nguyên. Đầu ra trong `dist/candidates/v4.2.0/`.

## Thay đổi chốt trong đợt chuẩn bị

- Hết 23 lỗi Android Lint release: xử lý rõ quyền Wi-Fi bị thu hồi, khai báo opt-in Media3 và đồng bộ classpath Exif. Còn 9 cảnh báo, không dùng lint baseline để bỏ qua lỗi.
- Dùng ID tài nguyên đã biên dịch cho Solar và âm thanh, bỏ tra cứu tên khi khởi động. Bỏ tạo chuỗi trạng thái header mỗi frame.
- Cache độ mới catalog 30 giây khi trở về Home liên tiếp; sự kiện package luôn vượt qua cache, lỗi scan được phép thử lại. Bài thử xác nhận bỏ 20 yêu cầu lặp mà không bỏ sự kiện hoặc đối chiếu định kỳ.
- Giải phóng Surface/Wi-Fi lock/ảnh toast khi Activity bị hủy; chặn callback cài đặt và quan sát âm thanh sau khi đóng. Bỏ lò xo/hằng số AirPlay co/phóng đã không còn dùng.
- Khai báo Wi-Fi/GPS/location là phần cứng tùy chọn để không loại TV chỉ có Ethernet. Quyền và giới hạn API vẫn tuân theo hệ điều hành.
- Kiểm tra APK dùng đúng Build Tools 35 từ cấu hình chung, nhận cả hai định dạng badging minSdk và xác nhận page alignment 16 KB cho ARM64/x86_64.
- Tạo ứng viên từ trạng thái mã hiện tại, có hash từng file và đánh dấu unpublished; không tự commit hoặc xuất bản. Nguồn có crate/Maven/FFmpeg đã khóa để dựng offline.

## Kiểm thử đạt

| Nhóm | Kết quả |
| --- | --- |
| Validate: Rust (39 bài), Java, Python và script | PASS |
| Android Lint release | 0 lỗi / 9 cảnh báo |
| APK release: version 4.2.0 / 40200, minSdk 26, targetSdk 35, đúng pin chữ ký, đủ 3 ABI | PASS |
| ELF64 ARM64/x86_64, LOAD alignment 16 KB | PASS; chưa boot trên thiết bị page 16 KB thật |
| Catalog: bỏ scan lặp, force theo package event, đối chiếu định kỳ | PASS |
| Điều hướng nhanh, mở/về Play Store/Play Games, hủy mở, thiếu RAM và phục hồi ảnh | PASS trên Sony |
| Icon/khử răng cưa, menu, nền kính, toast/dialog và chuyển động | PASS trên Sony |
| EXIF lật ngang / xoay 90 độ bằng fixture riêng, không đổi ảnh nền người dùng | PASS |
| AirPlaySurface: 4K60, toast lấy từ video và luôn toàn màn hình | PASS |
| Nguồn snapshot: đối chiếu mọi file, Cargo offline và dựng APK debug offline đủ 3 ABI từ thư mục tạm sạch | PASS; dùng khóa debug tạm riêng |

### Hiệu năng được ghi nhận

Các lượt stress điều hướng vẫn có nhịp callback VSYNC p95 khoảng 16.7–16.8 ms. FrameMetrics TOTAL_DURATION dao động giữa lượt: baseline Dock/header p95 11.43/40.92 ms; ứng viên sau ART speed 24.84/43.63 ms. Lượt trước ART có phân bố khác. Không có cơ sở từ các mẫu này để tuyên bố tăng FPS hoặc giảm độ trễ đầu-cuối theo phần trăm. Một số tổng thời gian frame vẫn trên 16.67 ms; cần chạy dài và đo trình bày thực nếu dùng làm cổng hiệu năng chặt hơn.

Cải thiện đã xác minh riêng là loại quét catalog thừa và giảm công việc nền/khởi tạo; không đổi chất lượng hoặc rút ngắn hiệu ứng để làm đẹp số đo. Kết quả raw/log riêng được giữ cục bộ trong `.local/release-prep/`, không đóng vào gói công khai.

## Giới hạn còn lại

- Phần cứng mới nhất chỉ nghiệm thu trực tiếp Sony Android 9. ARM64/x86_64 đã dựng và kiểm tra ELF; chưa thay thế kiểm thử nhiều hãng/firmware hay hot-plug HDMI vật lý.
- Safari AirPlay video trực tiếp trên Mac vẫn lỗi tạo phiên. Phản chiếu Mac/YouTube và cảm nhận A/V đã nghiệm thu ở đợt trước; không gọi đây là hỗ trợ đầy đủ AirPlay.
- Audio log còn underrun khi chuyển trạng thái. Chưa có phép đo A/V/độ trễ bằng đồng hồ chung, soak nhiều giờ, iOS, HDR/Atmos/multiroom hoặc nội dung bảo vệ đầy đủ.
- 9 cảnh báo Lint còn lại gồm khả kiến package Android 11+, orientation TV, đường vector đã raster/cache, resource Wi-Fi dự phòng, kiểm tra dung lượng bảo thủ, icon/ảnh banner và chuỗi màn hình phục hồi. Không thay hình dáng đã duyệt chỉ để bỏ cảnh báo hình thức.

## Gói bàn giao

- `pdmvOS-4.2.0.apk`, checksum và metadata chữ ký/ABI.
- `pdmvOS-4.2.0-operating-kit.zip` cùng checksum.
- `pdmvOS-4.2.0-source.tar.gz` cùng checksum, `SOURCE-STATE.json` trong gói nguồn.
- `CANDIDATE.json`, `QA-RESULTS.json`, `ARTIFACTS.json` cho nguồn gốc và đối chiếu đầu ra.

Theo [quy trình phát hành](releasing.md), lần công bố chính thức vẫn cần commit/tag tương ứng từ checkout sạch và giữ rõ [phạm vi tương thích](testing.md). Bản 4.1.8 trong dist được giữ nguyên.
