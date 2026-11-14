# RA3 Energy Planner

Server Node tìm bố cục process center, refiner và amp cho nhiều năng lượng nhất trong căn cứ New R.I
(Reclamation Algorithm 3, Arknights), rồi lưu bố cục tốt nhất của mỗi cấu hình ra `results/` để chia sẻ.
Cách chạy, cấu trúc và lập luận chi tiết nằm ở `README.md`; file này ghi những gì đọc code không thấy ngay.

## Mô hình

Mọi tính toán đi qua một mô hình duy nhất trong `public/model.js`: refiner hoạt động khi 4 ô kề có đủ
loại process center nó cần, một center dùng chung cho mọi refiner kề nó, refiner nằm trong vùng của nhiều
amp thì chỉ lấy hệ số lớn nhất. Hai quy tắc cuối không có trong data game, user xác nhận dựa trên kinh
nghiệm chơi. Nếu game chạy khác thì sửa đồng thời `evaluateLayout` trong `public/model.js`, `isActive` và
`refinerFactor` trong `solver/anneal.js`, `factorAt` và `assignCenters` trong `solver/search.js`, và
`solver/zone-bound.js`. Kết quả cũ trong `results/` khi đó không còn đúng.

Số liệu công trình lấy từ data bản CN (`sandbox_perm_table.json`, `skill_table.json`, `range_table.json`
của repo Kengxxiao/ArknightsGameData, chủ đề `sandbox_2`), tên lấy theo bản Global. Data bản Global trong
repo ArknightsAssets/ArknightsGamedata có tên và mô tả nhưng thiếu bảng cấu hình của RA3. Mô tả tiếng Anh
ghi amp "Doubles Energy", còn số thật trong data là 1.2 tới 1.5.

## Chứng minh tối ưu

Một kết quả chỉ được ghi `proven: true` khi có một cận trên chứng minh được và bố cục chạm đúng cận đó.
Hiện có ba nguồn cận:

- `ceiling`: mức trần, khi mọi refiner nhận hệ số amp lớn nhất.
- `zone-split`: cận chia kho refiner cho các vùng amp, mỗi vùng giải riêng (lập luận ở `README.md`). Chỉ dùng được khi mọi amp cùng loại và cùng cấp.
- `exhaustive`: bộ duyệt theo phương pháp sinh đã chạy hết toàn bộ cây.

Thêm nguồn cận mới thì phải viết được lập luận vì sao nó không bao giờ thấp hơn giá trị tối ưu thật, ghi
lập luận vào `README.md`, và thử với một mốc thấp hơn đáp án để chắc nó không "chứng minh" bừa.

Những kết quả đã biết tới giờ với cấu hình mặc định: cấp 6 tối ưu 1672 (`zone-split`), cấp 10 tối ưu 6690
(`ceiling`), cấp 8 tốt nhất 4192.8 nhưng chưa chứng minh được vì có hai loại amp.

Những hướng đã thử mà không giúp chứng minh:

- Bộ duyệt theo phương pháp sinh trên lưới 31 x 19 có số lá N cỡ 10^80, mỗi giây duyệt được khoảng 1,2 triệu nút nên không bao giờ duyệt hết. Đổi sang Rust hay chạy đa luồng thì cũng chỉ nhanh lên theo một hệ số hằng.
- OR-Tools CP-SAT (Java, 16 luồng) tìm ra 1672 ở cấp 6 sau 26 giây, nhưng chạy 2 phút rồi cận trên vẫn nằm ở mức trần.
- Giải chính xác một vùng Efficient Energy Amp (24 ô) bằng quay lui thì chạy 3 phút vẫn chưa xong, kể cả khi thêm cận theo số chỗ kề cho center hay kiểm tra CSP ở mỗi nút.

Hướng còn mở cho cấp 8 là mở rộng cận chia kho cho các vùng khác nhau, và tìm cách giải nhanh vùng 24 ô.

## Kiểm tra sau khi sửa solver

Chạy lại ba ca sau, ca nào lệch là có lỗi:

- Ca nhỏ gồm 3 Wood Refiner cấp 1 và 1 Energy Amp cấp 1: gọi `createSearch(...).run()` mà không truyền mốc thì nó phải duyệt xong, k/N bằng 1 và năng lượng bằng 54.
- Chạy cấp 6 với cấu hình mặc định qua server thì phải ra 1672 và `provenBy: "zone-split"`.
- Cấp 10 mặc định thì phải ra 6690 và `provenBy: "ceiling"`.

Muốn thử giao diện thì chụp bằng Chrome headless với `--timeout`. Kết nối SSE không bao giờ đóng, nên
`--virtual-time-budget` làm Chrome treo.

## Vận hành

`results/` là dữ liệu user để chia sẻ: không xoá hay sửa tay file trong đó. Server ghi file theo kiểu
nguyên tử (atomic) và không bao giờ ghi đè kết quả có năng lượng cao hơn. Server mà user còn dùng thì mở
trong một cửa sổ riêng bằng
`Start-Process pwsh -UseNewEnvironment -WorkingDirectory <project> -ArgumentList '-NoExit','-Command','npm start'`;
server chỉ để thử thì chạy nền rồi tắt ngay khi thử xong.
