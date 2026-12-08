# Kiểm tra

Chạy `.\gradlew.bat test` (macOS hay Linux thì `./gradlew test`) và `npm --prefix web test`. Hai bộ test này chạy
nặng: máy bận thì các lượt anneal chạm giới hạn thời gian và test ra sai số center.

## Ca test

Test phủ những ca sau, ca nào lệch là có lỗi:

- Ca nhỏ gồm 3 Wood Refiner cấp 1 và 1 Energy Amp cấp 1: `Search(...).run()` mà không truyền mốc thì phải duyệt xong, k/N bằng 1 và năng lượng bằng 54, cả khi chạy tuần tự lẫn song song. Ca 6 Wood-Stone Refiner cấp 1 và 1 Energy Amp cấp 1 cũng vậy, phải ra 273.6.
- Lỗi ném ra từ `onTick` khi chạy song song phải dừng mọi nhánh và tới được nơi gọi `run()`; đây là đường đi của `ReachedBound`.
- Cấp 6 mặc định, không lấy kết quả đã lưu làm mốc: anneal phải ra 1672 và cận chia kho theo vùng cũng phải bằng 1672.
- Cấp 10 mặc định: anneal phải chạm mức trần 6690.
- Sức chứa vùng bán kính 2 và 3 phải là 10 và 20. Cận `zone-capacity` phải ra 54, 1672, 4212, 6690 ở ca nhỏ, cấp 6, cấp 8, cấp 10; cận nào thấp hơn đáp án đã biết là cận sai.
- `BOARDS` phải có 139, 255, 370, 478 ô đặt được và lồng nhau; `fitToBoard` phải dời được bố cục lên ô đặt được mà giữ năng lượng.
- Fixture dùng chung (`FixtureTest` và `web/test/*.test.ts`, chạy bằng `npm --prefix web test`): bản Kotlin và bản TS phải cho cùng kết quả ở mọi ca của `fixtures/model.json` (chuẩn hoá và kiểm tra đầu vào kể cả câu báo lỗi, đánh giá bố cục, bản vẽ chữ, `fitToBoard`) và `fixtures/solver.json` (sức chứa vùng, cận `zone-capacity` và `packZones` ở các ca có ghi ở danh sách này, `coveredAtBound`, `centerLowerBound`, `minimizeCenters`, số cách đặt amp mà `AmpConfigEnumerator` liệt kê và số dạng chuẩn của chúng, `canonicalKey`, `AmpFilter` và `FullZoneFilter` với cách đặt amp của các bố cục đã biết). Mỗi file trong `layouts/` phải khớp bộ công trình của cấu hình mặc định, có ít nhất một bố cục, và không có hai bố cục nào trùng nhau. Đánh giá lại thì bố cục nào trong file cũng phải ra đúng năng lượng và số center đã ghi, nằm gọn trên bản đồ, và không refiner nào tắt.
- Bản TS (`web/test/Solver.test.ts`, `web/test/Centers.test.ts`) chạy lại các ca anneal, cận chia kho theo vùng, bộ duyệt, `minimizeCenters`, `reduceCenters` và `reduceCentersAtAmps` ở danh sách này, trừ phần bộ duyệt chạy song song. Các lượt anneal và giảm center chạy trên nhóm `worker_threads` (`web/test/pool.ts`, cỡ bằng số luồng CPU).
- `runSolver` bản TS (`web/test/Solver.test.ts`): ca nhỏ 3 Wood Refiner cấp 1 và 1 Energy Amp cấp 1 phải kết thúc với `done`, `provenBy: "ceiling"`, năng lượng 54. Với cấp 6 mặc định, tạm dừng phải huỷ mọi việc đang chạy, không gửi message mới và giữ đồng hồ `now()` đứng yên; tiếp tục thì giao việc lại; dừng thì `runSolver` ném `Cancelled`, không còn việc nào chạy và không gửi `done` hay `error`.
- `Planner` và `Storage` bản TS (`web/test/Planner.test.ts`, IndexedDB thay bằng kho trong bộ nhớ): `mergeResult` không ghi đè kết quả có năng lượng cao hơn, cùng năng lượng thì giữ bố cục đã lưu nếu nó không nhiều center hơn và giữ cờ `proven`; `saveLayout` ghi bố cục đã dời mà giữ năng lượng, số center và `proven`, từ chối bố cục đè lên ô không đặt được hay khác số center; ghi vượt 50 MB thì xoá lượt chạy dở ghi lâu nhất trước, không bao giờ tự xoá kết quả, xoá hết vẫn thiếu thì ném `StorageFull` mà không xoá gì, ghi đè một mục không tính dung lượng cũ của nó; nhập kết quả thì tính lại năng lượng, chỉ giữ `proven` khi năng lượng trong file khớp, bỏ qua bố cục sai bộ công trình hay nằm ngoài bản đồ; cấp 10 mặc định không có kết quả đã lưu phải lấy bố cục trong `layouts/` và ghi ra 24 center ở 6690; tạm dừng thì ghi bố cục tốt nhất, cấu hình lỗi bị từ chối mà lượt đang tạm dừng vẫn giữ nguyên, dừng xong ngay cả khi đang tạm dừng.
- `Transform.ts` (`web/test/Transform.test.ts`): xoay trái, xoay phải, lật ngang, lật dọc giữ năng lượng và số center ở một bố cục nhỏ và bố cục cấp 8 trong `layouts/`; xoay và lật giữ tâm khung bao, lệch tối đa nửa ô; xoay phải rồi xoay trái, xoay bốn lần hay lật hai lần thì về đúng bố cục cũ, kể cả khi khung bao lệch chẵn lẻ giữa hai chiều; dời hay xoay ra ngoài lưới vẫn được, chỉ trả về null khi không còn ô nào trong lưới.
- `packZones` phải dựng được bố cục hợp lệ, nằm gọn trên bản đồ của cấp căn cứ, ra đúng 1672, 4212, 6690 ở cấp 6, 8, 10, và 6510 ở cấu hình refiner tối đa căn cứ cấp 10 cùng 3 Energy Amp cấp 2 và 2 Efficient Energy Amp cấp 5.
- Cùng loại mà khác cấp (8 Wood Refiner cấp 2, 6 Wood Refiner cấp 5, 4 Stone Refiner cấp 3, một Energy Amp cấp 1 và một Energy Amp cấp 5): cận `zone-capacity` và `packZones` phải ra 622,8. `normalizeInput` phải gộp các dòng cùng loại, cùng cấp và giữ nguyên key của cấu hình mỗi loại một cấp. Thiếu màn RA thì lấy `defaultStage`.
- `validateInput` phải nhận cấu hình trang tự điền ở mọi cấp căn cứ 2 tới 12, và chặn màn RA thấp hơn `defaultStage` (chỉ báo đúng lỗi đó), công trình chưa mở bán, tổng số lượng một loại vượt giới hạn (tính chung mọi cấp), cấp vượt cấp tối đa của căn cứ.
- Hai amp cùng bán kính khác hệ số (căn cứ cấp 6, Wood Refiner 8 cái cấp 2 và 4 cái cấp 3, Energy Amp cấp 1 và cấp 3, còn lại mặc định): cận `zone-capacity` và `packZones` phải ra 1608,4. Cận ra 1610,8 là đã mất phần đếm số center kề.
- `coveredAtBound` phải ra năng lượng bằng cận `zone-capacity` ở cấp 6, 7, 8, 10, bỏ đúng 4 Wood Refiner ở cấp 8 (mọi vùng đầy), giữ mọi refiner ở cấp 10, với cấu hình 6510 giữ đủ 60 refiner và báo hai vùng Efficient Energy Amp phải đầy, trong đó 24 refiner cần từ hai loại center và 8 refiner cần ba loại, và khi refiner khác loại cùng giá trị thì chỉ giữ phần chắc chắn được phủ.
- `FullZoneFilter` khi chỉ vùng Efficient Energy Amp phải đầy: cách đặt amp của bố cục 32 center (cấu hình 6510) phải qua bộ lọc ở mức 32 với cận lãng phí 24, và hai vùng Efficient Energy Amp chồng lên nhau phải bị loại.
- `minimizeCenters` phải gộp center của hai Wood Refiner cách nhau một ô thành một, và giữ nguyên năng lượng của bố cục `packZones` ở cấp 6, 8, 10 mà không thêm center.
- `centerLowerBound` phải ra 11, 20, 23 ở cấp 6, 8, 10; cao hơn là cận sai, vì cận này phải đúng với mọi bố cục có tất cả refiner hoạt động. Bản nhận cả năng lượng phải ra 14 ở cấp 6 với 1672, 20 ở cấp 7 với 2182, 27 ở cấp 8 với 4212, 24 ở cấp 10 với 6690 và 31 ở cấu hình 6510, còn dưới mốc thì bằng cận đơn giản.
- `reduceCenters` chạy trên bố cục `packZones` ở cấp 6, 7, 8, 10 phải giữ mọi refiner hoạt động, năng lượng không giảm, không nhiều center hơn `minimizeCenters`, ra đúng 14 center ở cấp 6 và 20 ở cấp 7, và ở cấp 10 không quá 34 center (số center của kết quả đã lưu trước khi có bước này). Bước này dừng theo số vòng lặp nên kết quả không đổi giữa các lần chạy; chỉ khi máy quá chậm, chạm giới hạn 15 giây mỗi lượt, thì kết quả mới phụ thuộc tốc độ máy.
- `reduceCentersAtAmps` trên lưới chữ nhật với amp đứng yên ở cách đặt `effAmp:0:0 amp:4:2 amp:1:5 amp:-2:8 effAmp:-4:4` của cấp 10, xuất phát từ `denseCenters`, phải ra đúng 24 center ở 6690. Cách đặt này không nằm gọn trên bản đồ thật.

## Kiểm tra trên trang

Sửa `Solver.ts` hay `Planner.ts` thì chạy thêm cấu hình mặc định cấp 6, 8, 10 trên trang: kết quả phải có `provenBy`
lần lượt là `zone-capacity`, `zone-capacity` và `ceiling`. Cấu hình refiner tối đa căn cứ cấp 10 cùng 3 Energy Amp
cấp 2 và 2 Efficient Energy Amp cấp 5 phải ra `zone-capacity` với năng lượng 6510. Cấp 6 và 7 phải ra `centersProven: true` với 14 và 20 center; cấp 8 và 10 cũng vậy, với 27 và
24 center, vì `layouts/` đã có sẵn bố cục đó làm bố cục mồi. Lượt chạy chỉ ghi `proven` sau bước thử cách đặt amp,
nên muốn kiểm tra nhanh một cấu hình thì xem `upperBound` đã bằng `energy` chưa, rồi dừng lượt.

## Bước thử cách đặt amp

Sửa bước thử cách đặt amp thì chạy `.\gradlew.bat experiment --args="centersweep 10"`; riêng cấp 8 thì chạy
`centersweep 8 noreduce` để bước này bắt đầu từ một bố cục còn nhiều center. Cấp 8 phải ra 27 center trong khoảng 5
phút, cấp 10 ra 25 center sau 20 phút.

## Mô hình CP-SAT và bộ lọc số center

Sửa `OffsetBound.kt`, `fixedAmpsBound`, `AmpFilter` hay `FullZoneFilter` thì kiểm tra: với độ lệch (3,3), `offsets`
phải ra đúng 14 ở cấp 6 và 20 ở cấp 7; `sweep` chạy với giới hạn bằng đáp án (`sweep 8 27`, `sweep 10 24`) phải ra
cách khả thi, và cách đặt amp của bố cục đã biết phải qua bộ lọc (lệnh tự in dòng kiểm tra này).

## Giao diện

Muốn thử giao diện thì build, rồi chụp bằng Chrome headless với `--timeout`. `--dump-dom` và `--screenshot` chạy ngay
khi trang load xong; muốn thử thao tác trên trang thì dựng một trang thử, chép vào `web/dist/`, rồi serve bằng
`vite preview`. Trang thử nhúng `index.html` vào iframe để thao tác bằng JS. Nó nhúng thêm một `<img hidden>` trỏ tới
một server Node chỉ nhận kết nối mà không bao giờ trả lời (`require('http').createServer(()=>{}).listen(<cổng>)`), để
trang không bao giờ load xong. Nhờ vậy Chrome chờ tới `--timeout` rồi mới lấy kết quả. Các thao tác thì hẹn giờ bằng
`setTimeout` ngay khi script chạy, vì sự kiện `onload` của iframe `index.html` không tới. Mỗi lần chụp dùng một
`--user-data-dir` riêng: dùng lại thư mục của lần trước thì Chrome có thể treo.
