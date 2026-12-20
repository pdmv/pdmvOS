# Popup: sáng hơn, viền dịu và giảm bậc màu

Áp dụng riêng cho menu/hộp thoại (kind 3), giữ độ phủ frost 97%, contour, kích thước và animation:

- Alpha viền tối từ **64 xuống 32/255**, giữ độ dày nét.
- Lớp trắng từ **8 lên 24/255**; vẫn dùng cùng họ coating với Dock/toast, không đổi công thức nền của Dock/toast.
- Bật dither trên sampler/decoration và thêm ordered dither cố định **8×8**, alpha 1–2/255, ở bước vẽ cuối nền popup sau phóng lớn/pha màu. Dither bị giới hạn trong contour, được neo theo hệ tọa độ cảnh để không chạy theo scale/translation của popup, vẽ trước chữ và các hàng/nút.
- Không đổi theo thời gian, không tạo ảnh ngẫu nhiên từng frame. Một bitmap 256 byte và shader dùng lại; không thêm worker hoặc dependency.

## Kiểm tra trên Sony BRAVIA

`final-ui`, `menu-morph`, `input-menu-morph`, `interaction-caches`: **PASS**. Bộ kiểm tra host trong `validate.log` cũng PASS.

Kiểm tra dither trên dải xám kiểm soát 100–140: mức thay đổi mỗi kênh tối đa **1/255**, trung bình có dấu **+0,102/255**, chuỗi pixel cùng mức dài nhất **13 → 2 pixel**. Hai lần vẽ giống nhau cho pixel giống nhau; góc ngoài contour không đổi. Kiểm tra riêng xác nhận popup có veil trắng sáng hơn Dock và viền tối nhẹ hơn, đồng thời giữ độ phủ popup 97% và tọa độ lấy mẫu đúng.

Đã xem ảnh menu, hộp thoại và menu Wi-Fi thực trên Sony. Trong ROI nền Wi-Fi, chuỗi màu phẳng dài nhất 64 → 2 pixel; đây là số chẩn đoán, không phải điểm đánh giá cảm nhận. Danh sách mạng Wi-Fi tự thay đổi số hàng giữa hai ảnh nên không coi chúng là A/B hoàn toàn đồng nhất. Kết quả dải xám kiểm soát phía trên tách riêng ảnh hưởng của dither.

Bằng chứng: `.local/popups-soften/`; ảnh trước `before/sony-current.png`; ảnh sau trong `popups-soften-final-ui/` (`material-menu-regional.png`, `material-dialog-regional.png`, `material-wifi-regional.png`). Số đo: `banding-comparison.json`, `checks.json` và `validate.log`.

Không thay APK `dist/`, chưa commit/push/phát hành. APK và thông tin bàn giao nằm tại `final/pdmvOS.apk`, `delivery.json` trong cùng thư mục bằng chứng.

APK đang cài đã đối chiếu cùng SHA-256 `7a54620723eda81ff6d611f127bd2fdb78dfdf4c0a25c5360a84e0ecbcb46c4f`; Home ở trước màn hình, log tiến trình hiện tại không có lỗi fatal/render/startup.
