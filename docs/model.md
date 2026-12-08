# Mô hình

Mọi tính toán, cả trên trang lẫn trong `src/experiments`, dựa trên một mô hình duy nhất, nằm ở `Model.kt` và bản TS
là `Model.ts`.

## Bản đồ

Process center, refiner và amp chỉ đặt được trên ô `tile_road` của bản đồ căn cứ; ô `tile_floor`,
`tile_forbidden` và `tile_empty` thì không (đã đối chiếu trong game). Bản đồ lấy từ `mapData.map` trong
`levels/obt/sandbox/sandbox_2/level_sandbox2_0N.json`, file nào ứng với cấp căn cứ nào thì ghi ở
`basementUpdateDatas` của `sandbox_perm_table.json`. Map rộng 33 x 21, bỏ viền forbidden thì còn lưới 31 x 19.
Có 4 bản đồ khác nhau, dùng cho cấp 2-3, 4-5, 6-7 và 8-12, với lần lượt 139, 255, 370 và 478 ô đặt được. Ô đặt
được của cấp thấp thì cấp cao cũng đặt được. Vùng amp có thể phủ cả ô không đặt được, chỉ là ô đó không đặt
được refiner. Các cận trên năng lượng và cận dưới số center tính trên lưới chữ nhật vẫn đúng với bản đồ thật,
vì bố cục trên bản đồ thật nào cũng là bố cục trên lưới chữ nhật.

Trong code, bản đồ của mỗi cấp căn cứ là `Board` (`BOARDS`, `boardFor` trong `Model.kt`). Mọi bước có đặt ô
(`packZones`, anneal, `CenterReduce.kt`, `minimizeCenters`, `CenterSweep.kt`, `Search`) nhận `Board` và chỉ đặt lên
ô đặt được; `Search` vì thế không cắt nhánh theo đối xứng. Các cận (`ceiling`, `zone-capacity`, `zone-split`,
`PROVEN_CENTER_BOUNDS`) tính trên lưới chữ nhật. Các lệnh thí nghiệm cũng chạy trên lưới chữ nhật (`RECTANGLE`) vì lý
do đó, trừ lệnh `centersweep` chạy như trang. Khoá kết quả là `resultKey`: bộ công trình (`inputKey`) cộng tên bản
đồ, ví dụ `..._base8`.

## Refiner, center và amp

Một refiner chỉ hoạt động khi 4 ô kề cạnh nó có đủ các loại process center mà nó cần. Mỗi process center
kích hoạt được tất cả refiner nằm kề nó. Energy Amp tác dụng lên các ô cách nó không quá 2 bước đi ngang
dọc, Efficient Energy Amp là 3 bước. Cả hai loại amp đều nhân năng lượng của refiner trong vùng lên 1,2;
1,25; 1,3; 1,4 hoặc 1,5 lần, ứng với cấp 1 tới 5. Mô tả tiếng Anh trong game ghi amp "Doubles Energy", nhưng số
thật trong data là các hệ số trên. Refiner nằm trong vùng của nhiều amp chỉ lấy hệ số lớn nhất.

Có hai quy tắc data game không ghi: một center dùng chung cho mọi refiner kề nó, và hệ số amp không cộng
dồn. Cả hai đã được kiểm tra trong game. Nếu game chạy khác thì phải sửa đồng thời các hàm liệt kê ở mục Mô hình
của [`CLAUDE.md`](../CLAUDE.md), và kết quả cũ trong `layouts/` cũng như trong IndexedDB khi đó không còn đúng.
