# Chống phân tầng màu cho toàn bộ nền kính — Sony BRAVIA

## Phạm vi và thay đổi

Áp dụng cho Dock, đồng hồ, nền cụm nút/nút focus, toast; tiếp tục áp dụng cho menu và hộp thoại. Giữ nguyên hình học, bố cục, font/icon, mô hình chuyển động và **các hệ số pha màu/độ đục** hiện tại. `recipe-check.json` đối chiếu bộ lọc RGB, palette glaze/smoke, độ phủ nền, độ phản sáng và viền trước/sau; tất cả khớp.

Xử lý hai phần của pipeline:

1. **Blur giữ độ chính xác Q8 qua cả sáu lượt ngang/dọc**, thay vì cắt xuống 8 bit sau mỗi lượt. Chỉ làm tròn về kênh 8 bit ở đầu ra. Giữ nguyên kernel ba box pass, bán kính, độ phân giải và miền màu encoded RGB của pipeline cũ; không đổi sang gamma/không gian màu khác. Màu phẳng giữ nguyên bit; các giá trị trung gian trước đây bị làm tròn tối có thể sáng lại vài mức RGB — đây là sửa sai số blur, không phải tăng glaze hay đổi tint.
2. **Dither tĩnh ở đầu ra của mọi nền kính** bằng một shader 8×8 dùng chung. Neo theo tọa độ cảnh, bù scale/translation và offset header; không đổi mẫu theo thời gian. Chỉ phủ trong contour, trước chữ/icon. Các hàng menu/nút hộp thoại tiếp tục nhận nền đã dither từ panel, tránh phủ thêm cùng mẫu nhiều lần lên từng hàng.

Không ghi dither vào ảnh blur trung gian hoặc texture shortcut chuẩn bị trước. `beginCapture/endCapture` bao quanh capture bằng `try/finally`, có bộ đếm lồng nhau; ảnh thu nhỏ/Picture ghi lại không chứa grain bị lấy mẫu thưa. Sau khi blur/phóng lớn và pha các lớp vật liệu, nền hiển thị mới nhận dither ở kích thước pixel cuối.

## Giữ màu và độ đục

- Dock/header/toast vẫn dùng công thức phủ frost 87,3% ở Home và 90% ở App List; popup 97%.
- RGB matrix, glaze và viền giữ nguyên bản trước. Không tăng blur radius hoặc đổi wallpaper.
- Kiểm tra trên Sony cho cả 5 material kind: chênh lệch do dither tối đa 1 mức RGB ở kind 0/2/3/4, 2 mức ở kind 1; độ lệch màu trung bình lớn nhất lần lượt 0,234/0,547/0,234/0,234/0,234 trên thang 255. Đây là bài kiểm soát dither độc lập với thay đổi độ chính xác blur.
- Cùng một frame cho pixel lặp lại giống nhau; mẫu không trượt khi translate/stretch; không vẽ ra ngoài contour và không thay alpha của cảnh opaque.
- Màu phẳng qua native blur giữ nguyên chính xác. Dải xám chậm `80+x/16`, radius 5: kernel cũ có bias -0,9375 mức (mô phỏng đúng phép chia nguyên cũ trên host); kernel mới đo trực tiếp trên Sony có bias 0.

Không coi ảnh trước/sau là 0 pixel khác nhau: chống banding có chủ đích phân phối lại các mức RGB rất nhỏ, và blur mới sửa bias của phép làm tròn cũ. Giữ nguyên palette/opacity không đồng nghĩa giữ nguyên từng pixel đã bị lượng tử hóa.

## Đo trên ảnh xuất từ TV

So sánh các vùng nền trống trong ảnh Home cùng wallpaper, bằng `measure-surfaces.swift` (xác nhận thứ tự hàng ảnh từ vùng trời/cỏ):

| Vùng | Chuỗi pixel cùng màu dài nhất trước | Sau |
| --- | ---: | ---: |
| Đồng hồ | 13 px | 1 px |
| Dock, dải nền phía dưới | 4 px | 3 px |
| Khe nền cụm nút | 5 px | 2 px |
| Nền nút Cài đặt | 9 px | 1 px |
| Dải nền toast phía trên chữ | 3 px | 2 px |

Đây là chẩn đoán mức lượng tử hóa ở ROI, không phải điểm đánh giá cảm nhận toàn màn hình. ROI Dock/toast có cảnh nhiều chi tiết nên ban đầu đã ít pixel trùng nhau hơn vùng trời của header. Ảnh khác thời điểm/chuỗi toast có nội dung khác nhau; bài fixture riêng mới là đối chiếu kiểm soát để xác nhận không trượt mẫu, độ lệch màu và cắt theo contour.

Ảnh được đọc từ framebuffer 1920×1080 của ứng dụng trên **Sony BRAVIA 4K GB ATV3**, Android 9, armeabi-v7a, ADB `10.0.0.112:5555`. Không đổi framebuffer thành 4K/10 bit; không coi việc đo PNG là đo quang học tấm nền bằng camera.

## Hiệu năng và tài nguyên

Blur Q8 trên ARM32 dùng phép chia chính xác bằng reciprocal và một bước hiệu chỉnh, cùng triplet RGB `u16`. Đã kiểm tra phép chia với biên và dữ liệu ngẫu nhiên; so với tham chiếu double, 75 tổ hợp kích thước/radius sai khác tối đa 1 mức kênh sau làm tròn. Kiểm tra Rust bổ sung màu phẳng và bias dải chuyển màu. Tổng bộ kiểm tra host: **33 Rust tests** và các nhóm Java/Python/shell.

Cùng ART `speed`, 3 lượt warmup + 25 mẫu native trên Sony (không tính clone mảng):

| Vùng blur radius 5 | Kernel cũ p95 | Kernel Q8 cuối p95 |
| --- | ---: | ---: |
| 96×72 | 1,72 ms | 2,86 ms |
| 480×270 | 32,03 ms | 51,56 ms |

Q8 có chi phí cao hơn để giữ chất lượng: thêm khoảng 1,14 ms ở vùng nhỏ trong bài đo. Các vùng wallpaper lớn chuẩn bị trên worker; ảnh popup đầu tiên vẫn có phần capture/blur trên UI như trước. Không tuyên bố hiệu năng blur tăng so với kernel cũ. Bản thử dùng chia chậm trên ARM32 từng đạt 8,38/157,78 ms và đã bị loại; APK bàn giao dùng bản tối ưu nêu trên. `native-benchmark-identity.json` xác nhận mã native trong APK đo và APK bàn giao cùng SHA-256; lần sửa capture guard sau đó chỉ đổi Java.

Workspace chính dùng lại theo thread, tối đa 640×360×12 byte = **2.764.800 byte (~2,64 MiB)** trước khi chuyển sang vùng tạm cho yêu cầu lớn hơn. Kernel cũ giữ ~0,88 MiB ở cùng ngưỡng; không tuyên bố giảm tổng RAM. Shader 8×8 có sẵn được tái sử dụng cho mọi nền kính, không tạo texture/grain mới mỗi frame; không thêm dependency.

Thời gian FrameMetrics và hàng đợi input trên TV vẫn có nhiều trạng thái buffer/VSYNC như các lần đo trước; không suy từ một lượt 10 ms hay 40 ms thành mức tăng/giảm FPS chung. Báo cáo `baseline-edge/`, các bản thử và `delivery-edge/` giữ nguyên để đối chiếu.

## Bằng chứng và bàn giao

Bằng chứng nằm tại `.local/glass-all-banding/` (Git ignored):

- `validate-delivery.log`: kiểm tra host cuối.
- `recipe-check.json`: đối chiếu thông số màu/độ đục.
- `delivery-glass-banding/`: màu phẳng, bias native trên Sony, tất cả material, capture không chứa dither và ảnh Home/focus/toast.
- `surfaces-comparison.json`, `toast-comparison.json`, `blur-bias-comparison.json`: số đo và ROI.
- `delivery-*`: các bài hồi quy trên APK cuối.
- `prototype-q8/`, `prototype-reciprocal/`, `rc-packed/`: giữ bằng chứng các bản trung gian, không dùng làm APK bàn giao.
- `final/pdmvOS.apk`, `delivery.json`, `source-sha256.json`: APK, kiểm tra trên TV và danh mục nguồn cuối.

Một lượt `verified-startup-motion` trước đó thiếu APK fixture âm thanh ở `/data/local/tmp` nên thất bại ở bước chuẩn bị test; không phải lỗi render khởi động. Đã chuẩn bị lại fixture cho lượt kiểm tra cuối; giữ report ban đầu để truy vết. Fixture được gỡ khỏi TV sau bài thử.

Chưa commit/push/phát hành; APK phát hành gốc trong `dist/` được giữ nguyên. Phiên bản nội bộ vẫn 4.1.8/40108.

## Kết quả chốt

**9/9 nhóm trên APK bàn giao PASS**: `glass-banding`, `final-ui`, `recorded-backdrop`, `toast-worker`, `static-scene`, `interaction-soak`, `startup-motion`, `resource-footprint`, `edge-profile`. Cấu hình Dock, thứ tự App List và chế độ AirPlay trước/sau giữ nguyên (`preferences-check.json`). Fixture đã được gỡ; file tạm do lượt kiểm tra này tạo được dọn.

Lượt điều khiển nhanh cuối: Dock p95 11,61 ms (baseline 10,86 ms), header 40,94 ms (baseline 41,23 ms); số khoảng callback VSYNC >25 ms tương ứng 0 và 1 (baseline 0 và 2). Header vẫn có độ trễ hàng đợi hệ thống; không gọi đây là xử lý hết lag. Dither bổ sung làm tăng nhẹ phần việc vẽ, còn bộ đệm GPU/VSYNC vẫn có biến động giữa lượt.

Bài soak gồm 408 sự kiện nhấn/nhả trước/sau mở ứng dụng, hủy mở bằng Back/Home ở 20/60 ms, dừng khi ở nền và fallback/khôi phục sau tín hiệu trim. Kiểm tra khởi động đã chạy lại thành công với fixture được chuẩn bị đầy đủ.

Bàn giao: APK trên Sony trùng SHA-256 `863a673b6c087d250abcb3b72890ddec6e19e530c5cadbee6e656e3cfb503286`; Home ở trước màn hình, không có lỗi fatal/render/startup trong log tiến trình hiện tại. Đã sao lưu và đối chiếu từng file trước khi dọn 23 thư mục QA riêng của lượt này khỏi TV; không dọn QA cũ.
