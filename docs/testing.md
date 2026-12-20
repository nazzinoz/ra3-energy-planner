# Kiểm tra

Chạy `.\gradlew.bat test` (macOS hay Linux thì `./gradlew test`) và `npm --prefix web test`. Hai bộ test này chạy
nặng: khi máy bận, lượt anneal có thể chạm giới hạn thời gian, lúc đó test fail vì số center không khớp.

## Ca test

Bộ test kiểm tra những ca sau; ca nào cho kết quả khác với kết quả ghi ở đây thì có lỗi:

- Ca nhỏ gồm 3 Wood Refiner cấp 1 và 1 Energy Amp cấp 1: gọi `Search(...).run()` không kèm mốc năng lượng thì phải duyệt hết, ra k/N bằng 1 và năng lượng bằng 54, dù chạy tuần tự hay song song. Ca 6 Wood-Stone Refiner cấp 1 và 1 Energy Amp cấp 1 cũng vậy, phải ra 273,6.
- Khi chạy song song, nếu `onTick` ném lỗi ở một nhánh thì phải dừng mọi nhánh rồi trả lỗi về cho bên gọi `run()`.
- Cấu hình mặc định của căn cứ cấp 6, không lấy kết quả đã lưu làm mốc: anneal phải ra 1672, và cận `zone-split` (cận chia các refiner cho các vùng, xem `docs/bounds.md`) cũng phải bằng 1672.
- Cấu hình mặc định của căn cứ cấp 10: anneal phải chạm mức trần 6690.
- Sức chứa vùng bán kính 2 và 3 phải là 10 và 20. Cận `zone-capacity` phải ra 54 ở ca nhỏ, 1672 ở cấp 6, 4212 ở cấp 8 và 6690 ở cấp 10; cận nào thấp hơn đáp án đã biết là cận sai.
- Bốn bản đồ trong `BOARDS` phải có lần lượt 139, 255, 370 và 478 ô đặt được; mọi ô đặt được trên bản đồ trước cũng phải đặt được trên bản đồ sau. `fitToBoard` phải dời được bố cục vào các ô đặt được mà vẫn giữ nguyên năng lượng.
- `FixtureTest` (bản Kotlin) và `web/test/*.test.ts` (bản TS, lệnh `npm --prefix web test`) chạy cùng một bộ fixture. Với mọi ca trong `fixtures/model.json`, bản Kotlin và bản TS phải cho cùng kết quả khi chuẩn hoá, kiểm tra đầu vào (kể cả mã lỗi và số liệu kèm theo), đánh giá bố cục, vẽ bố cục bằng chữ và chạy `fitToBoard`. Với `fixtures/solver.json` cũng vậy. File đó kiểm tra sức chứa vùng, và kiểm tra cả cận `zone-capacity` lẫn `packZones` ở đúng những cấu hình đã kể trong danh sách này. Nó còn kiểm tra `coveredAtBound`, `centerLowerBound`, `minimizeCenters`, `canonicalKey`, số cách đặt amp mà `AmpConfigEnumerator` liệt kê, và các cách đó gom lại được bao nhiêu dạng chuẩn. Nó cũng chạy `AmpFilter` và `FullZoneFilter` trên cách đặt amp của các bố cục đã biết. Phần test fixture còn kiểm tra từng file trong `layouts/`. Mỗi file phải có ít nhất một bố cục, các bố cục không được trùng nhau, và bộ công trình phải khớp với cấu hình mặc định ở màn RA ghi trong trường `stage`. File nào không có `stage` thì lấy màn RA thấp nhất mà cấp căn cứ của file đó đòi hỏi, rồi so với cấu hình mặc định ở màn đó. Khi đánh giá lại, mỗi bố cục trong file phải ra đúng năng lượng và số center đã ghi, nằm gọn trên bản đồ, và mọi refiner đều hoạt động.
- Bản TS (`web/test/Solver.test.ts`, `web/test/Centers.test.ts`) kiểm tra lại anneal, cận `zone-split`, bộ duyệt, `minimizeCenters`, `reduceCenters` và `reduceCentersAtAmps` theo các ca trong danh sách này. Riêng bộ duyệt thì không chạy lại phần chạy song song. Test chạy các lượt anneal và giảm center trên một nhóm `worker_threads` (`web/test/pool.ts`) có số worker bằng số luồng CPU.
- `runSolver` bản TS (`web/test/Solver.test.ts`): ca nhỏ gồm 3 Wood Refiner cấp 1 và 1 Energy Amp cấp 1 phải kết thúc với trạng thái `done`, `provenBy: "ceiling"` và năng lượng 54. Cũng ca đó, nếu lượt chạy nhận cận đã biết (`knownBound`) bằng 50, thấp hơn đáp án, thì lượt phải bỏ cận đó và vẫn kết thúc như trên. Một test khác bỏ cận `zone-capacity`, cận `zone-split` và `packZones`, cho anneal chạy 0 vòng, để chỉ bộ duyệt chạm được mức trần; khi đó lượt có bật bước thử cách đặt amp chỉ được báo `done` một lần. Vẫn ca nhỏ đó, nếu bộ duyệt báo đã duyệt hết mà lượt chưa nhận bố cục nào, hoặc nếu bộ duyệt báo đã gặp năng lượng cao hơn năng lượng lượt đã nhận, thì lượt phải báo `error` chứ không báo `done`. Nếu hai mức năng lượng đó chỉ lệch nhau do làm tròn (dưới 1e-6) thì lượt chạy vẫn phải báo `done`, và `provenBy` là `exhaustive`. Nếu bộ duyệt đã duyệt hết mà số center vẫn lớn hơn cận dưới thì lượt chạy phải gửi cận `exhaustive`, chạy bước thử cách đặt amp, rồi mới báo `done`. Chạy cấu hình mặc định của căn cứ cấp 6, 8, 10 mà lấy bố cục mẫu đầu tiên làm bố cục mồi thì lượt chạy phải nhận luôn bố cục đó và báo `done`, không giảm center và không chạy bước nào khác. Nếu thêm một center vào bố cục mẫu cấp 6 rồi mới lấy làm bố cục mồi thì lượt chạy vẫn phải chạy bước giảm center. Với cấu hình mặc định của căn cứ cấp 6, test bỏ cận `zone-capacity` và truyền vào cận đã biết là 1672. Lượt phải dừng ở 1672 với `provenBy` là nguồn của cận đó, và dừng trước khi tính cận `zone-split`. Với cấu hình mặc định của căn cứ cấp 6, tạm dừng thì phải huỷ mọi việc đang chạy, không gửi message mới, và `now()` phải giữ nguyên giá trị; tiếp tục thì giao việc lại; dừng thì `runSolver` ném `Cancelled`, không còn việc nào chạy và không gửi `done` hay `error`.
- `Planner` và `Storage` bản TS (`web/test/Planner.test.ts`, dùng kho trong bộ nhớ thay cho IndexedDB): Kết quả đã lưu mà năng lượng cao hơn kết quả mới thì `mergeResult` không ghi đè. Cùng năng lượng thì nó giữ bố cục đã lưu nếu số center của bố cục đó không vượt số center của bố cục mới. Trong trường hợp cùng năng lượng này, dù giữ bố cục cũ hay lấy bố cục mới, nó vẫn giữ cờ `proven` của kết quả đã lưu. Kết quả đã lưu có cận trên thấp hơn cận trên của lượt chạy mới thì nó giữ cận đã lưu, trừ khi năng lượng mới vượt cận đó. Lượt chưa có `proven` mà chạm đúng cận đã lưu thì nó ghi `proven: true`, với `provenBy` là nguồn của cận đó. Lượt chưa báo xong mà năng lượng đã chạm cận trên của chính lượt đó thì nó cũng ghi `proven: true`, với `provenBy` là nguồn của cận đó. Lượt mới (`newRunState`) lấy cận của kết quả đã lưu kể cả khi kết quả đó chưa có `proven`, trừ khi cận thấp hơn năng lượng đã lưu. Kết quả đã lưu mà bố cục không đọc được thì `trusted` coi như chưa có kết quả nào. `saveLayout` ghi bố cục mà user đã dời, xoay hay lật trên trang, và giữ nguyên năng lượng, số center và `proven` của kết quả đã lưu. `saveLayout` cũng phải ghi được một bố cục mẫu khác lấy từ `layouts/` (`sampleLayouts`), miễn là cùng cấu hình. Nếu bố cục có công trình nằm trên ô không đặt được, có ô bị chồng (hai thứ bất kỳ, công trình hay center, nằm chung một ô), hoặc có số center khác kết quả đã lưu, thì `saveLayout` từ chối và không ghi gì. Khi một lần ghi làm tổng dung lượng vượt 50 MB, `Storage` xoá lượt chạy dở cũ nhất trước. `Storage` không bao giờ tự xoá kết quả. Nếu tính ra rằng xoá hết lượt chạy dở vẫn không đủ chỗ thì `Storage` ném `StorageFull` ngay và không xoá lượt nào. Khi ghi đè một mục thì không tính dung lượng cũ của mục đó. Khi nhập kết quả, năng lượng được tính lại. Cờ `proven` chỉ được giữ khi năng lượng trong file khớp, file có `provenBy`, và cận trên trong file nằm giữa năng lượng tính lại và mức trần; thiếu một trong ba điều đó thì cả cờ `proven` lẫn cận trên trong file đều bị bỏ. File không phải JSON thì `importResults` ném `import-not-json`. Bố cục sai bộ công trình, nằm ngoài bản đồ hay có ô bị chồng thì bị bỏ qua. Nếu kết quả đã lưu có cận trên thấp hơn cận trên trong file thì nhập xong vẫn giữ cận trên đã lưu. File kết quả không có trường màn RA. Dù vậy, kết quả cấp 6 đã qua RA-15 vẫn phải nhập được. `Planner.start` từ chối bố cục mồi có ô bị chồng. Chạy cấu hình mặc định của căn cứ cấp 10 khi chưa có kết quả đã lưu thì lượt chạy phải lấy bố cục trong `layouts/` và ra 24 center ở năng lượng 6690. Một test khác chạy ca nhỏ gồm 3 Wood Refiner cấp 1 và 1 Energy Amp cấp 1, bỏ cận `zone-capacity`, cận `zone-split` và `packZones`, cho anneal chạy 0 vòng, và cho bộ duyệt báo là đã duyệt hết. Như vậy lượt chạy xong là nhờ duyệt hết cây, trong khi năng lượng vẫn dưới mức trần. Kết quả ghi ra phải có cận trên bằng năng lượng, `gap` bằng 0, còn `provenBy` và `upperBoundSource` đều là `exhaustive`. Nếu duyệt hết rồi mà bước thử cách đặt amp còn đang chạy thì kết quả đã lưu phải có sẵn các giá trị đó, kèm số node và vị trí k/N của bộ duyệt. Tạm dừng thì ghi bố cục tốt nhất. Nếu đang có một lượt tạm dừng mà bắt đầu lượt mới với cấu hình lỗi thì `Planner` phải từ chối cấu hình mới và giữ nguyên lượt đang tạm dừng. Lượt chạy vẫn dừng được kể cả khi đang tạm dừng.
- `sampleLayouts` (`web/test/Planner.test.ts`): cấu hình mặc định của mọi cấp căn cứ từ 2 tới 12 đều phải có bố cục mẫu, và bố cục mẫu đầu tiên của mỗi cấp phải nằm gọn trên bản đồ. Chọn cấp căn cứ nào thì trang hiện sẵn bố cục mẫu đầu tiên của cấp đó.
- `Planner.saveShared` (`web/test/Planner.test.ts`) lưu bố cục mở từ link chia sẻ. Chưa có kết quả thì nó ghi kết quả mới với năng lượng tính lại và `proven: false`. Cùng năng lượng mà ít center hơn kết quả đã lưu thì nó thay kết quả, giữ cờ `proven` và giữ cận trên của kết quả đã lưu. Cùng năng lượng, cùng số center thì nó chỉ thay bố cục. Kết quả đã lưu tốt hơn thì nó ném `share-saved-better` và không ghi gì. Bố cục có ô bị chồng thì nó ném `layout-overlap`. Kết quả đã lưu chưa có `proven` mà bố cục chia sẻ chạm cận trên đã lưu thì nó ghi `proven: true`, với `provenBy` là nguồn của cận đó. Kết quả đã lưu mà có ô bị chồng thì nó coi như chưa có kết quả.
- `errorText` (`web/test/I18n.test.ts`) phải ra đúng câu báo lỗi ở cả tiếng Việt lẫn tiếng Anh: `input-invalid` kèm nhiều lỗi cấu hình thì mỗi lỗi một dòng, `layout-missing-int` thì điền tên trường vào `{key}`, còn `StorageFull` thì ghi dung lượng theo cách viết số của ngôn ngữ đó.
- `parseTheme` (`web/test/Theme.test.ts`): localStorage không có giá trị, hoặc có mà không phải `light` hay `dark`, thì trả về chế độ theo hệ thống.
- `ShareLink.ts` (`web/test/ShareLink.test.ts`): lấy bố cục mẫu của ba ca là cấp 6, cấp 6 đã qua RA-15, và cấp 10. Mã hoá rồi đọc lại thì phải ra đúng bố cục, đúng khoá kết quả, và màn RA phải là màn thấp nhất mà cấu hình cần. Link của bố cục cấp 10 phải ngắn hơn 600 ký tự. Hash không có tiền tố `#layout=` thì trả về null. Link hỏng (sai base64, thiếu byte, thừa byte, sai version, cấp căn cứ ngoài khoảng 2 tới 12) thì ném `share-link-invalid`.
- `Transform.ts` (`web/test/Transform.test.ts`): xoay trái, xoay phải, lật ngang hay lật dọc thì năng lượng và số center đều giữ nguyên. Ca này thử trên một bố cục nhỏ và trên bố cục cấp 8 lấy từ `layouts/`. Xoay hay lật thì tâm khung bao gần như giữ nguyên, chỉ lệch tối đa nửa ô. Xoay phải rồi xoay trái, xoay bốn lần hay lật hai lần thì về đúng bố cục cũ, kể cả khi khung bao có một chiều chẵn một chiều lẻ. Dời hay xoay ra ngoài lưới vẫn được, chỉ khi bố cục không còn ô nào nằm trong lưới thì mới trả về null.
- `packZones` phải dựng được bố cục hợp lệ, nằm gọn trên bản đồ của cấp căn cứ, ra đúng 1672, 4212, 6690 ở cấp 6, 8, 10, và 6510 ở cấu hình 6510. Cấu hình 6510 là căn cứ cấp 10 với số lượng refiner tối đa, thêm 3 Energy Amp cấp 2 và 2 Efficient Energy Amp cấp 5.
- Với cấu hình có nhiều công trình cùng loại nhưng khác cấp (8 Wood Refiner cấp 2, 6 Wood Refiner cấp 5, 4 Stone Refiner cấp 3, một Energy Amp cấp 1 và một Energy Amp cấp 5), cận `zone-capacity` và `packZones` phải ra 622,8. `normalizeInput` phải gộp các dòng cùng loại cùng cấp. Với cấu hình mà mỗi loại công trình chỉ có mặt ở một cấp, khoá bộ công trình phải có dạng `wood-3x1_amp-1x1` để các mục trong `PROVEN_CENTER_BOUNDS` vẫn khớp. Thiếu màn RA thì lấy `defaultStage`.
- `validateInput` phải nhận cấu hình mặc định ở mọi cấp căn cứ từ 2 tới 12, tức là mọi công trình đã mở với số lượng và cấp tối đa. Nó phải chặn màn RA thấp hơn `defaultStage` (chỉ báo đúng lỗi đó), công trình chưa mở, tổng số lượng một loại vượt giới hạn (tính chung mọi cấp), và cấp vượt cấp tối đa của căn cứ.
- Với cấu hình có hai amp cùng bán kính nhưng khác hệ số, cận `zone-capacity` và `packZones` phải ra 1608,4. Cấu hình đó là căn cứ cấp 6 có 8 Wood Refiner cấp 2, 4 Wood Refiner cấp 3, một Energy Amp cấp 1 và một Energy Amp cấp 3, các công trình còn lại để mặc định. Nếu cận ra 1610,8 thì phép tính đã bỏ sót phần đếm số center kề.
- `coveredAtBound` phải ra năng lượng bằng cận `zone-capacity` ở cấp 6, 7, 8, 10. Ở cấp 8 nó phải bỏ đúng 4 Wood Refiner và báo mọi vùng phải đầy, còn ở cấp 10 thì giữ mọi refiner. Với cấu hình 6510, nó phải giữ đủ 60 refiner và báo hai vùng Efficient Energy Amp phải đầy; trong 60 refiner đó, 24 refiner cần center của ít nhất hai loại, và 8 refiner cần đủ ba loại. Nếu có refiner thuộc các loại khác nhau nhưng cùng giá trị năng lượng thì `coveredAtBound` chỉ giữ lại những refiner chắc chắn nằm trong vùng amp. Ví dụ có 7 Wood Refiner cấp 5 và 4 Stone Refiner cấp 3, cùng giá trị 30, mà một vùng chỉ chứa được 10 cái, thì nó giữ 6 Wood và 3 Stone.
- `FullZoneFilter` khi chỉ có vùng Efficient Energy Amp phải đầy: cách đặt amp của bố cục 32 center (cấu hình 6510) phải qua được bộ lọc khi giới hạn là 32 center. Mức lãng phí tính bằng 4 x số center, trừ đi một tổng: với mỗi refiner, cộng số loại center mà refiner đó cần. Ở cấu hình 6510, tổng này là 60 + 24 + 8 = 92 (theo số refiner ở mục `coveredAtBound` bên trên), nên với giới hạn 32 center, mức lãng phí tối đa được phép là 4 x 32 - 92 = 36. Cách đặt có hai vùng Efficient Energy Amp chồng lên nhau thì bộ lọc phải loại.
- `minimizeCenters` phải gộp center của hai Wood Refiner cách nhau một ô thành một, và giữ nguyên năng lượng của bố cục `packZones` ở cấp 6, 8, 10 mà không thêm center.
- `centerLowerBound` phải ra 11, 20, 23 ở cấp 6, 8, 10; cao hơn là cận sai, vì cận này phải đúng với mọi bố cục có tất cả refiner hoạt động. Bản có thêm tham số năng lượng phải ra 14 ở cấp 6 với 1672, 20 ở cấp 7 với 2182, 27 ở cấp 8 với 4212, 24 ở cấp 10 với 6690 và 31 ở cấu hình 6510. Ở các cấu hình đã qua RA-8 hay RA-15, nó phải ra đúng số center ít nhất ghi trong `docs/min-centers.md`. Khi năng lượng thấp hơn các mức này, nó phải ra đúng bằng bản không có tham số năng lượng.
- Chạy `reduceCenters` trên bố cục `packZones` ở cấp 6, 7, 8, 10 thì mọi refiner vẫn phải hoạt động, năng lượng không giảm, và số center không nhiều hơn kết quả của `minimizeCenters`. Nó phải ra đúng 14 center ở cấp 6, 20 ở cấp 7, và ở cấp 10 thì không quá 34 center (số center của kết quả đã lưu trước khi có bước này). Bước này dừng theo số vòng lặp nên kết quả không đổi giữa các lần chạy. Chỉ khi máy quá chậm khiến một lượt chạm giới hạn 15 giây thì kết quả mới phụ thuộc vào tốc độ máy.
- Với cấu hình cấp 10, chạy `reduceCentersAtAmps` trên lưới chữ nhật, amp cố định theo cách đặt `effAmp:0:0 amp:4:2 amp:1:5 amp:-2:8 effAmp:-4:4` và xuất phát từ `denseCenters`, thì phải ra đúng 24 center ở 6690. Cách đặt này không nằm gọn trên bản đồ thật. Ở bản TS, nếu một lượt của `reduceCentersAtAmps` gặp lỗi thật (không phải `Expired`) thì phải huỷ các lượt còn lại và trả lỗi về ngay cho bên gọi.
- `sweepCenters` bản TS (`web/test/Centers.test.ts`): ở mỗi mức số center, liệt kê xong các cách đặt amp thì phải báo tiến độ kèm số cách vừa liệt kê, trước khi sàng bất kỳ cách nào. Test thay lượt sàng bằng một việc trả về null, nên chỉ chạy phần liệt kê. Khi hết giờ giữa lúc liệt kê, lúc sàng hay lúc chạy đầy đủ, `sweepCenters` phải huỷ việc đang chạy và trả về ngay khi vừa hết giờ, kể cả khi việc đó không bao giờ tự xong. Cách đặt amp đang sàng hay đang chạy đầy đủ không được tính là đã thử, còn việc liệt kê bị huỷ thì không được tính là đã xong. Giả sử lượt sàng đã xong, còn lượt chạy đầy đủ ở vòng đầu mới xong 5 trên 16 việc thì hết giờ. Khi chạy tiếp từ trạng thái đã lưu, không được giao lại việc nào đã xong; gộp danh sách việc của hai lần chạy lại thì phải ra đúng danh sách việc của một lần chạy liền một mạch.
- `SolverControl` bản TS (`web/test/Solver.test.ts`): huỷ signal của một lời gọi `run` thì việc đó phải bị huỷ và `run` ném `Expired`; signal đã huỷ từ trước thì `run` không giao việc.

## Kiểm tra trên trang

Sửa `Solver.ts` hay `Planner.ts` thì chạy thêm cấu hình mặc định cấp 6, 8, 10 trên trang: kết quả phải có `provenBy`
lần lượt là `zone-capacity`, `zone-capacity` và `ceiling`. Cấu hình 6510 (mô tả ở mục Ca test) phải ra `zone-capacity`
với năng lượng 6510. Cấp 6 và 7 phải ra `centersProven: true` với 14 và 20 center; cấp 8 và 10 cũng vậy, với 27 và
24 center, vì `layouts/` đã có sẵn bố cục đó làm bố cục mồi. Ở cả bốn cấp này, lượt chạy phải dùng ngay bố cục mồi,
không giảm center và không thử cách đặt amp. Phải xong bước thử cách đặt amp thì lượt chạy mới ghi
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
khi trang load xong, nên chưa kịp thao tác gì trên trang. Muốn thử thao tác thì phải giữ cho trang không load xong: dựng
một trang thử, chép vào `web/dist/`, rồi serve bằng `vite preview`. Trang thử nhúng `index.html` vào iframe để thao tác bằng JS. Nó nhúng thêm một `<img hidden>` trỏ tới
một server Node chỉ nhận kết nối mà không bao giờ trả lời (`require('http').createServer(()=>{}).listen(<cổng>)`), để
trang không bao giờ load xong. Nhờ vậy Chrome chờ tới `--timeout` rồi mới lấy kết quả. Các thao tác thì hẹn giờ bằng
`setTimeout` ngay khi script chạy, vì sự kiện `onload` của iframe `index.html` không bao giờ xảy ra. Mỗi lần chụp phải dùng một
`--user-data-dir` mới, vì Chrome có thể treo nếu dùng lại thư mục của lần trước. Chrome headless không cho cửa sổ hẹp
hơn 500px, nên muốn chụp màn hình điện thoại thì đặt chiều rộng của iframe, ví dụ 390px.

Sửa cách xếp trang, thanh công cụ của bàn cờ hay cỡ ô thì chụp lại các ca sau. Muốn có màn hình kết quả đã lưu thì mở
link chia sẻ bố cục cấp 10 rồi bấm "Lưu".

- Ở 1905 x 957, trang chia hai cột và hiện trọn bàn cờ, thanh công cụ và chú thích mà không phải cuộn. Ở 1700 x 760 thì
  ô cỡ 30px, còn khung bàn cờ cuộn dọc. Từ 1536 trở xuống, trang xếp dọc. Ở 390px thì ô cỡ 30px, khung bàn cờ cuộn
  ngang và tự cuộn tới giữa bố cục khi mở kết quả hay link.
- Mới mở trang thì bàn cờ hiện bố cục mẫu cấp 10. Nếu sửa số lượng công trình tới mức không còn bố cục mẫu nào khớp,
  hoặc cấu hình có lỗi (ví dụ cấp 4 với màn RA là 3), thì bàn cờ chỉ còn bản đồ trống.
- Ở 390px, chọn cấp 4 rồi đổi màn RA sang 8 thì bàn cờ tự cuộn tới giữa bố cục mẫu mới.
- Ở 390px, bấm "Chạy" thì trang cuộn tới bàn cờ. Dán một bố cục mồi cùng năng lượng với bố cục mẫu rồi bấm "Chạy" thì
  bàn cờ không được hiện bố cục mẫu.
- Ở 390px, nếu bàn cờ còn bị khuất bên trái hoặc bên phải thì khung mờ dần về phía mép bên đó. Cuộn hết cỡ sang bên
  nào thì bên đó không còn mờ nữa. Bảng kết quả đã lưu và bảng "Dữ liệu đã lưu" cũng phải như vậy. Bảng công trình thì chỉ mờ bên phải, còn
  cột tên công trình được ghim ở bên trái nên luôn hiện rõ khi cuộn ngang. Ở 1905 x 957 thì bàn cờ và bảng công trình
  hiện đủ nên không bên nào bị mờ.
- Màn hình kết quả đã lưu: chuyển sang bố cục mẫu khác thì nút "Lưu" bị khoá còn nút "Huỷ" bấm được. Dời bố cục mẫu đó
  thì nút "Lưu" bấm được. Dời đi rồi dời về đúng chỗ cũ thì nút "Lưu" lại bị khoá. Bấm "Huỷ" thì quay về bố cục đã lưu.
- Chỉ chuyển sang bố cục mẫu khác rồi mở link chia sẻ thì trang mở thẳng link. Đã dời bố cục rồi mới mở link thì trang
  hỏi trước khi bỏ bản nháp.
- Dời bản nháp ra ngoài lưới thì ô giữ nguyên cỡ, bàn cờ nở thêm hàng thêm cột, và khung bàn cờ cuộn được.

Sửa cách vẽ công trình trên bàn cờ (hình, màu, viền, nhãn cấp) hay cỡ ô thì chụp thêm các ca sau ở cả theme sáng lẫn
tối, rồi cắt một vùng của bàn cờ ra phóng to để xem.

- Center tròn, refiner vuông, amp hình mũi tên. Hình nào cũng có viền 1px, cùng màu với đường chia dải trên refiner nhiều
  màu. Mép hình và đường chia dải không nhòe, không răng cưa, và chữ nằm giữa nhãn cấp.
- Ở một cỡ cửa sổ bất kỳ, ví dụ 1800 x 900, các đường gạch chéo trên vùng ô không đặt được công trình vẫn nối liền từ
  ô này sang ô kia.
- Rê chuột lên Energy Amp thì vùng của nó tô màu tím, rê lên Efficient Energy Amp thì tô màu cam đỏ, tức là theo màu
  của amp đó. Trang thử giả lập việc rê chuột bằng cách phát sự kiện `mouseenter` trên ô amp.
- Bấm hay chạm vào một refiner, amp hoặc center thì ô vừa bấm có viền xanh, còn dòng dưới bàn cờ ghi thông tin của
  refiner, amp hay center đó. Bấm vào amp thì vùng của amp cũng được tô màu. Bấm vào ô trống thì bỏ chọn.
  Dời, xoay, lật bố cục hay chuyển sang bố cục khác thì trang cũng tự bỏ chọn.
- Dời bản nháp sao cho có một công trình đè lên ô không đặt được, rồi bấm vào công trình đó thì thấy cả viền xanh lẫn
  viền đỏ.
