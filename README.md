# TMCPrint

App Android in 2 mặt cho cả máy in không có duplex.

## Build

**Android Studio:** mở thư mục này, chờ sync, bấm Run.

**Dòng lệnh** (JDK 17 và Android SDK): `./gradlew assembleRelease`
APK nằm ở `app/build/outputs/apk/release/app-release.apk`.

Cần Android 9 trở lên.

## Dùng

1. Cài dịch vụ in của hãng (HP, Canon, Epson, Brother...) hoặc Mopria Print Service, rồi bấm **Thêm máy in**.
2. Bấm **In thử và căn chỉnh** một lần cho mỗi máy in.
3. Chọn PDF hoặc ảnh, bấm **In mặt trước**, lật giấy, bấm **In mặt sau**.

Trong hộp thoại in, đừng đổi phạm vi trang. Hãy nhập trang cần in ngay trong app.

## Mã nguồn

- `PrintPlan` chia trang thành mặt trước và mặt sau
- `SidesAdapter` vẽ từng mặt cho hệ thống in Android
- `JpegPdfWriter` ghi PDF từng trang để không tràn RAM
- `DocLoader` mở PDF, ảnh, trang in thử
- `MainActivity` giao diện và luồng lật giấy
