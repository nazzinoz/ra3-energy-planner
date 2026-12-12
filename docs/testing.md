# Kiểm tra

Chạy `.\gradlew.bat test` (macOS hay Linux thì `./gradlew test`) và `npm --prefix web test`. Hai bộ test này chạy
nặng: khi máy bận, lượt anneal có thể chạm giới hạn thời gian, lúc đó test fail vì số center không khớp.

## Ca test

Bộ test kiểm tra những ca sau; ca nào ra khác với kết quả ghi ở đây là có lỗi:

- Ca nhỏ gồm 3 Wood Refiner cấp 1 và 1 Energy Amp cấp 1: gọi `Search(...).run()` không kèm mốc năng lượng thì phải duyệt hết, ra k/N bằng 1 và năng lượng bằng 54, dù chạy tuần tự hay song song. Ca 6 Wood-Stone Refiner cấp 1 và 1 Energy Amp cấp 1 cũng vậy, phải ra 273,6.
- Khi chạy song song, nếu `onTick` ném lỗi hoặc gặp `ReachedBound` thì phải dừng mọi nhánh rồi trả lỗi về cho bên gọi `run()`.
- Cấu hình mặc định của căn cứ cấp 6, không lấy kết quả đã lưu làm mốc: anneal phải ra 1672, và cận `zone-split` (cận chia các refiner cho các vùng, xem `docs/bounds.md`) cũng phải bằng 1672.
- Cấu hình mặc định của căn cứ cấp 10: anneal phải chạm mức trần 6690.
- Sức chứa vùng bán kính 2 và 3 phải là 10 và 20. Cận `zone-capacity` phải ra 54 ở ca nhỏ, 1672 ở cấp 6, 4212 ở cấp 8 và 6690 ở cấp 10; cận nào thấp hơn đáp án đã biết là cận sai.
- Bốn bản đồ trong `BOARDS` phải có lần lượt 139, 255, 370 và 478 ô đặt được; mọi ô đặt được trên bản đồ trước cũng phải đặt được trên bản đồ sau. `fitToBoard` phải dời được bố cục vào các ô đặt được mà vẫn giữ nguyên năng lượng.
- `FixtureTest` (bản Kotlin) và `web/test/*.test.ts` (bản TS, lệnh `npm --prefix web test`) chạy cùng một bộ fixture. Với mọi ca trong `fixtures/model.json`, bản Kotlin và bản TS phải cho cùng kết quả khi chuẩn hoá, kiểm tra đầu vào (kể cả câu báo lỗi), đánh giá bố cục, vẽ bố cục bằng chữ và chạy `fitToBoard`. Với `fixtures/solver.json` cũng vậy. File đó kiểm tra sức chứa vùng, và kiểm tra cả cận `zone-capacity` lẫn `packZones` ở đúng những cấu hình đã kể trong danh sách này. Nó còn kiểm tra `coveredAtBound`, `centerLowerBound`, `minimizeCenters`, `canonicalKey`, số cách đặt amp mà `AmpConfigEnumerator` liệt kê, và số dạng chuẩn của các cách đó. Nó cũng chạy `AmpFilter` và `FullZoneFilter` trên cách đặt amp của các bố cục đã biết. Bộ fixture còn kiểm tra từng file trong `layouts/`: file nào cũng phải có ít nhất một bố cục, không có hai bố cục nào trùng nhau, và bộ công trình phải khớp với cấu hình mặc định của màn RA ghi trong trường `stage`. File không có `stage` thì so với cấu hình mặc định của màn RA thấp nhất mà cấp căn cứ của file đó yêu cầu. Khi đánh giá lại, mỗi bố cục trong file phải ra đúng năng lượng và số center đã ghi, nằm gọn trên bản đồ, và mọi refiner đều hoạt động.
- Bản TS (`web/test/Solver.test.ts`, `web/test/Centers.test.ts`) kiểm tra lại anneal, cận `zone-split`, bộ duyệt, `minimizeCenters`, `reduceCenters` và `reduceCentersAtAmps` theo các ca trong danh sách này. Riêng bộ duyệt thì không chạy lại phần chạy song song. Test chạy các lượt anneal và giảm center trên một nhóm `worker_threads` (`web/test/pool.ts`) có số worker bằng số luồng CPU.
- `runSolver` bản TS (`web/test/Solver.test.ts`): ca nhỏ gồm 3 Wood Refiner cấp 1 và 1 Energy Amp cấp 1 phải kết thúc với trạng thái `done`, `provenBy: "ceiling"` và năng lượng 54. Với cấu hình mặc định của căn cứ cấp 6, tạm dừng phải huỷ mọi việc đang chạy, không gửi message mới và giữ đồng hồ `now()` đứng yên; tiếp tục thì giao việc lại; dừng thì `runSolver` ném `Cancelled`, không còn việc nào chạy và không gửi `done` hay `error`.
- `Planner` và `Storage` bản TS (`web/test/Planner.test.ts`, dùng kho trong bộ nhớ thay cho IndexedDB): Kết quả đã lưu mà năng lượng cao hơn kết quả mới thì `mergeResult` không ghi đè. Cùng năng lượng thì nó giữ bố cục đã lưu nếu bố cục đó không nhiều center hơn. Dù giữ bố cục nào, nó vẫn giữ cờ `proven` của kết quả đã lưu. `saveLayout` ghi bố cục đã dời và giữ nguyên năng lượng, số center và `proven` của kết quả đã lưu. Nó cũng nhận một bố cục mẫu khác trong `layouts/` của cùng cấu hình (`sampleLayouts`). Nếu bố cục có công trình nằm trên ô không đặt được, hoặc có số center khác kết quả đã lưu, thì `saveLayout` từ chối và không ghi gì. Nếu ghi thêm làm tổng dung lượng vượt 50 MB thì xoá lượt chạy dở cũ nhất trước, không bao giờ tự xoá kết quả. Nếu tính ra xoá hết lượt chạy dở cũng vẫn không đủ chỗ thì ném `StorageFull` ngay, không xoá lượt nào. Khi ghi đè một mục thì không tính dung lượng cũ của mục đó. Nhập kết quả thì tính lại năng lượng, chỉ giữ `proven` khi năng lượng trong file khớp, và bỏ qua bố cục sai bộ công trình hay nằm ngoài bản đồ. Chạy cấu hình mặc định của căn cứ cấp 10 khi chưa có kết quả đã lưu thì lượt chạy phải lấy bố cục trong `layouts/` và ra 24 center ở năng lượng 6690. Tạm dừng thì ghi bố cục tốt nhất. Nếu đang có một lượt tạm dừng mà bắt đầu lượt mới với cấu hình lỗi thì `Planner` phải từ chối cấu hình mới và giữ nguyên lượt đang tạm dừng. Lượt chạy vẫn dừng được kể cả khi đang tạm dừng.
- `Transform.ts` (`web/test/Transform.test.ts`): xoay trái, xoay phải, lật ngang hay lật dọc thì năng lượng và số center đều giữ nguyên. Ca này thử trên một bố cục nhỏ và trên bố cục cấp 8 lấy từ `layouts/`. Xoay hay lật thì tâm khung bao gần như giữ nguyên, chỉ lệch tối đa nửa ô. Xoay phải rồi xoay trái, xoay bốn lần hay lật hai lần thì về đúng bố cục cũ, kể cả khi khung bao có một chiều chẵn một chiều lẻ. Dời hay xoay ra ngoài lưới vẫn được, chỉ khi bố cục không còn ô nào nằm trong lưới thì mới trả về null.
- `packZones` phải dựng được bố cục hợp lệ, nằm gọn trên bản đồ của cấp căn cứ, ra đúng 1672, 4212, 6690 ở cấp 6, 8, 10, và 6510 ở cấu hình 6510. Cấu hình 6510 là căn cứ cấp 10 với số lượng refiner tối đa, thêm 3 Energy Amp cấp 2 và 2 Efficient Energy Amp cấp 5.
- Với cấu hình có nhiều công trình cùng loại nhưng khác cấp (8 Wood Refiner cấp 2, 6 Wood Refiner cấp 5, 4 Stone Refiner cấp 3, một Energy Amp cấp 1 và một Energy Amp cấp 5), cận `zone-capacity` và `packZones` phải ra 622,8. `normalizeInput` phải gộp các dòng cùng loại cùng cấp. Với cấu hình mà mỗi loại chỉ có một cấp, khoá bộ công trình phải có dạng `wood-3x1_amp-1x1` để các mục trong `PROVEN_CENTER_BOUNDS` vẫn khớp. Thiếu màn RA thì lấy `defaultStage`.
- `validateInput` phải nhận cấu hình mặc định ở mọi cấp căn cứ từ 2 tới 12, tức là mọi công trình đã mở với số lượng và cấp tối đa. Nó phải chặn màn RA thấp hơn `defaultStage` (chỉ báo đúng lỗi đó), công trình chưa mở, tổng số lượng một loại vượt giới hạn (tính chung mọi cấp), và cấp vượt cấp tối đa của căn cứ.
- Với cấu hình có hai amp cùng bán kính nhưng khác hệ số, cận `zone-capacity` và `packZones` phải ra 1608,4. Cấu hình đó là căn cứ cấp 6 có 8 Wood Refiner cấp 2, 4 Wood Refiner cấp 3, một Energy Amp cấp 1 và một Energy Amp cấp 3, các công trình còn lại để mặc định. Nếu cận ra 1610,8 thì phép tính đã bỏ sót phần đếm số center kề.
- `coveredAtBound` phải ra năng lượng bằng cận `zone-capacity` ở cấp 6, 7, 8, 10. Ở cấp 8 nó phải bỏ đúng 4 Wood Refiner và báo mọi vùng phải đầy, còn ở cấp 10 thì giữ mọi refiner. Với cấu hình 6510, nó phải giữ đủ 60 refiner và báo hai vùng Efficient Energy Amp phải đầy; trong 60 refiner đó, 24 refiner cần center của ít nhất hai loại, và 8 refiner cần đủ ba loại. Nếu có refiner thuộc các loại khác nhau nhưng cùng giá trị năng lượng thì `coveredAtBound` chỉ giữ lại những refiner chắc chắn nằm trong vùng amp. Ví dụ có 7 Wood Refiner cấp 5 và 4 Stone Refiner cấp 3, cùng giá trị 30, mà một vùng chỉ chứa được 10 cái, thì nó giữ 6 Wood và 3 Stone.
- `FullZoneFilter` khi chỉ có vùng Efficient Energy Amp phải đầy: cách đặt amp của bố cục 32 center (cấu hình 6510) phải qua được bộ lọc khi giới hạn là 32 center. Mức lãng phí tính bằng 4 x số center trừ tổng số loại center mà các refiner cần, nên với giới hạn đó, mức lãng phí tối đa được phép là 4 x 32 - 92 = 36. Cách đặt có hai vùng Efficient Energy Amp chồng lên nhau thì bộ lọc phải loại.
- `minimizeCenters` phải gộp center của hai Wood Refiner cách nhau một ô thành một, và giữ nguyên năng lượng của bố cục `packZones` ở cấp 6, 8, 10 mà không thêm center.
- `centerLowerBound` phải ra 11, 20, 23 ở cấp 6, 8, 10; cao hơn là cận sai, vì cận này phải đúng với mọi bố cục có tất cả refiner hoạt động. Bản có thêm tham số năng lượng phải ra 14 ở cấp 6 với 1672, 20 ở cấp 7 với 2182, 27 ở cấp 8 với 4212, 24 ở cấp 10 với 6690 và 31 ở cấu hình 6510. Ở các cấu hình đã qua RA-8 hay RA-15, nó phải ra đúng số center ít nhất ghi trong `docs/min-centers.md`. Khi năng lượng thấp hơn các mức này, nó phải ra đúng bằng bản không có tham số năng lượng.
- Chạy `reduceCenters` trên bố cục `packZones` ở cấp 6, 7, 8, 10 thì mọi refiner vẫn phải hoạt động, năng lượng không giảm, và số center không nhiều hơn kết quả của `minimizeCenters`. Nó phải ra đúng 14 center ở cấp 6, 20 ở cấp 7, và ở cấp 10 thì không quá 34 center (số center của kết quả đã lưu trước khi có bước này). Bước này dừng theo số vòng lặp nên kết quả không đổi giữa các lần chạy. Chỉ khi máy quá chậm khiến một lượt chạm giới hạn 15 giây thì kết quả mới phụ thuộc vào tốc độ máy.
- Với cấu hình cấp 10, chạy `reduceCentersAtAmps` trên lưới chữ nhật, amp cố định theo cách đặt `effAmp:0:0 amp:4:2 amp:1:5 amp:-2:8 effAmp:-4:4` và xuất phát từ `denseCenters`, thì phải ra đúng 24 center ở 6690. Cách đặt này không nằm gọn trên bản đồ thật. Ở bản TS, nếu một lượt của `reduceCentersAtAmps` gặp lỗi thật (không phải `Expired`) thì phải huỷ các lượt còn lại và trả lỗi về ngay cho bên gọi.
- `sweepCenters` bản TS (`web/test/Centers.test.ts`): ở mỗi mức số center, liệt kê xong các cách đặt amp thì phải báo tiến độ kèm số cách vừa liệt kê, trước khi sàng bất kỳ cách nào. Test thay lượt sàng bằng một việc trả về null, nên chỉ chạy phần liệt kê. Khi hết giờ giữa lúc liệt kê, lúc sàng hay lúc chạy đầy đủ, `sweepCenters` phải huỷ việc đang chạy và trả về ngay khi vừa hết giờ, kể cả khi việc đó không bao giờ tự xong. Cách đặt amp đang sàng hay đang chạy đầy đủ không được tính là đã thử, còn việc liệt kê bị huỷ thì không được tính là đã xong. Giả sử lượt sàng đã xong, còn lượt chạy đầy đủ ở vòng đầu mới xong 5 trên 16 việc thì hết giờ. Khi chạy tiếp từ trạng thái đã lưu, không được giao lại việc nào đã xong; gộp việc của hai lần chạy lại thì phải ra đúng danh sách việc của một lần chạy liền một mạch.
- `SolverControl` bản TS (`web/test/Solver.test.ts`): huỷ signal của một lời gọi `run` thì việc đó phải bị huỷ và `run` ném `Expired`; signal đã huỷ từ trước thì `run` không giao việc.

## Kiểm tra trên trang

Sửa `Solver.ts` hay `Planner.ts` thì chạy thêm cấu hình mặc định cấp 6, 8, 10 trên trang: kết quả phải có `provenBy`
lần lượt là `zone-capacity`, `zone-capacity` và `ceiling`. Cấu hình 6510 (mô tả ở mục Ca test) phải ra `zone-capacity`
với năng lượng 6510. Cấp 6 và 7 phải ra `centersProven: true` với 14 và 20 center; cấp 8 và 10 cũng vậy, với 27 và
24 center, vì `layouts/` đã có sẵn bố cục đó làm bố cục mồi. Phải xong bước thử cách đặt amp thì lượt chạy mới ghi
`proven` (cờ báo năng lượng đã tối ưu), nên muốn kiểm tra nhanh một cấu hình thì cứ xem `upperBound` đã bằng `energy`
chưa, rồi dừng lượt.

## Bước thử cách đặt amp

Sửa bước thử cách đặt amp thì chạy `.\gradlew.bat experiment --args="centersweep 10"`; riêng cấp 8 thì chạy
`centersweep 8 noreduce` để bước này bắt đầu từ một bố cục còn nhiều center. Cấp 8 phải ra 27 center trong khoảng 5
phút, cấp 10 ra 25 center sau 20 phút.

## Mô hình CP-SAT và bộ lọc số center

Sửa `OffsetBound.kt`, `fixedAmpsBound`, `AmpFilter` hay `FullZoneFilter` thì kiểm tra: với độ lệch (3,3), `offsets`
phải ra đúng 14 ở cấp 6 và 20 ở cấp 7; `sweep` chạy với giới hạn bằng đáp án (`sweep 8 27`, `sweep 10 24`) phải tìm
ra cách đặt amp khả thi, và cách đặt amp của bố cục đã biết phải qua bộ lọc (lệnh tự in dòng kiểm tra này).

## Giao diện

Muốn thử giao diện thì build, rồi chụp bằng Chrome headless với `--timeout`. `--dump-dom` và `--screenshot` chạy ngay
khi trang load xong, nên muốn thử thao tác trên trang thì dựng một trang thử, chép vào `web/dist/`, rồi serve bằng
`vite preview`. Trang thử nhúng `index.html` vào iframe để thao tác bằng JS. Nó nhúng thêm một `<img hidden>` trỏ tới
một server Node chỉ nhận kết nối mà không bao giờ trả lời (`require('http').createServer(()=>{}).listen(<cổng>)`), để
trang không bao giờ load xong. Nhờ vậy Chrome chờ tới `--timeout` rồi mới lấy kết quả. Các thao tác thì hẹn giờ bằng
`setTimeout` ngay khi script chạy, vì sự kiện `onload` của iframe `index.html` không bao giờ xảy ra. Mỗi lần chụp phải dùng một
`--user-data-dir` mới, vì Chrome có thể treo nếu dùng lại thư mục của lần trước.
