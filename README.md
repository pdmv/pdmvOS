# pdmvOS

[![Kiểm tra](https://github.com/pdmv/pdmvOS/actions/workflows/ci.yml/badge.svg)](https://github.com/pdmv/pdmvOS/actions/workflows/ci.yml)
[![Release](https://img.shields.io/github/v/release/pdmv/pdmvOS)](https://github.com/pdmv/pdmvOS/releases/latest)

Launcher dùng remote cho Android TV và Google TV, với Dock sáu ô tùy chỉnh, nền kính lấy màu từ hình nền và hoạt ảnh theo focus.

![Màn hình chính pdmvOS](docs/images/home.png)

| Danh sách ứng dụng | Menu nhấn giữ |
| --- | --- |
| ![Danh sách ứng dụng](docs/images/apps.png) | ![Menu ứng dụng](docs/images/menu.png) |

| Chọn đầu vào | Xác nhận tắt Wi-Fi |
| --- | --- |
| ![Danh sách đầu vào khi focus một dòng](docs/images/input.jpg) | ![Hộp thoại xác nhận tắt Wi-Fi](docs/images/confirm-wifi.jpg) |

## Điều khiển

- **Ứng dụng:** Nhấn **Apps** để mở danh sách. Trên TV chuyển phím này cho launcher hệ thống, bật **pdmvOS · Nút Apps** trong **Cài đặt TV → Hỗ trợ tiếp cận**. Nhấn giữ **OK** trên ứng dụng để ghim, bỏ ghim, sắp xếp hoặc ẩn. Hiện lại ứng dụng trong **Cài đặt pdmvOS**.
- **Đầu vào:** Nhấn **OK** để mở hoặc đóng danh sách, nhấn **Xuống** để vào danh sách. Chọn một đầu vào để mở hộp thoại xác nhận.
- **Wi-Fi:** Nhấn để mở menu Wi-Fi, xem mạng lân cận và trạng thái kết nối. Nhấn giữ để mở cài đặt Wi-Fi của TV. Quyền truy cập và thao tác kết nối phụ thuộc phiên bản Android/firmware.
- **Cài đặt:** Nhấn để mở cài đặt riêng của pdmvOS: âm thanh thao tác, giờ 12/24 và ứng dụng ẩn; có lối tắt tới cài đặt hệ thống. Nhấn giữ để kiểm tra và tải bản pdmvOS mới. Launcher xác minh APK trước khi chuyển sang màn hình xác nhận cài đặt của Android. Lần đầu, TV có thể yêu cầu cho phép pdmvOS cài ứng dụng từ nguồn này.


## Cài đặt

Máy tính cần **Python 3.9+** và [**Android Platform Tools (adb)**](https://developer.android.com/tools/releases/platform-tools). Bật gỡ lỗi trên TV và chấp nhận kết nối từ máy tính.

Trên macOS hoặc Linux, thay địa chỉ bên dưới bằng IP của TV:

```sh
curl -fsSL https://raw.githubusercontent.com/pdmv/pdmvOS/main/install.py -o pdmvos-install.py
python3 pdmvos-install.py 192.168.1.100
```

Trình cài tải bản ổn định, kiểm tra SHA-256, lưu Home gốc và chọn pdmvOS làm Home. Để khôi phục launcher ban đầu:

```sh
python3 pdmvos-install.py 192.168.1.100 --restore
```

Tải APK hoặc bộ cài ZIP tại [Releases](https://github.com/pdmv/pdmvOS/releases/latest). Xem [hướng dẫn cài đặt](docs/installation.md) cho Windows, ghép nối ADB, đổi hình nền và các lệnh khác.

## Tương thích

Hỗ trợ **Android 8 trở lên (API 26)** và remote D-pad. Đợt 4.2.0 được thử trực tiếp trên Sony BRAVIA Android 9; dữ liệu Xiaomi Mi Box Android 9 là từ đợt 3.1.2. Một số tính năng phụ thuộc firmware; xem [phạm vi kiểm thử và giới hạn](docs/testing.md).

## AirPlay

Có phản chiếu màn hình và đường video URL/HLS tương thích; độ phân giải phụ thuộc panel, codec, mạng và thiết bị gửi. Các bài thử mới nhất xác nhận Mac/YouTube qua phản chiếu trên Sony BRAVIA. **Chưa hỗ trợ đầy đủ mọi đường AirPlay:** Safari phát video trực tiếp trên Mac đang lỗi tạo phiên; các chuẩn/nội dung khác cần được nghiệm thu riêng. Xem [bảng tương thích](docs/airplay-adaptive-2026-12-20.md) và [phạm vi kiểm thử](docs/testing.md).

## Phát triển

Dự án kết hợp nhân tính toán gốc bằng **Rust** (`pdmvos-core`) và tầng giao tiếp hệ điều hành/kết xuất phần cứng **Java + Android Canvas/HWUI**. Xem [hướng dẫn phát triển](docs/development.md), [quy trình release](docs/releasing.md), [đóng góp](CONTRIBUTING.md) và [báo lỗi bảo mật](SECURITY.md).

## Giấy phép

Mã nguồn và tài liệu dùng [MIT](LICENSE). Font, biểu tượng, ảnh nền và âm thanh có giấy phép hoặc điều khoản riêng tại [NOTICE.md](NOTICE.md) và [ASSETS_LICENSE.md](ASSETS_LICENSE.md). Tên và biểu tượng ứng dụng trong ảnh chụp thuộc các chủ sở hữu tương ứng.
