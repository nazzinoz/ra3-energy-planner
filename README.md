# RA3 Energy Planner

Server tìm bố cục process center, refiner và amp cho nhiều năng lượng nhất trong căn cứ New R.I của
Reclamation Algorithm 3 (Relaunch Anchor, Arknights). Bố cục nằm trên lưới 31 x 19, đúng kích thước đo
trong game, mỗi công trình chiếm 1 ô. Server chạy liên tục và đẩy tiến độ lên trang web theo thời gian
thực. Bố cục tốt nhất của mỗi cấu hình được lưu thành file JSON để chia sẻ.

## Chạy

Cần JDK 17 trở lên, vì Gradle 9 cần tối thiểu JDK 17; hạ version Gradle thì JDK thấp hơn cũng chạy được.
Gradle và các thư viện (Ktor, kotlinx.serialization) được Gradle wrapper tự tải ở lần chạy đầu.

```
.\gradlew.bat run
```

Trên macOS hay Linux thì chạy `./gradlew run`. Chạy test bằng `.\gradlew.bat test`.

Rồi mở `http://localhost:4317`. Muốn đổi cổng thì đặt biến môi trường `PORT`.

Trên trang, chọn cấp New R.I và màn RA cao nhất đã qua; bảng công trình tự điền số lượng tối đa và cấp
cao nhất mà căn cứ cho phép. Sửa lại cho khớp với căn cứ của bạn rồi bấm "Chạy". Bấm "Tạm dừng" rồi
"Tiếp tục" thì server chạy tiếp đúng chỗ đang duyệt. Bấm "Chạy" lần nữa với cấu hình khác thì lượt cũ
dừng lại, kết quả của nó được lưu trước khi lượt mới bắt đầu.

## Cách tìm

Mỗi lượt có ba giai đoạn. Giai đoạn đầu tính cận theo sức chứa vùng (xem mục bên dưới), rồi tìm một mốc
ban đầu, tức là năng lượng của bố cục tốt nhất tìm được tới lúc đó, theo hai cách: dựng bố cục theo vùng
amp, và chạy simulated annealing 8 lần. Mốc càng cao thì các giai đoạn sau bỏ được càng nhiều nhánh. Nếu
cấu hình đã có kết quả lưu từ trước, kết quả đó cũng được dùng làm mốc. Mốc nào chạm cận thì lượt chạy kết
thúc ngay, kết quả được đánh dấu là tối ưu.

Bước dựng bố cục xếp vùng của các amp sát nhau mà không chồng lên nhau, quanh mỗi vùng có một vòng ô ngay
bên ngoài để làm center. Nó chia amp thành từng nhóm cùng hệ số và xếp nhóm hệ số cao trước, để refiner có
năng lượng gốc cao vào vùng của amp hệ số cao. Trong mỗi nhóm, nó thử lấp đầy các vùng bằng những refiner có
năng lượng gốc cao nhất còn lại. Trước hết nó chia số refiner đó cho từng vùng, đếm theo loại center mỗi
refiner cần. Với mỗi vùng, nó thử các cách chọn ô làm center (bỏ qua những cách chỉ khác nhau qua phép xoay
hay lật), chọn loại cho từng center, rồi mới ghép refiner vào những ô còn lại. Không lấp đầy được thì nó
quay về quay lui theo từng ô, vùng nhỏ trước, vì vùng lớn còn nhiều chỗ nên dễ nhận phần còn lại. Refiner
không còn chỗ trong vùng nào thì được đặt ra ngoài, mỗi cái kèm những center nó cần. Cả hai cách đều có giới
hạn số nút, nên bước này có thể không tìm ra cách xếp chạm cận, dù thật ra có cách xếp như vậy.

Giai đoạn hai tính cận chia kho theo vùng. Giai đoạn này chỉ chạy khi mọi amp cùng loại, cùng cấp, và
chạy tối đa 2 phút. Cách tính có ở mục "Cận chia kho theo vùng" bên dưới. Nếu mốc chạm cận này thì lượt chạy kết thúc
luôn, kết quả được đánh dấu là tối ưu.

Giai đoạn cuối duyệt theo phương pháp sinh, tức là sinh lần lượt từng bố cục. Bộ duyệt đi qua từng
ô, hết hàng này sang hàng kia, trong mỗi hàng thì đi từ cột đầu tới cột cuối. Ở mỗi ô, nó thử đặt từng loại
refiner hay amp còn lại, hoặc để ô đó trống; ô trống là chỗ đặt được process center. Tới cuối mỗi nhánh
mới chọn loại cho từng center. Hàng và cột ngoài cùng của lưới chỉ dành cho center, phần còn lại gọi là
lưới bên trong. Bộ duyệt bỏ qua bốn loại nhánh:

- Những bố cục chỉ là bản dời đi của nhau: chỉ giữ bố cục có công trình ở hàng đầu và có công trình ở cột đầu của lưới bên trong.
- Những bố cục mà xoay hoặc lật cái này thì ra cái kia (có 8 cách xoay, lật): mỗi nhóm như vậy chỉ đánh giá một bố cục.
- Nhánh chắc chắn không vượt được mốc: lấy mức trần (xem định nghĩa ở dưới) trừ đi phần năng lượng chắc chắn đã mất mà vẫn không cao hơn mốc. Phần chắc chắn mất là phần của những refiner mà bộ duyệt đã chốt hết các ô xung quanh, nhưng không có amp mạnh nhất nào phủ tới.
- Nhánh có refiner không còn đủ ô kề trống cho các loại center nó cần.

Trang hiển thị bố cục thứ k trên tổng số N, kèm phần trăm cây đã duyệt xong. N là số cách đặt toàn bộ
refiner và amp vào lưới bên trong, chưa bỏ nhánh nào. Mỗi nhánh bị bỏ qua được tính là đã xong, nên k
nhảy cả đoạn. Với cấu hình lớn, N cỡ 10^80 trở lên. Bộ duyệt chạy song song trên mọi nhân CPU, nhưng N
lớn tới mức không bao giờ duyệt hết được.

Trước khi gửi lên trang và lưu ra file, mỗi bố cục tốt nhất mới được giảm số center. Bước cơ bản giữ nguyên
chỗ của refiner và amp, chọn lại center sao cho refiner nào cũng vẫn đủ loại center nó cần, với số center ít
nhất. Năng lượng vì thế không đổi. Bước này chia refiner thành từng cụm không chung ô trống kề nào rồi giải mỗi
cụm bằng nhánh cận, có giới hạn số nút; hết giới hạn thì giữ cách tốt nhất đã tìm được, không bao giờ nhiều
center hơn bố cục gốc. Số center ra ở đây chỉ ít nhất với chỗ đặt refiner sẵn có.

Bố cục từ kết quả đã lưu, từ bước dựng theo vùng amp và từ simulated annealing còn qua thêm một bước dời
refiner (`CenterReduce.kt`). Bước này chạy simulated annealing bắt đầu từ chính bố cục đó, dời và đổi chỗ
refiner, amp, center, rồi bổ sung center cho refiner vừa bị tắt và bỏ center không còn ai cần. Năng lượng
được phép tụt tạm thời, nhưng chỉ bố cục có năng lượng không thấp hơn bố cục ban đầu mới được nhận làm kết
quả. Bước này chạy 8 lượt song song, mỗi lượt tối đa 8 giây. Với cấu hình mặc định, nó đưa bố cục dựng theo
vùng amp từ 63 xuống khoảng 32 center ở cấp 10, từ 52 xuống khoảng 36 ở cấp 8. Bố cục từ bộ duyệt có thể
tới dồn dập nên chỉ qua bước cơ bản.

Số center có một cận dưới đơn giản. Mỗi center chỉ có 4 ô kề, nên kích hoạt được tối đa 4 refiner. Vì vậy,
muốn mọi refiner đều hoạt động thì với mỗi loại center, bố cục cần ít nhất bằng số refiner cần loại đó chia 4,
làm tròn lên. Cộng ba loại lại là ra cận. Cấu hình mặc định cấp 6, 8, 10 có cận lần lượt là 11, 20, 23,
trong khi bố cục tìm được cần nhiều hơn hẳn (16 center ở cấp 6). Cận này lỏng; mục "Số center ít nhất" ở
dưới chứng minh cấp 6 cần đúng 14 center.

Server ghi kết quả mới đè lên kết quả đã lưu khi năng lượng cao hơn. Năng lượng bằng nhau thì server giữ bố
cục nào cần ít center hơn.

Mức trần là năng lượng khi mọi refiner đều hoạt động và được nhân hệ số amp lớn nhất; không bố cục nào
vượt được mức này. Có bốn cách để một kết quả được đánh dấu là tối ưu: năng lượng chạm mức trần, như ở
cấp 10; năng lượng chạm cận theo sức chứa vùng, như ở cấp 6 và cấp 8; năng lượng chạm cận chia kho theo
vùng; hoặc bộ duyệt duyệt hết cây. Cấu hình nào chưa chứng minh được thì trang ghi rõ năng lượng hiện tại
còn cách cận trên bao nhiêu.

## Cận theo sức chứa vùng

Trong mục này, "năng lượng gốc" của refiner là năng lượng khi chưa nhân hệ số amp. Gán mỗi refiner được phủ
cho amp có hệ số lớn nhất trong các amp phủ nó. Khi đó năng lượng của bố cục bằng tổng năng lượng gốc,
cộng thêm phần của từng amp: lấy tổng năng lượng gốc của các refiner gán cho amp đó nhân với (hệ số - 1).

Xét riêng một amp. Các refiner gán cho nó nằm trong vùng hình thoi quanh nó, và refiner nào cũng cần ít
nhất một center kề. Giả sử trong vùng, ô nào không đặt refiner thì đều là center, trừ ô amp ở giữa, và cả
vòng ô sát bên ngoài vùng cũng là center. Như vậy điều kiện này chỉ có thể dễ thoả hơn thực tế chứ không khó
hơn được. Với điều kiện dễ hơn đó, vùng đặt được tối đa bao nhiêu refiner thì số đó gọi là sức chứa của
vùng. Sức chứa chỉ phụ
thuộc bán kính, và bộ tính cận tìm nó bằng cách duyệt hết mọi cách chọn ô. Vùng bán kính 2 (Energy Amp)
chứa tối đa 10 refiner, vùng bán kính 3 (Efficient Energy Amp) chứa tối đa 20.

Vậy số refiner gán cho mỗi amp không vượt quá sức chứa vùng của nó. Ở cấp 8, ba Energy Amp và một Efficient
Energy Amp đều có hệ số 1,4, nên trong 54 refiner chỉ phủ được tối đa 3 x 10 + 20 = 50 cái. Vậy có ít nhất 4
refiner không được phủ. Thiệt ít nhất là khi 4 cái đó là 4 cái có năng lượng gốc thấp nhất, tức 4 Wood
Refiner, mỗi cái 24. Mức trần là 4250,4,
nên cận trên là 4250,4 - 4 x 24 x 0,4 = 4212.

Chỉ đếm số refiner thì cận lỏng khi vùng phải nhận nhiều refiner cần hai hay ba loại center, vì refiner cần
c loại center thì phải kề ít nhất c center. Lấy vùng bán kính 2 làm ví dụ. Muốn chứa 10 refiner thì trong
vùng chỉ còn 2 ô làm center, hai ô đó phải nằm chéo đối nhau qua ô amp, và 4 ô sát amp thì mỗi ô kề đúng
một center. Vì thế khi vùng chứa đủ 10 refiner thì tối đa chỉ có 6 cái trong đó cần hai loại center. Bộ tính
cận xét thêm điều này. Với mỗi bán kính, nó duyệt mọi cách chọn tập ô center trong vùng (vòng ô sát bên ngoài
vùng vẫn coi là center hết), rồi đếm số ô còn lại kề ít nhất 1, 2 và 3 center. Từ đó nó biết một vùng nhận
được những tổ hợp nào, tức là bao nhiêu refiner cần 1 loại center, bao nhiêu cái cần 2 loại, bao nhiêu cái
cần 3 loại. Một vùng có đặt được các refiner đó hay không chỉ phụ thuộc vào mấy con số này, vì refiner kề
càng nhiều center thì càng dễ đặt.

Sau đó bộ tính cận chia refiner cho các amp sao cho năng lượng lớn nhất, mỗi vùng nhận một tổ hợp mà nó chứa
được. Hai refiner cần cùng số loại center thì đổi chỗ cho nhau giữa hai vùng được, đổi xong vùng nào cũng vẫn
chứa nổi. Vì vậy, trong mỗi nhóm refiner cần cùng số loại center, refiner có năng lượng gốc cao hơn luôn được
gán cho amp hệ số cao hơn. Bộ tính cận đi qua các amp từ hệ số cao xuống thấp, và dùng quy hoạch động theo số
refiner mỗi nhóm đã được gán. Năng lượng lớn nhất tìm được là cận trên. Cận này áp dụng được với mọi cấu hình có amp, kể cả khi các amp khác loại hay khác cấp.
Nó chỉ đếm số center kề chứ không xét loại center, nên vẫn có thể cao hơn cận chia kho theo vùng.

## Cận chia kho theo vùng

Mục này nói "năng lượng gốc" của refiner là năng lượng khi chưa nhân hệ số amp. Khi mọi amp giống nhau,
phần năng lượng amp cộng thêm tỉ lệ với tổng năng lượng gốc của các refiner được phủ, nên chỉ cần chặn
tổng đó.

Mỗi refiner được amp phủ thì gán cho một amp phủ nó. Xét riêng một amp: tổng năng lượng gốc của các
refiner gán cho nó không thể cao hơn đáp án tối ưu của bài toán "một vùng amp riêng lẻ". Trong bài đó,
vùng hình thoi quanh amp chỉ chứa refiner hoặc center, còn vòng ô sát bên ngoài hình thoi thì toàn là
center. Bài này dễ hơn thực tế, vì ô nào trong thực tế là refiner của amp khác hay là một amp khác thì ở
đây được coi là center. Các amp lại dùng chung một kho refiner. Vậy tổng năng lượng gốc của các refiner
được phủ không vượt quá đáp án tối ưu của bài toán chia kho refiner cho các vùng, trong đó mỗi vùng được
giải riêng.

Để kiểm tra xem có cách chia nào cho tổng năng lượng gốc vượt ngưỡng T không: nếu có m vùng và tổng vượt
T thì phải có một vùng vượt T/m. Bộ tính cận liệt kê mọi tập refiner mà một vùng chứa được và có tổng năng
lượng gốc trên T/m. Với mỗi tập đó, nó kiểm tra tiếp m - 1 vùng còn lại với phần kho còn lại. Ngưỡng đầu
tiên lấy từ bố cục tốt nhất hiện có. Tìm được cách chia vượt ngưỡng thì nâng ngưỡng lên rồi kiểm tra lại;
không còn cách chia nào vượt thì ngưỡng đó cho ra cận trên. Cách
này cần mọi vùng giống hệt nhau, nên chỉ áp dụng khi mọi amp cùng loại và cùng cấp. Vùng của Efficient
Energy Amp (24 ô) lớn hơn nhiều so với vùng Energy Amp (12 ô), nên có thể hết 2 phút mà chưa xong.

## Số center ít nhất

Với cấu hình mặc định cấp 6 (hai Energy Amp), muốn đạt năng lượng tối ưu 1672 thì cần ít nhất 14 center, và
có bố cục chỉ dùng đúng 14. Chứng minh gồm một phần lập luận trên giấy và một phần giải bằng máy.

Phần lập luận trên giấy. Muốn đạt 1672 thì tổng năng lượng gốc của các refiner được amp phủ phải là 1000.
Mỗi vùng chứa tối đa 10 refiner, và chỉ 20 refiner có năng lượng gốc cao nhất (4 SI, 4 WS, 8 Iron, 4 Stone)
mới cộng lại được 1000, nên mỗi vùng chứa đúng 10 refiner. Khi đó 4 ô sát amp đều là refiner. Giả sử có một
ô sát amp là center. Khi đó trong vùng chỉ còn đúng một ô không phải refiner. Ba ô sát amp còn lại chỉ có thể
kề center ở các ô cách amp 2 bước. Nhưng center ở ô chéo chỉ kề được hai ô sát amp, center ở đầu trục chỉ kề
được một ô, nên một center không đủ cho cả ba ô. Hệ quả là mọi center, trong hay ngoài vùng, đều kề tối đa 2
ô của một vùng.

Cả 12 refiner cần center sắt (8 Iron, 4 SI) đều nằm trong vùng. Nếu hai amp cách nhau hơn 6 bước thì không ô
nào kề được cả hai vùng. Khi đó mỗi center sắt chỉ kích hoạt được tối đa 2 refiner cần sắt, nên phải có ít
nhất 6 center sắt. Với gỗ và đá, mỗi loại có 16 refiner cần tới, nên mỗi loại cần ít nhất 4 center. Cộng lại
là ít nhất 14.

Phần giải bằng máy xét các độ lệch còn lại giữa hai amp, tức là khi hai amp cách nhau từ 1 tới 6 bước. Bỏ
những độ lệch chỉ khác nhau qua phép xoay hay lật thì còn 15 trường hợp. Mô hình CP-SAT ở
`src/experiments/kotlin/ra3/experiments/OffsetBound.kt` giữ cố định hai amp và chỉ xét từng ô trong phần các
ô cách một amp không quá 4 bước. Amp không nhân năng lượng của refiner ở xa hơn, nên mô hình không xét từng
refiner đó mà chỉ đếm gộp theo số refiner mỗi center kích hoạt được. Center nằm ngoài phần xét từng ô kề tối
đa 4 refiner. Center nằm ở mép phần đó thì số refiner bên ngoài mà nó kề được tối đa bằng số cạnh của nó quay
ra ngoài.

Bố cục thật nào trên lưới mà hai amp lệch nhau như vậy cũng là một lời giải của mô hình, với cùng số center,
vì cạnh lưới chỉ làm mất ô kề chứ không thêm ô kề. Do đó giá trị tối ưu của mô hình là một cận dưới. Kết quả:
hai amp cách nhau 1 tới 4 bước (hai vùng chồng nhau) thì không đạt được 1672; cách 5 bước thì cần ít nhất 16
center; cách 6 bước thì cần ít nhất lần lượt 16, 16, 15, 14 center với các độ lệch (6,0), (5,1), (4,2),
(3,3). Nới phần xét từng ô lên 5 bước thì không số nào đổi. Chạy lại bằng
`.\gradlew.bat experiment --args="offsets 6 1672 4 120 6"`.

Bố cục 14 center có thật. `.\gradlew.bat experiment --args="free 6 1672 16 14 600"` cho CP-SAT tìm bố cục ít
center nhất, với amp đặt tự do trong một khung 16 x 14 ô, in ra bố cục rồi kiểm tra lại bằng
`evaluateLayout`. Lệnh này chạy lâu và tốn nhiều RAM, nên chạy nó trong một cửa sổ terminal riêng. Bố cục nó
tìm ra có hai amp lệch nhau (3,3). Solver của server chưa dựng được bố cục như vậy, nên kết quả đã lưu vẫn
dùng 16 center.

Mô hình theo độ lệch chỉ viết cho cấu hình có đúng 2 amp, còn lập luận cho trường hợp hai amp cách xa dùng
đặc điểm riêng của cấp 6. Cấp 8 và cấp 10 lần lượt có 4 và 5 amp, nên chưa có chứng minh.

## Kết quả lưu ra file

Mỗi cấu hình có một file `results/<khoá>.json`. Khoá ghép từ số lượng và cấp của từng công trình, ví dụ
`wood-12x5_stone-12x5_..._effAmp-2x5`. Cấp căn cứ không thuộc khoá, vì nó không làm bài toán khác đi.

File được ghi mỗi khi tìm ra bố cục tốt hơn, khi tạm dừng, khi dừng và khi lượt chạy xong. Kết quả có
năng lượng thấp hơn không bao giờ ghi đè lên kết quả đã lưu. Mỗi lượt chạy duyệt lại từ đầu, nên số nút
và k/N trong file là của lượt gần nhất.

Mỗi file chứa bố cục (`layout`), bản vẽ bằng chữ để dán vào tin nhắn (`layoutText`), năng lượng, mức
trần (`ceiling`), cận trên tốt nhất (`upperBound`) và nguồn của nó (`upperBoundSource`), `proven` và
`provenBy`, cùng các giả định của mô hình. `provenBy` là `ceiling` nếu chạm mức trần, `zone-capacity` nếu
chạm cận theo sức chứa vùng, `zone-split` nếu chạm cận chia kho theo vùng, `exhaustive` nếu đã duyệt hết. Khi chia sẻ thì lọc lấy những file có
`proven: true`. File còn ghi số center của bố cục (`centers`), cận dưới cho số center (`centersLowerBound`),
và `centersProven` là `true` khi mọi refiner hoạt động và số center bằng cận dưới.

## Mô hình

Một refiner chỉ hoạt động khi 4 ô kề cạnh nó có đủ các loại process center mà nó cần. Mỗi process center
kích hoạt được tất cả refiner nằm kề nó. Energy Amp tác dụng lên các ô cách nó không quá 2 bước đi ngang
dọc, Efficient Energy Amp là 3 bước. Cả hai loại amp đều nhân năng lượng của refiner trong vùng lên 1,2;
1,25; 1,3; 1,4 hoặc 1,5 lần, ứng với cấp 1 tới 5. Refiner nằm trong vùng của nhiều amp chỉ lấy hệ số lớn
nhất.

Có hai quy tắc data game không ghi: một center dùng chung cho mọi refiner kề nó, và hệ số amp không cộng
dồn. Cả hai đã được kiểm tra trong game. Nếu game chạy khác thì phải sửa `evaluateLayout`
trong `Model.kt` và các hàm tính hệ số trong `Anneal.kt`, `Search.kt`, `ZoneBound.kt`, `ZonePack.kt` (thư
mục `src/main/kotlin/ra3/`).

## Nguồn số liệu

Số liệu lấy từ data bản CN của Arknights trong repo
[Kengxxiao/ArknightsGameData](https://github.com/Kengxxiao/ArknightsGameData), phần `sandbox_2`.
Giá, số lượng tối đa được đặt và điều kiện nâng cấp nằm ở `sandbox_perm_table.json`. Năng lượng và hệ
số amp nằm ở `skill_table.json`, còn phạm vi nằm ở `range_table.json`. Tên công trình lấy theo bản
Global trong repo [ArknightsAssets/ArknightsGamedata](https://github.com/ArknightsAssets/ArknightsGamedata).
Tất cả nằm trong hằng `BUILDINGS` ở `src/main/kotlin/ra3/Model.kt`.
