# Kiểm tra và sửa chất lượng icon — Sony BRAVIA, 19/12/2026

## Kết quả

Đã sửa lấy mẫu icon hệ thống và ưu tiên ảnh gốc tốt hơn từ ứng dụng. Giữ nguyên vector, hình dáng, màu, kích thước, vị trí và vật liệu kính.

- Thiết bị: Sony BRAVIA 4K GB ATV3, Android 9, ARMv7, ADB `10.0.0.112:5555`.
- Khung hình ứng dụng thực tế: 1920×1080; kết quả này không phải phép đo render ở 3840×2160.
- Bản cài cục bộ: 4.1.8 / 40108. APK: [pdmvOS.apk](../.local/icon-quality/final/pdmvOS.apk).
- SHA-256: `d3c745147b78c1f1c8fab857f903be15d38aaae827fb61d961316a4cd513ee3b`.

## Phạm vi đã rà soát

| Nhóm | Kiểm tra / xử lý |
| --- | --- |
| Settings, Input, Check, Info, Plus, Move, Apps | 7 vector; 6 cỡ / phép biến đổi mỗi icon, tổng 42 trường hợp |
| Wi-Fi | 4 mức tín hiệu × 3 tỉ lệ; đường vector có khử răng cưa |
| Spinner | Xác nhận paint khử răng cưa, giữ đường vector và gradient quay |
| 19 ứng dụng trên TV | Kiểm tra nguồn banner/logo đang chọn và tài nguyên độ phân giải cao nhất có sẵn |
| Icon và banner pdmvOS | PNG nguồn lần lượt 512×512 và 640×360 |
| Các PNG/SVG Solar trong assets | Không nằm trên đường vẽ icon hiện tại; UI dùng vector XML và Wi-Fi vẽ bằng Path |

## Nguyên nhân và thay đổi

Ảnh icon 128 px trước đây bị thu trực tiếp xuống khoảng 28–34 px. Bilinear không tích phân toàn bộ diện tích pixel khi thu nhỏ; ở vị trí lẻ trong animation, nó bỏ qua nhiều mẫu nguồn và tạo răng cưa. Chỉ tăng kích thước bitmap không giải quyết được lỗi này.

`IconRasterizer` dựng vector trên luồng nền, tích phân alpha theo diện tích pixel hiển thị rồi lưu texture RGBA 2×. Kernel lọc chồng lấn giữ chất lượng khi tọa độ dịch chuyển theo phân số pixel. `drawSolar` chọn mức cache theo kích thước và ma trận Canvas, bao gồm focus 1,12× và quá trình chuẩn bị tile 2×. Không raster vector hoặc cấp bitmap trong từng frame.

Các cỡ đang hiển thị được công bố trước; cỡ phục vụ animation và ảnh dự phòng được bổ sung sau trên cùng luồng nền. Lọc diện tích dùng bảng tổng tích lũy ngay trên buffer nguồn, giữ nguyên kết quả làm tròn và giảm số phép đọc mẫu. Mỗi đợt công bố thay SparseArray bằng bản mới và làm mới header rõ ràng. Đo trên Sony: các cỡ ưu tiên sẵn sàng sau 537 ms, toàn bộ cache sau 3705 ms; không chặn UI đợi cache đầy đủ. Phép đo trước tối ưu bộ lọc là 946 / 4405 ms, với cùng dữ liệu sai số cạnh trong toàn bộ 42 ca.

Cache gồm **2,894,416 byte (2.76 MiB)**, đã bao gồm các ảnh dự phòng 128 px, giới hạn kiểm thử dưới 3 MiB. Giữ công thức alpha và tint trước đây, được kiểm tra bằng pixel với nhiều màu và mức alpha.

`TileRepository` tìm tài nguyên raster tốt hơn qua cấu hình density 640, giải mã `inScaled=false`, chỉ thay nguồn nếu số pixel thật tăng. Chặn ảnh quá lớn bằng `inSampleSize`, tối đa 1536 px mỗi chiều. Vector và drawable của nhà cung cấp tiếp tục dùng đường tương thích cũ.

- FPT Play: 320×180 → **640×360**.
- Netflix: 320×180 → **480×270**.
- Nguồn của các ứng dụng khác đã giữ đúng mức tốt nhất tìm được. Nhiều banner chỉ có 320×180; khi phóng lớn, độ chi tiết vẫn bị giới hạn bởi ảnh do ứng dụng cung cấp.

## Đo chất lượng

Đối chiếu alpha với tham chiếu vector dựng 8× rồi lấy trung bình diện tích, trên cùng Sony và cùng 42 trường hợp. Ca 32,48 px của bản cuối dùng ma trận Canvas 1,12× trên icon 29 px để kiểm tra chọn mức cache trong animation.

| Chỉ số | Trước | Sau |
| --- | ---: | ---: |
| Trung bình sai số alpha trên vùng có nét, thang 0–255 | 21.684 | 1.713 |
| Giảm sai số | — | 92.1% |

Đây là chỉ số sai số cạnh, không phải phần trăm tăng độ phân giải hay FPS. Wi-Fi vẽ trực tiếp có sai số trung bình cao nhất 8,91/255 trong 12 trường hợp, không có bước thu bitmap 128 px gây lỗi như nhóm Solar.

- [Báo cáo trước sửa](../.local/icon-quality/baseline/report.json).
- [Báo cáo bản cuối](../.local/icon-quality/ready/report.json).
- [Ảnh đối chiếu nét icon với tham chiếu 8×](../.local/icon-quality/ready/icon-quality-ready/solar-audit.png).
- [Ảnh header thực tế trên Sony](../.local/icon-quality/ready/icon-quality-ready/icon-header-focus.png).

## Kiểm thử hồi quy

- `tools/validate.sh`: PASS (Rust, Java, kiểm tra lệnh/script và bootstrap).
- `icon-audit`: PASS, 42 ca Solar, 12 ca Wi-Fi, tint/alpha và ngân sách cache.
- `icon-startup`: PASS, trong animation hiện Home (mẫu đo reveal 0,533), icon Settings/Input đã có trong cache; thời gian chuẩn bị ưu tiên ở lượt khởi động này là 604 ms. [Báo cáo khởi động](../.local/icon-quality/startup/report.json), [ảnh lúc bắt đầu hiện](../.local/icon-quality/startup/icon-quality-startup/icon-first-visible.png).
- `detail-quality`: PASS, nguồn chuyển cảnh chi tiết, chữ 2× và ảnh dự phòng.
- `interaction-soak`: PASS, 204 + 204 sự kiện; mở/về Play Store và Play Games; hủy mở bằng Back/Home ở 20/60 ms; giảm cache khi thiếu RAM.
- `final-ui`: PASS, dock/menu/dialog/toast, lớp phủ, viền, dither và đảo chiều animation.
- `artwork-worker`: PASS, 3 mẫu alpha cho kết quả pixel giống ảnh tham chiếu.
- `morph-endpoint`: PASS, khung hình đầu chuyển cảnh khớp tile gốc.
- `git diff --check`: PASS.

Bài `artwork-worker` cũ gọi trực tiếp instance dùng chung của worker từ luồng instrumentation, có thể đua với bước xóa scratch buffer của tác vụ nền. Bộ kiểm thử đã chuyển sang instance riêng, giữ nguyên phép so sánh pixel. Không sửa thuật toán mask sản phẩm.

Phép soak chạy trên bản có cùng đường vẽ và nguồn artwork. Sau đó bỏ mức cache dư, chuyển công bố cache thành hai giai đoạn và tối ưu lọc diện tích bằng bảng tổng. Bản cuối được đo lại icon, toàn UI và detail; worker ảnh và điểm đầu morph đã đạt trước các thay đổi chỉ liên quan chuẩn bị cache icon.

Đã xác minh hash của `GlassMaterial`, `NativeSurfaceView`, `PixelBlur` và các phần blur/motion/JNI Rust giống bản trước lượt sửa icon. Không đổi độ đục, màu nền, chống phân tầng hoặc hình học giao diện. Không commit, push hay thay APK phát hành trong `dist/`.

Bằng chứng cục bộ nằm trong `.local/icon-quality/`. Kết quả xác nhận gói cài, trạng thái Home và log lỗi được lưu tại [delivery.json](../.local/icon-quality/delivery.json).
