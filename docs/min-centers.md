# Số center ít nhất

Kết quả đã biết với cấu hình mặc định: ở năng lượng tối ưu, cấp 6 cần đúng 14 center ở 1672, cấp 7 cần đúng 20 ở 2182,
cấp 8 cần đúng 27 ở 4212 và cấp 10 cần đúng 24 ở 6690, cả trên lưới chữ nhật lẫn bản đồ thật. Cấu hình 6510 (refiner
tối đa ở căn cứ cấp 10, 3 Energy Amp cấp 2, 2 Efficient Energy Amp cấp 5) cần đúng 31 center. Mục cuối ghi số center ít
nhất cho các cấu hình khi người chơi đã qua RA-8 hoặc RA-15. Phần giải bằng máy là
các lệnh trong `src/experiments/kotlin/ra3/experiments/`, dùng OR-Tools CP-SAT, chạy bằng
`.\gradlew.bat experiment --args="..."`.

## Cận dưới đơn giản

Số center có một cận dưới đơn giản. Mỗi center chỉ có 4 ô kề, nên kích hoạt được tối đa 4 refiner. Vì vậy,
muốn mọi refiner đều hoạt động thì loại center nào bố cục cũng cần ít nhất bằng số refiner cần loại đó chia 4,
làm tròn lên. Cộng số center của ba loại lại thì được cận dưới. Cấu hình mặc định cấp 6, 8, 10 có cận lần lượt là 11, 20, 23,
trong khi số center ít nhất thật là 14, 27 và 24. Cận này lỏng; các mục dưới chứng minh các số đó. Trang không chạy
CP-SAT, nên những cận chứng minh riêng ở các mục dưới được ghi tay vào bảng `PROVEN_CENTER_BOUNDS` trong `Centers.kt`
và `Centers.ts`. Mỗi cận ghi kèm khoá cấu hình và mốc năng lượng mà nó áp dụng.

## Hai amp: lệnh offsets

Cấu hình mặc định cấp 6 và cấp 7 đều có hai Energy Amp. Muốn đạt năng lượng tối ưu thì cấp 6 (1672) cần ít
nhất 14 center, cấp 7 (2182) cần ít nhất 20 center. Bước dời refiner và amp (xem [Cách tìm](search.md)) dựng được bố
cục đúng 14 và 20 center, nên đó là số center ít nhất.

Cận dưới này tính bằng máy, giải riêng cho từng độ lệch giữa hai amp. Mô hình CP-SAT ở
`src/experiments/kotlin/ra3/experiments/OffsetBound.kt` giữ cố định hai amp và xét từng ô trong vùng cách một
amp không quá 4 ô, gọi là vùng xét chi tiết. Refiner ở xa hơn thì không được amp nhân năng lượng, nên mô hình
không xét riêng từng refiner đó, mà chỉ đếm mỗi center kích hoạt được bao nhiêu refiner. Center nằm ngoài vùng
xét chi tiết thì kề được tối đa 4 refiner. Center nằm ở mép vùng đó có bao nhiêu cạnh quay ra ngoài thì kề
được tối đa bấy nhiêu refiner bên ngoài.

Bố cục thật nào trên lưới có hai amp lệch nhau như vậy cũng là một lời giải của mô hình, với cùng số center.
Lý do là mép lưới chỉ làm mất ô kề chứ không thêm ô kề. Do đó giá trị tối ưu của mô hình là một cận dưới. Gộp
những độ lệch chỉ khác nhau một phép xoay hay lật thì còn 29 trường hợp hai amp cách nhau từ 1 tới 9 ô. Khi
hai amp cách nhau từ 10 ô trở lên, vùng xét chi tiết của hai amp không chạm nhau, nên mô hình giống hệt nhau
với mọi khoảng cách như vậy, và giải một trường hợp đại diện là đủ. Cách tính này dùng được cho mọi cấu hình có
đúng 2 amp.

Ở cấp 6, hai amp cách nhau 1 tới 4 ô (hai vùng amp chồng nhau) thì không đạt được 1672. Độ lệch (3,3) cần ít
nhất 14 center, (4,2) cần 15. Mọi độ lệch khác, kể cả khi hai amp cách xa, đều cần 16. Nới vùng xét chi tiết
lên 5 ô thì không số nào đổi. Ở cấp 7, cách 1 tới 4 ô thì không đạt được 2182; (3,3) cần ít nhất 20, (4,2)
cần 21, mọi độ lệch khác cần từ 22 trở lên. Chạy lại bằng
`.\gradlew.bat experiment --args="offsets 6 1672 4 120"` (cấp 7 thì `offsets 7 2182 4 120`); dòng in ra cuối
cùng là cận dưới chung cho mọi vị trí của hai amp.

`.\gradlew.bat experiment --args="free 6 1672 16 14 600"` cho CP-SAT tìm bố cục ít center nhất, với amp đặt tự
do trong một khung 16 x 14 ô, in ra bố cục rồi kiểm tra lại bằng `evaluateLayout`. Lệnh này chạy lâu và tốn
nhiều RAM, nên chạy nó trong một cửa sổ terminal riêng. Nó dùng để đối chiếu với bố cục trang tìm ra: ở cấp 6
nó cũng ra 14 center với hai amp lệch nhau (3,3). Cận dưới mà lệnh này báo ra thì không dùng để chứng minh được, vì
khung đã giới hạn chỗ đặt.

## Nhiều amp: lệnh sweep

Cấp 8 (4 amp) và cấp 10 (5 amp) dùng cách khác: duyệt mọi cách đặt amp, loại nhanh phần lớn bằng một bộ lọc, rồi
giải từng cách còn lại bằng CP-SAT với amp cố định (`fixedAmpsBound`). Mô hình CP-SAT cần biết những refiner nào phải nằm trong vùng
amp khi đạt năng lượng tối ưu, và `coveredAtBound` (`ZonePack.kt`) suy ra điều đó từ lập luận của cận sức chứa vùng.
Khi mọi amp cùng hệ số thì năng lượng chỉ phụ thuộc tổng giá trị các refiner được phủ. Bố cục nào chạm cận thì cũng
cho ra một cách chia refiner cho các vùng đạt cận. Vì vậy, xét riêng từng nhóm refiner theo số loại center chúng cần,
số refiner được phủ trong nhóm không ít hơn con số nhỏ nhất trong các cách chia đạt cận. Refiner được phủ cũng luôn là những refiner giá trị cao nhất của nhóm, vì đổi một refiner được phủ lấy
một refiner giá trị cao hơn thì năng lượng vượt cận. Bỏ những refiner không chắc được phủ ra khỏi bài toán thì số
center chỉ có thể giảm, nên cận dưới tính trên phần còn lại vẫn đúng. Ở cấp 10 (6690 là mức trần) mọi refiner đều
được phủ. Ở cấp 8 thì đúng 50 refiner được phủ, bằng tổng sức chứa các vùng, nên vùng nào cũng chứa đúng bằng sức
chứa, và 4 refiner nằm ngoài là 4 Wood Refiner. Khi amp khác hệ số mà năng lượng tối ưu là mức trần thì mọi refiner
phải nằm trong vùng của amp có hệ số lớn nhất, còn các amp kia có thể bỏ ra khỏi bài toán. Năng lượng tối ưu dưới
mức trần thì dùng các lập luận ở mục sau. Cận cũng
yếu đi khi nhiều refiner nằm ngoài vùng, vì center của chúng không được đếm: ở cấp 6 chỉ 20 trong 36 refiner chắc
chắn nằm trong vùng, và cách này chỉ chứng minh được cận dưới 12 center, trong khi `offsets` chứng minh được 14.

Lập luận ở đây dựa vào việc đếm phần lãng phí của các center. Mỗi center có 4 cạnh. Cạnh nào của center mà ô bên
kia không phải refiner cần đúng loại center đó thì tính là lãng phí. Refiner nào kề nhiều hơn một center cùng loại
thì phần center thừa cũng tính là lãng phí. Khi mọi refiner hoạt động thì 4 x (số center) = (tổng số loại center
mà các refiner cần) + (tổng lãng phí). Ở cấp 10, tổng số loại center mà các refiner cần là 92. Vậy có 24 center thì
được lãng phí 4 cạnh, còn 23 center thì không được lãng phí cạnh nào.

Gọi g(c) là số ô kề ô c mà nằm ngoài vùng amp, hoặc chính là ô đặt amp. Center ở c lãng phí ít nhất g(c) cạnh, nên
chỉ những ô có g = 0 mới đặt được center không lãng phí. Từ đó bộ lọc (`AmpFilter.kt`) bỏ một cách đặt amp nếu
không đủ ô có g = 0, nếu không đủ ô cho cả refiner lẫn center, hoặc nếu các "ô xấu" buộc phải lãng phí nhiều hơn
mức cho phép. "Ô xấu" là ô trong vùng không kề ô nào có g = 0, ví dụ đầu nhọn của một vùng Energy Amp không chạm
vùng nào khác. Ở cấp 8, vùng nào đã đầy thì chỉ có vài cách chọn những ô không đặt refiner (2 cách với vùng bán
kính 2, 7 cách với vùng bán kính 3). Vì vậy tập ô đặt refiner gần như cố định, và bộ lọc thứ hai
(`FullZoneFilter.kt`) tính được cận dưới của phần lãng phí chặt hơn nhiều.

`AmpConfigs.kt` liệt kê các cách đặt amp theo vị trí tương đối, mỗi cách đúng một lần. Nếu hai amp cách nhau hơn
r1 + r2 + 2 bước (r1, r2 là bán kính vùng của hai amp) thì không có ô nào kề được vùng của cả hai. Khi đó bài toán
tách thành hai bài riêng, và khoảng cách cụ thể không quan trọng, nên những nhóm amp như vậy cứ đặt cách xa nhau.
Bố cục thật trên lưới 31 x 19 nào cũng là một lời giải trên mặt phẳng, nên cận tính trên mặt phẳng là cận dưới.
`AmpFilter`, `FullZoneFilter` và `AmpConfigs` có bản TS vì trang cũng dùng chúng để chọn ra những cách đặt amp
nên thử trước (`CenterSweep`), nhưng trang không dựa vào chúng để chứng minh gì.

Ở cấp 10 có 205.698.756 cách đặt 5 amp liền thành một nhóm, cộng thêm các cách tách thành nhiều nhóm. Qua bộ lọc
thì còn 10.376 cách. CP-SAT cho thấy 10.373 cách không đạt được 24 center, 3 cách còn lại đạt đúng 24 nhưng không
giảm xuống được 23. Vậy trên lưới chữ nhật, cấp 10 cần đúng 24 center. Trên bản đồ thật thì 24 vẫn là cận dưới, nhưng
cả 3 cách đặt đó đều không nằm gọn được: đặt thế nào cũng có ô bị chặn trong vùng amp hoặc ở vành ngoài. Hai trong
ba cách đặt được lên bản đồ với vùng amp nằm trọn trên ô đặt được, chỉ vướng ô bị chặn ở vành ngoài. Giữ amp đứng yên
ở một vị trí của cách thứ ba rồi chạy simulated annealing thì ra bố cục 24 center. Bố cục đó do lệnh `ampreduce ... board`
tìm ra, với amp đứng yên ở `effAmp:25:11 amp:22:7 amp:19:4 amp:23:3 effAmp:27:6`, rồi được ghi vào `layouts/`; chạy
từ đầu không có bố cục mồi thì chỉ ra 25. Vậy trên bản đồ thật cấp 10 cũng cần
đúng 24 center. Ở cấp 8 có 816.864 cách đặt 4 amp liền thành một nhóm. Với giới hạn
26 center thì chỉ 2 cách đặt amp qua được bộ lọc, và cả hai đều không khả thi, nên cấp 8 cần đúng 27 center. Chạy lại bằng
`.\gradlew.bat experiment --args="sweep 10 24 60 2 8"` (cấp 8 thì `sweep 8 26 60 2 8`). Với cấu hình tự đặt thì thay
đối số cấp căn cứ bằng đường dẫn tới một file JSON chứa một kết quả xuất từ trang; lệnh dừng nếu năng lượng trong file khác cận mà
`coveredAtBound` dùng. Danh sách các cách đặt amp qua bộ
lọc và kết quả từng cách được ghi vào `.local/`, nên chạy lại sau khi bị dừng thì không phải giải lại từ đầu. Để
chắc chắn quy trình không "chứng minh" bừa, chạy với giới hạn bằng đáp án (`sweep 8 27 ...`) thì phải ra cách khả
thi.

## Amp khác hệ số, năng lượng dưới mức trần

Khi amp khác hệ số và năng lượng tối ưu B thấp hơn mức trần thì `coveredAtBound` dùng ba lập luận khác. Lấy ví dụ
cấu hình 6510: refiner tối đa ở căn cứ cấp 10, 3 Energy Amp cấp 2, 2 Efficient Energy Amp cấp 5.

Lập luận thứ nhất xác định refiner nào chắc chắn được phủ. Gọi B' là cận sức chứa vùng khi bớt một refiner loại k,
giá trị v. Giả sử một bố cục có một refiner loại k không nằm trong vùng amp nào. Bỏ refiner đó đi thì các refiner khác
vẫn hoạt động như cũ, nên năng lượng của bố cục không quá B' + v. Nếu refiner đó đang tắt thì năng lượng không quá B'.
Vì vậy khi B' + v < B, bố cục nào đạt năng lượng B thì mọi refiner loại k đều hoạt động và nằm trong vùng của một amp
nào đó. Ở cấu hình 6510, cả 60 refiner đều như vậy. Tập refiner chắc chắn được phủ gọi là cover.

Lập luận thứ hai là ràng buộc năng lượng. Khi amp đã cố định, mỗi ô c có một hệ số f(c), là hệ số lớn nhất trong số
các amp phủ ô đó. Phần năng lượng mà amp cộng thêm bằng tổng của v x (f(c) - 1), lấy trên mọi refiner trong vùng. Mô
hình CP-SAT của `fixedAmpsBound` buộc tổng này không được nhỏ hơn B trừ tổng giá trị gốc; gọi hiệu đó là mức cần đạt.
Mô hình nhân hệ số với 10000 rồi làm tròn lên, còn vế phải của ràng buộc thì làm tròn xuống rồi trừ 1, nên bố cục
thật luôn thoả ràng buộc. Với cấu hình 6510, thêm ràng buộc này vào thì ba cách đặt amp từng đạt 24 center ở cấu hình
mặc định cấp 10 cần tới 32, 34 và 38 center.

Lập luận thứ ba: vùng của các amp có hệ số lớn nhất phải đầy. Gọi f1 là hệ số lớn nhất, f2 là hệ số lớn thứ hai, C là
tổng sức chứa vùng của các amp có hệ số f1, và S là các refiner nằm trong các vùng đó. Refiner ngoài S nhận hệ số
không quá f2. Vì vậy nếu S chỉ có C - 1 refiner thì phần cộng thêm không quá
(f1 - 1) x (tổng C - 1 giá trị cao nhất) + (f2 - 1) x (tổng các giá trị còn lại). Khi con số này nhỏ hơn mức cần đạt thì S có đúng C refiner. Mà mỗi vùng chỉ
chứa tối đa bằng sức chứa của nó, nên vùng nào cũng đầy và không có hai vùng nào chung refiner. Tổng giá trị của S
cũng phải đạt một mức tối thiểu, từ đó suy ra trong S có ít nhất bao nhiêu refiner cần từ hai loại center trở lên, và
ít nhất bao nhiêu refiner cần cả ba loại. Ở cấu hình 6510, nếu chỉ có 39 refiner được nhân hệ số 1,5 thì phần cộng
thêm chỉ đạt 2038,75, trong khi cần 2050. Do đó hai vùng Efficient Energy Amp đều đầy, và trong đó có 24 refiner cần
từ hai loại center trở lên, 8 refiner cần cả ba loại. Khi đó `FullZoneFilter` chỉ duyệt các cách chọn ô không đặt
refiner cho những vùng phải đầy. Bộ lọc coi ô nào trong vùng Energy Amp cũng có thể đặt refiner, nên phần lãng phí nó
tính ra không vượt quá lãng phí thật. Lập luận này chỉ dùng khi mọi refiner đều nằm trong cover, vì sweep bỏ các
refiner ngoài cover ra khỏi bài toán.

Mô hình CP-SAT của `fixedAmpsBound` cũng dùng thẳng kết quả của lập luận thứ ba, để solver khỏi phải tự suy ra từ
ràng buộc năng lượng. Ô nằm trong cả hai vùng phải đầy thì không có refiner. Với mỗi vùng phải đầy, mô hình chọn đúng
một cách chọn ô không đặt refiner, giống `FullZoneFilter`. Lý do là ở bố cục thật, refiner nào cũng kề một center, mà
center thì hoặc nằm ở ô không đặt refiner trong vùng, hoặc nằm ngoài vùng, nên tập ô không đặt refiner trong một vùng
đầy luôn là một trong các cách chọn đó. Trong các vùng phải đầy, số refiner cần từ hai loại center trở lên và số
refiner cần cả ba loại đều ít nhất bằng con số mà lập luận thứ ba suy ra. Ở cấu hình 6510, số refiner cần từ hai loại
center trở lên bằng đúng toàn bộ 24 refiner như vậy, nên 20 refiner trong vùng Energy Amp chỉ có thể là refiner cần
một loại center.

Với ba lập luận này, sweep chứng minh cấu hình 6510 cần ít nhất 31 center: với giới hạn từ 25 tới 30 center thì không
có cách đặt amp nào khả thi (ở giới hạn 29 có 41.587 cách qua bộ lọc, ở giới hạn 30 có 292.981 cách, và CP-SAT báo
mọi cách đều không khả thi). Bước giảm center từng tìm ra một bố cục 31 center trên lưới chữ nhật, và bố cục đó dời được lên
bản đồ thật của căn cứ cấp 10, nên cấu hình 6510 cần đúng 31 center. Chạy từ đầu trên bản đồ thật thì bước giảm center
chỉ ra 32.

## Cấu hình đã qua màn RA cao hơn

Qua RA-8 thì căn cứ cấp 2 tới 5 có thêm 1 Energy Amp; qua RA-15 thì căn cứ cấp 6 và 7 có thêm 1 Efficient Energy Amp
cấp 1. Với mỗi cấu hình như vậy, file kết quả xuất từ trang được đưa cho lệnh `sweep` làm đối số `<cấu hình>`. Ở giới hạn
thấp hơn đáp án một center thì không có cách đặt amp nào khả thi. Ở giới hạn bằng đáp án thì có cách đặt amp khả thi,
và trang đã tìm ra bố cục đạt đúng số center đó trên bản đồ thật. Vì vậy các cấu hình này cần đúng số center sau:

| Cấu hình | Năng lượng | Số center |
| --- | --- | --- |
| Căn cứ cấp 2, 3 qua RA-8 | 72 | 2 |
| Căn cứ cấp 4 qua RA-8 | 295,2 | 6 |
| Căn cứ cấp 5 qua RA-8 | 468 | 6 |
| Căn cứ cấp 6 qua RA-15 | 1746,4 | 16 |
| Căn cứ cấp 7 qua RA-15 | 2280,4 | 27 |

Ở cấp 6 và cấp 7 qua RA-15, `coveredAtBound` cho thấy mọi refiner phải nằm trong vùng amp, nên mô hình CP-SAT xét đủ
mọi refiner.
