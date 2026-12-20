# Tối ưu sâu animation và độ chi tiết — Sony BRAVIA, 19/12/2026

## Phạm vi

Giữ thiết kế, bố cục, kích thước chữ, màu sắc và mô hình spring hiện có. Bản dựng cục bộ vẫn là **4.1.8 / 40108**, nối tiếp đợt tối ưu trong `performance-2026-12-19.md`; chưa commit, push hoặc phát hành. APK `dist/` được giữ nguyên.

Thiết bị thực: **Sony BRAVIA 4K GB ATV3**, Android 9, armeabi-v7a, ADB `10.0.0.112:5555`. Cửa sổ ứng dụng thực tế là **1920×1080**; nguồn ảnh chi tiết hơn không đổi độ phân giải compositor của TV thành 4K.

## Thay đổi

- Tách hình nền và Dock/glass thành hai node. Hình nền đã là texture nên bỏ lớp hardware cache toàn màn hình dư thừa; chỉ cache vùng Dock. Chuyển động chạm biên Dock làm bẩn node Dock thay vì vẽ lại hình nền. Giữ đúng frame cuối trước khi bật cache.
- Raster chữ nhãn ứng dụng, menu, toast và hộp thoại ở **2× mỗi chiều**, sau đó vẽ về nguyên kích thước logic. Chữ một màu dùng mask ALPHA_8; chữ có hậu tố khác màu vẫn dùng ARGB. Cắt riêng vùng trong suốt dư ở bên phải/dưới, giữ nguyên gốc tọa độ và baseline. Ngân sách cache chữ **2 MiB**, menu **4 MiB** như cũ; màu chữ gắn với tuổi thọ bitmap, không mất khi cache loại bỏ một menu đang hiển thị.
- Raster sẵn 7 biểu tượng Solar ở 128×128 trên worker; dùng lại texture và bộ lọc màu. Giữ độ trong suốt của hiệu ứng cũ, tránh raster vector lặp lại khi đổi kích thước.
- Chỉ chuẩn bị trước một texture chuyển ứng dụng cho ô đang chọn sau khi tương tác dừng. Nguồn được raster ở 1008×568, texture có viền 1016×576; công thức crop tự điều chỉnh theo độ phân giải để giữ nguyên hình học. Giữ nguyên nguồn artwork/fallback của tile; chất lượng cuối vẫn phụ thuộc ảnh nguồn của ứng dụng.
- Chuẩn bị preview có debounce, chỉ một tác vụ đồng thời, kiểm tra thế hệ và vòng đời, yêu cầu RAM khả dụng vượt ngưỡng hệ thống ít nhất 64 MiB. Thu hồi khi thiếu RAM; luôn có đường về texture thông thường. Không thay nguồn giữa animation đang chạy. Mask/flatten trên worker; chỉ upload kết quả còn hợp lệ, dùng mipmap cho preview thu nhỏ.
- Chuẩn bị launch Intent cùng catalog ngoài UI, clone khi mở; vẫn tra lại hệ thống khi component đã cũ. Gọi `overridePendingTransition(0,0)` ngay sau lần mở thực tế để tránh ghép thêm chuyển cảnh hệ thống ngoài morph hiện có. Điểm gọi theo [tài liệu Android Activity](https://developer.android.com/reference/android/app/Activity#overridePendingTransition(int,int)). Không đổi cấu hình animation toàn hệ thống.
- Prewarm từng nhãn menu thông dụng theo frame khi rảnh; dừng lúc tương tác hoặc ở nền.

## Đo hiệu năng

Baseline là APK tối ưu đợt trước, SHA-256 `94299a998f38cacb8e603ddd1eb77479df17e1f738930666b92e7ba9f90a379b`. Cả hai APK cùng chứng chỉ, cài đè giữ dữ liệu và biên dịch ART `speed`. Dùng cùng instrumentation. Không so số đo với APK phát hành gốc của đợt đầu.

Bài giữ phím nhanh: 16 lượt chạm biên, mỗi lượt 6 repeat cách nhau 33 ms theo deadline tuyệt đối; đo riêng Dock và thanh trên, 112 key-down mỗi vùng. Hook Window.Callback đo từ timestamp sự kiện đến lúc ứng dụng nhận phím; không chèn lời gọi đồng bộ UI trước từng phím. Đây không phải độ trễ từ remote vật lý đến pixel.

| Bài giữ phím, cùng trạng thái pipeline chậm | Baseline | Bản cuối |
| --- | ---: | ---: |
| Dock: thời gian frame p95 | 42,23 ms | 41,09 ms |
| Dock: ghi lệnh vẽ p95 | 1,07 ms | 0,92 ms |
| Dock: hàng đợi phím p95 | 43 ms | 35 ms |
| Thanh trên: thời gian frame p95 | 42,29 ms | 42,30 ms |
| Thanh trên: hàng đợi phím p95 | 58 ms | 45 ms |
| Khoảng trình bày >25 ms, cả hai vùng | 8/827 | 3/827 |
| Khoảng trình bày p95 | 17,22 ms | 17,12 ms |
| Timestamp submit/desired → present p95 | 38,66 ms | 39,35 ms |

Các số trên là một cặp đo, không phải cam kết mức tăng cho mọi thao tác. Một lượt khác của **chính APK cuối** đạt Dock/header p95 10,78/9,47 ms, nhận phím p95 6/6 ms, 0/835 khoảng trình bày >25 ms. Vì hàng đợi buffer/VSYNC trên TV chuyển trạng thái giữa các lượt, không lấy riêng lượt tốt này để tuyên bố tăng FPS nhiều lần. Render pipeline Android có thể báo khoảng 40 ms tổng thời gian trong khi frame vẫn được trình bày gần 60 Hz.

Bài `rapid-sequence` không đồng bộ UI trước phím: bản cuối đạt 12 vòng, 408 sự kiện nhấn/nhả, không kẹt phím và dừng animation sau khi thả; hàng đợi phím p95 156 ms trong chuỗi trộn drawer/menu/giữ OK này. **Vẫn còn độ trễ khi dồn thao tác phức tạp**. Baseline cùng bài thất bại ở kiểm tra menu giữ OK nên không dùng làm cặp so sánh thời gian. Lỗi và toàn bộ số đo được giữ lại; không loại khỏi hồ sơ để làm đẹp kết quả.

Các bài mở/về Play Store và Play Games trước thay đổi mask chữ chưa chứng minh giảm tổng thời gian về Home: thời gian đợi Android cho cửa sổ vào và các ứng dụng bên ngoài vẫn chi phối. Việc cache Intent và sửa điểm gọi transition giảm công việc dư và giữ chuyển cảnh nhất quán; không tuyên bố mọi ứng dụng mở/về nhanh hơn.

## Tài nguyên và chất lượng

- Vùng hardware cache tĩnh: từ 1920×1080 xuống 1880×311. Dung lượng RGBA theo bounds từ **8.294.400 xuống 2.338.720 byte**, giảm **71,8%**. Đây là kích thước logic của lớp cache, không phải tổng RAM/GPU của cả tiến trình; allocator có padding và cache riêng.
- Thêm cache icon 458.752 byte và tối đa một preview chi tiết 2.340.864 byte, chưa tính mipmap/GPU và vùng tạm khi tạo. Đổi lại phần chữ dùng alpha một byte/pixel thay vì bốn, tránh tăng gấp bốn dung lượng khi tăng mẫu 2× mỗi chiều.
- Không tăng độ phân giải toàn bộ wallpaper/blur hoặc tạo preview cho mọi ứng dụng cùng lúc. Giữ giới hạn bộ nhớ và đường fallback cho TV ít RAM.
- Snapshot `resource-footprint` cuối ghi nhận menu 12 entry dùng **544.912 byte**, native heap 71.864.360 byte, tổng PSS **112.264 KiB**, GPU cache **48.188.896 byte**. Snapshot baseline có PSS 92.165 KiB và GPU cache 50.731.928 byte. Cache/GC/bitmap chưa upload khác nhau giữa các snapshot; **không có bằng chứng tổng RAM tiến trình giảm**. Bản cuối ưu tiên thêm chi tiết có giới hạn, giảm riêng lớp render dư và giữ ngân sách cache; cần phân biệt điều này với giảm RAM tổng.
- Kiểm tra pixel xác nhận cắt trong suốt không mất dấu tiếng Việt hay chữ dài; kiểm tra geometry Rust/Java xác nhận crop 2× giữ nguyên hình học morph. Endpoint morph trở về đúng tile gốc.
- Ảnh kiểm tra toàn màn hình nằm trong bằng chứng. Mẫu chữ/AA và làm tròn compositing thay đổi có chủ đích; không coi đây là so sánh 0 pixel khác nhau như đợt trước.

## Kiểm thử và bằng chứng

Bằng chứng cục bộ: `.local/performance-deep/`; APK cuối: `.local/performance-deep/final/pdmvOS.apk`. Thư mục này được Git bỏ qua.

- `validation-final.txt`: 30 kiểm tra Rust; các nhóm Java về pixel, hình học, chuyển động, crop đa độ phân giải; kiểm tra Python/shell và ràng buộc triển khai.
- `raw-baseline-edge/`, `raw-final-edge/`, `alpha-raw-edge/`: report, FrameMetrics, hàng đợi phím và timestamp SurfaceFlinger. Chỉ ghép timestamp cùng cửa sổ đang đo; loại khoảng nhàn rỗi chủ động.
- `raw-baseline-rapid/`, `raw-final-rapid/`: cả lỗi baseline và stress test bản cuối.
- `gates/`, `final-checks/`: các vòng hồi quy trung gian, gồm cài/cập nhật/hủy/gỡ fixture thực, 1.020 sự kiện tương tác, điểm cuối Dock, nguồn artwork và hủy mở ở 20/60 ms. Lỗi test endpoint cũ đọc node wallpaper thay vì Dock được giữ lại, đã sửa bộ đo và chạy lại đạt.
- `verified-final/`: **11/11 mode PASS trên APK cuối**: `detail-quality`, `static-scene`, `recorded-backdrop`, `interaction-caches`, `morph-endpoint`, `rim-regression`, `final-ui`, `interaction-soak`, `return-motion`, `resource-footprint`, `visual-compare`. Soak có 408 sự kiện trước/sau chuyển ứng dụng, bốn ca hủy mở ở 20/60 ms, kiểm tra dừng khi ở nền và fallback sau thiếu RAM. Kiểm tra riêng mở/về Play Store, Play Games, YouTube, Apple TV; component Intent giả đã cũ phục hồi bằng tra cứu hệ thống thực tế.
- `visual-diff-final.json`: năm cặp ảnh cùng trạng thái; sai khác trung bình mỗi kênh 0,026–0,053/255, tập trung vào AA/texture và làm tròn compositing. Đã xem ảnh Home, App List và menu; các kiểm tra hình học/điểm nối/menu/toast/dialog đều đạt.

Lượt cuối mở → Activity nhường màn hình mất 407/355/376/369 ms (Play Store/Games/YouTube/Apple TV); Home → bắt đầu morph lần lượt 1.053/169/624/611 ms. Đây là số đo cả đường chuyển ứng dụng, có thời gian hệ thống/ứng dụng ngoài launcher; thời gian Home → ổn định tương ứng 1.673/773/1.230/1.215 ms. Vẫn có frame chậm, đặc biệt trong chuyển cửa sổ YouTube và lần mở Play Store đầu; PASS ở đây xác nhận hành vi/điểm cuối và an toàn, không phải mọi frame đều dưới 16,67 ms.

Các bản vá thư viện đã cập nhật và kiểm tra ở đợt trước được giữ nguyên; đợt này không thêm dependency UI. Chưa kiểm thử phát AirPlay thực tế, nhiều ngày, reboot/ngủ/đánh thức, hoặc độ trễ remote đến pixel bằng camera.

## Bàn giao

- APK cuối và APK cài trên Sony có cùng SHA-256: `9dfaa491b48c50b0b24fb9de5a4f67df519001db04c93ef7d08a69320566202c`.
- Đã áp dụng ART `speed` riêng cho `dev.pdmv.os`, đưa Home về trước màn hình và kiểm tra tiến trình hiện tại không có `FATAL EXCEPTION`, `render.failed`, `startup.failed`. Chi tiết: `.local/performance-deep/delivery.json`, `delivery-logcat.txt`, `source-sha256.json`.
- Sao lưu **55 thư mục QA `deep-*`** về `.local/performance-deep/device-evidence/`, đối chiếu SHA-256 từng file trước khi xóa đúng thư mục đó trên TV. Không xóa QA cũ; đã dọn hai APK fixture tạm của phiên này.
- Cấu hình `dock`, `grid_order`, `airplay_mode` trước/sau thử giống nhau; bằng chứng `preferences-check.json`.
- Chưa commit/push/phát hành; APK phát hành trong `dist/` giữ nguyên. Bản đang chạy vẫn mang số 4.1.8 để tránh tạo release ngoài yêu cầu.
