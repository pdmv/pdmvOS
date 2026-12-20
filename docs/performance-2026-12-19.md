# Tối ưu hiệu năng trên Sony BRAVIA — 19/12/2026

## Thiết bị và cách đo

- Sony BRAVIA 4K GB ATV3, Android 9, `armeabi-v7a`, cửa sổ 1920×1080; ADB `10.0.0.112:5555`.
- Bản gốc: APK `dist/pdmvOS-4.1.8.apk`, mã nguồn tag `v4.1.8`.
- Bản tối ưu: bản dựng release cục bộ trên nền 4.1.8, cùng chứng chỉ, cài đè giữ dữ liệu. Chưa phát hành phiên bản mới.
- FrameMetrics đo tổng thời gian pipeline và thời gian ghi lệnh vẽ; khoảng callback VSYNC đo nhịp cập nhật animation. Chúng không phải số đo thời điểm pixel xuất hiện trên màn hình.
- Đo lặp hai lượt bản gốc cho điều khiển nhanh và focus/drawer. Bài quét catalog sử dụng cùng instrumentation trên cả hai APK: 12 lần quét bắt buộc, xen kẽ phím trái/phải và chờ lần quét kết thúc.

## Thay đổi

1. Tách quét catalog thành bước đọc metadata/tài nguyên trên worker và bước áp dụng trạng thái trên UI. Gom các yêu cầu trùng nhau, giữ danh tính tile, ảnh đã chuẩn bị và thứ tự hiện tại; bỏ kết quả đã lỗi thời khi có sự kiện package mới.
2. Đọc trạng thái Wi-Fi định kỳ và danh sách phiên cài đặt trên worker. Kết quả được áp dụng trên UI, có kiểm tra vòng đời và phiên yêu cầu; thao tác Wi-Fi trực tiếp vẫn ưu tiên trạng thái mới nhất.
3. Giữ việc vẽ Drawable của hãng trên UI để tương thích Sony. Đưa xử lý mask, khử răng cưa góc và chuẩn bị texture sang worker; dùng lại bộ đệm và thả bộ đệm sau khi xong hoặc thiếu RAM. Mỗi lần chỉ có một ảnh đang xử lý, không xếp hàng toàn bộ bitmap.
4. Khi ảnh của một tile sẵn sàng, chỉ cập nhật node đó thay vì làm bẩn lớp hình nền/glass toàn màn hình.
5. Ghi nhớ kết quả biến đổi riêng từng node khi toàn bộ đầu vào giống nhau; bỏ qua JNI cho các phép biến dạng có vận tốc bằng không và phép nội suy đã về đích. Không đổi công thức hay thông số chuyển động.
6. Thả quyền sở hữu texture khi dispose thay vì recycle ảnh mà display list của HWUI còn có thể tham chiếu. Giữ các giới hạn cache và cơ chế thu hồi khi thiếu RAM hiện có.

Worker dùng ưu tiên nền, tối đa một tác vụ đồng thời, tự hết hạn khi không hoạt động và dừng khi Activity bị hủy.

## Kết quả đã đo

| Bài đo | APK gốc | Bản tối ưu |
| --- | ---: | ---: |
| Chặn UI do quét catalog, p50 | 60,39 ms | 0,27–0,31 ms |
| Chặn UI do quét catalog, p95 | 65,16 ms | 0,70–0,71 ms |
| Tổng thời gian frame khi quét + điều hướng, p95 | 67,69 ms | 25,11–25,25 ms |
| Khoảng VSYNC >25 ms trong bài quét | 26/121 | 6/124 và 6/128 |
| Bitmap hình nền | 24.595.200 byte | 24.595.200 byte |
| Bitmap tile đã chuẩn bị | 11.119.104 byte | 11.119.104 byte |
| Drawable nguồn còn giữ sau chuẩn bị | 0 | 0 |

Thời gian chặn UI ở p95 giảm khoảng 98,9% trong bài quét catalog; hai lượt bản cuối cho kết quả tương đương. Đây là thời gian gọi trên UI; việc quét thực tế tiếp tục chạy trên worker, không phải toàn bộ truy vấn đã hoàn thành trong 0,70 ms.

Focus thông thường có tổng thời gian frame p95 24,29–24,49 ms ở hai lượt gốc và 24,21 ms ở lượt tối ưu. Drawer có nhịp VSYNC p95 16,81–16,83 ms ở bản gốc và 16,85 ms ở bản tối ưu. Chưa thấy cải thiện rõ ràng cho mọi chuyển động thông thường; không suy rộng kết quả bài quét thành mức tăng FPS chung. Số đo thử nghiệm trung gian không được dùng làm kết quả bản cuối.

Do trung vị của chuỗi phím nhanh có dao động giữa các lượt, đã kiểm tra A/B bổ sung với **cả hai APK được biên dịch ART cùng chế độ `speed`** trước khi chạy đúng mode `rapid-sequence`, 24 vòng/816 sự kiện:

| Chuỗi phím nhanh, cùng ART speed | APK gốc | Bản tối ưu |
| --- | ---: | ---: |
| Tổng thời gian frame, p50 | 40,10 ms | 39,97 ms |
| Tổng thời gian frame, p95 | 43,26 ms | 42,73 ms |
| Khoảng VSYNC >25 ms | 46/1.514 | 47/1.545 |
| Khoảng VSYNC, p95 | 16,99 ms | 17,07 ms |

Kết quả A/B này tương đương về nhịp chuyển động. Lệnh ART chỉ áp dụng cho `dev.pdmv.os`: `adb -s 10.0.0.112:5555 shell cmd package compile -m speed -f dev.pdmv.os`. TV được để lại với bản tối ưu đã biên dịch theo chế độ này. Các lượt đo nhanh khác và báo cáo đầy đủ được giữ trong thư mục bằng chứng để không che khuất biến động.

## Giữ nguyên giao diện

- Năm cặp ảnh 1920×1080 đã đối chiếu pixel: Home, pill, pill kéo giãn, menu và menu kéo giãn. **0 pixel khác nhau ở cả năm cặp**.
- Ba mẫu texture có alpha khác nhau: **146.304 pixel/mẫu giống hoàn toàn** giữa pipeline mask cũ và worker mới.
- Kiểm tra Java so sánh kết quả cache pose với lời gọi Rust trực tiếp trên nhiều đầu vào và tất cả nhóm cờ trạng thái; kết quả giống bit.

## Thư viện

Đối chiếu trực tiếp registry crates.io ngày 19/12/2026 và cập nhật các bản vá trong lockfile:

| Thư viện | Trước | Sau |
| --- | --- | --- |
| bytes | 1.12.1 | 1.12.2 |
| tokio | 1.54.1 | 1.54.2 |
| tracing | 0.1.44 | 0.1.45 |
| tracing-attributes, phụ thuộc gián tiếp | 0.1.31 | 0.1.32 |

Nguồn: [bytes](https://crates.io/crates/bytes), [Tokio](https://github.com/tokio-rs/tokio/releases), [tracing](https://crates.io/crates/tracing).

`shairplay` 0.13.0 vẫn là bản stable được registry trả về; giữ bản vendored cùng sửa đổi riêng hiện có. Java dùng Android framework, không có dependency UI bên ngoài cần nâng cấp.

Giữ AGP 8.7.3/Gradle 8.9, SDK 35, JDK 17 và NDK 27 trong đợt này. Đây là bộ công cụ [tương thích được Android công bố](https://developer.android.com/build/releases/agp-8-7-0-release-notes); nâng major build tools cần một đợt kiểm tra riêng, không trực tiếp chứng minh cải thiện runtime.

[FFmpeg 7.1.6](https://ffmpeg.org/download.html) đã có; đợt này giữ bộ AAC-ELD 7.1.5. Chưa có nguồn phát AirPlay thực tế trong phiên để xác nhận thay đổi bộ giải mã. Không coi việc kiểm tra menu AirPlay là kiểm thử phát âm thanh/video.

## Bằng chứng và phạm vi

- Các mode thiết bị đã đạt: `artwork-worker`, `maintenance-performance`, `launcher-performance`, `visual-compare`, `interaction-soak`, `package-lifecycle`, `static-scene`, `navigation-launcher`, `final-ui`, `startup-motion`.
- `interaction-soak`: 1.020 sự kiện nhấn/nhả trong hai nhóm trước/sau mở ứng dụng; về đúng tile sau Play Store/Play Games; bốn ca hủy mở bằng Back/Home ở 20/60 ms; dừng frame khi ở nền; cache hoạt động an toàn sau tín hiệu `onTrimMemory` và phục hồi khi RAM đủ.
- `package-lifecycle`: cài và cập nhật APK fixture thực trên TV, đối chiếu tiến trình hệ thống, hủy phiên cài, gỡ ở Dock/App List và thu dọn placeholder. Fixture được gỡ sau bài thử; cấu hình được phục hồi.
- `static-scene`: đổi focus giữ nguyên parent của tile và không vẽ lại hình nền/glass. `final-ui` kiểm tra thêm toast, dialog, glass, quán tính và vòng sắp xếp. `startup-motion` kiểm tra khởi động và âm thanh.
- So sánh bản lưu cấu hình gốc với bản sau các lượt thử: `dock`, `grid_order`, `airplay_mode` giữ nguyên.
- Log kiểm tra host: `.local/performance-418/validate.log`; gồm 30 kiểm tra Rust, các nhóm Java về hình học/chuyển động/pixel và kiểm tra công cụ Python/shell.
- Báo cáo thiết bị, ảnh và APK kiểm thử: `.local/performance-418/`.
- Bộ so sánh ảnh: `.local/performance-418/visual-diff.json`.
- Danh mục phiên bản thư viện: `.local/performance-418/dependencies.json`.
- Dấu vân tay APK và mã nguồn: `.local/performance-418/build-info.json`.
- Bàn giao: `.local/performance-418/delivery.json`. SHA-256 của APK đang cài đã đối chiếu trùng bản kiểm thử; Activity trước màn hình là `dev.pdmv.os/.MainActivity`. Đã lưu 22 thư mục QA của phiên này về máy và dọn riêng chúng khỏi TV; không dọn các báo cáo cũ.

Mã nguồn được để ở trạng thái thay đổi cục bộ, chưa commit/push hoặc phát hành. APK kiểm thử được giữ ở `.local/performance-418/final/pdmvOS.apk`; APK phát hành gốc trong `dist/` không bị ghi đè.

Các bitmap cần cho hình ảnh và hiệu ứng giữ nguyên chất lượng/kích thước nên không có mức giảm RAM bitmap trong bài đo này. Khởi tạo catalog lần đầu và raster Drawable của hãng vẫn có phần chạy trên UI; tối ưu lần này xử lý các lần refresh định kỳ/sau chuyển ứng dụng và phần xử lý pixel tiếp theo. Chưa đo độ trễ điều khiển đến pixel bằng camera, chưa thử nhiều ngày, reboot/ngủ/đánh thức hay phát AirPlay thực tế.
