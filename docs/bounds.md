# Cận trên năng lượng

Mức trần là năng lượng khi mọi refiner đều hoạt động và được nhân hệ số amp lớn nhất; không bố cục nào
vượt được mức này. Một kết quả chỉ được đánh dấu là tối ưu (`proven: true`) khi có một cận trên chứng minh được và
bố cục chạm đúng cận đó. Hiện có bốn nguồn cận, ghi trong `provenBy`:

- `ceiling`: năng lượng chạm mức trần, như ở cấp 10.
- `zone-capacity`: năng lượng chạm cận theo sức chứa vùng, như ở cấp 6 và cấp 8. Dùng được với mọi tổ hợp amp; code ở `ZonePack.kt`.
- `zone-split`: năng lượng chạm cận chia kho theo vùng. Chỉ dùng được khi mọi amp cùng loại và cùng cấp; code ở `ZoneBound.kt`.
- `exhaustive`: bộ duyệt đã duyệt hết cây tìm kiếm, nên cận trên bằng năng lượng cao nhất tìm được; code ở `Search.kt`.

Cấu hình nào chưa chứng minh được thì trang web ghi rõ năng lượng hiện tại còn cách cận trên bao nhiêu.

Phải có bố cục chạm cận thì mới chứng minh được là tối ưu. Bố cục đó thường do `packZones` trong `ZonePack.kt` dựng ra (xem
[Cách tìm](search.md)): các vùng amp đặt rời nhau trên lưới, và tới giờ cấu hình mặc định nào cũng chỉ cần cách đặt
này. Anneal không tìm ra bố cục như vậy: ở cấp 8 nó chỉ ra 4192,8.

## Cận theo sức chứa vùng

Trong mục này, "năng lượng gốc" của refiner là năng lượng khi chưa nhân hệ số amp. Gán mỗi refiner được phủ
cho amp có hệ số lớn nhất trong các amp phủ nó. Khi đó năng lượng của bố cục bằng tổng năng lượng gốc,
cộng thêm phần của từng amp: lấy tổng năng lượng gốc của các refiner gán cho amp đó nhân với (hệ số - 1).

Xét riêng một amp. Các refiner gán cho nó nằm trong vùng hình thoi quanh nó, và refiner nào cũng cần ít
nhất một center kề. Giả sử trong vùng, ô nào không đặt refiner thì đều là center, trừ ô amp ở giữa, và cả
vòng ô sát bên ngoài vùng cũng là center. Giả sử vậy thì điều kiện có center kề chỉ có thể dễ thoả hơn thực tế,
chứ không khó hơn được. Với điều kiện dễ hơn đó, vùng đặt được tối đa bao nhiêu refiner thì số đó gọi là sức chứa của
vùng. Sức chứa chỉ phụ
thuộc bán kính, và bộ tính cận tìm nó bằng cách duyệt hết mọi cách chọn ô. Vùng bán kính 2 (Energy Amp)
chứa tối đa 10 refiner, vùng bán kính 3 (Efficient Energy Amp) chứa tối đa 20.

Vậy số refiner gán cho mỗi amp không vượt quá sức chứa vùng của nó. Ở cấp 8, ba Energy Amp và một Efficient
Energy Amp đều có hệ số 1,4, nên trong 54 refiner chỉ phủ được tối đa 3 x 10 + 20 = 50 cái. Vậy có ít nhất 4
refiner không được phủ. Thiệt hại nhỏ nhất là khi 4 cái đó là 4 cái có năng lượng gốc thấp nhất, tức 4 Wood
Refiner, mỗi cái 24. Mức trần là 4250,4,
nên cận trên là 4250,4 - 4 x 24 x 0,4 = 4212.

Chỉ đếm số refiner thì cận lỏng khi vùng phải nhận nhiều refiner cần hai hay ba loại center, vì refiner cần
c loại center thì phải kề ít nhất c center. Lấy vùng bán kính 2 làm ví dụ. Muốn chứa 10 refiner thì trong
vùng chỉ còn 2 ô làm center, hai ô đó phải nằm đối xứng nhau qua ô amp theo đường chéo, và 4 ô sát amp thì mỗi ô kề đúng
một center. Vì thế khi vùng chứa đủ 10 refiner thì tối đa chỉ có 6 cái trong đó cần hai loại center. Bộ tính
cận xét thêm điều này. Với mỗi bán kính, nó duyệt mọi cách chọn tập ô center trong vùng (vòng ô sát bên ngoài
vùng vẫn coi là center hết), rồi đếm số ô còn lại kề ít nhất 1, 2 và 3 center. Từ đó nó biết một vùng nhận
được những tổ hợp nào, tức là bao nhiêu refiner cần 1 loại center, bao nhiêu cái cần 2 loại, bao nhiêu cái
cần 3 loại. Một vùng có đặt được các refiner đó hay không chỉ phụ thuộc vào mấy con số này, vì ô kề càng
nhiều center thì càng dễ đặt refiner vào.

Sau đó bộ tính cận chia refiner cho các amp sao cho năng lượng lớn nhất, mỗi vùng nhận một tổ hợp mà nó chứa
được. Hai refiner cần cùng số loại center thì đổi chỗ cho nhau giữa hai vùng được, đổi xong vùng nào cũng vẫn
chứa nổi. Vì vậy, trong mỗi nhóm refiner cần cùng số loại center, refiner có năng lượng gốc cao hơn luôn được
gán cho amp hệ số cao hơn. Bộ tính cận đi qua các amp từ hệ số cao xuống thấp, và dùng quy hoạch động theo số
refiner mỗi nhóm đã được gán. Năng lượng lớn nhất tìm được là cận trên. Cận này áp dụng được với mọi cấu hình có amp, kể cả khi các amp khác loại hay khác cấp.
Nó chỉ đếm số center kề chứ không xét loại center, nên vẫn có thể cao hơn cận chia kho theo vùng.

## Cận chia kho theo vùng

Trong mục này, "năng lượng gốc" của refiner là năng lượng khi chưa nhân hệ số amp. Khi mọi amp giống nhau,
phần năng lượng amp cộng thêm tỉ lệ với tổng năng lượng gốc của các refiner được phủ, nên chỉ cần chặn
tổng đó.

Mỗi refiner được amp phủ thì gán cho một amp phủ nó. Xét riêng một amp: tổng năng lượng gốc của các
refiner gán cho nó không thể cao hơn đáp án tối ưu của bài toán "một vùng amp riêng lẻ". Trong bài đó,
vùng hình thoi quanh amp chỉ chứa refiner hoặc center, còn vòng ô sát bên ngoài hình thoi thì toàn là
center. Bài này dễ hơn thực tế, vì ô nào trong thực tế là refiner của amp khác hay là một amp khác thì ở
đây được coi là center. Các amp lại dùng chung một kho refiner. Vậy tổng năng lượng gốc của các refiner
được phủ không vượt quá đáp án tối ưu của bài toán chia kho refiner cho các vùng. Trong bài toán đó, mỗi vùng giải
riêng.

Muốn kiểm tra xem có cách chia nào cho tổng năng lượng gốc vượt ngưỡng T không thì dựa vào nhận xét này: có m vùng
mà tổng vượt T thì phải có một vùng vượt T/m. Bộ tính cận liệt kê mọi tập refiner mà một vùng chứa được và có tổng năng
lượng gốc trên T/m. Với mỗi tập đó, nó kiểm tra tiếp m - 1 vùng còn lại với phần kho còn lại. Ngưỡng đầu
tiên lấy từ bố cục tốt nhất hiện có. Tìm được cách chia vượt ngưỡng thì nâng ngưỡng lên rồi kiểm tra lại;
không còn cách chia nào vượt thì ngưỡng đó cho ra cận trên. Cách
này chỉ áp dụng được khi mọi vùng giống hệt nhau, tức là khi mọi amp cùng loại và cùng cấp. Vùng của Efficient
Energy Amp (24 ô) lớn hơn nhiều so với vùng Energy Amp (12 ô), nên với Efficient Energy Amp, bộ tính cận có thể chạy
hết 2 phút mà vẫn chưa xong.

## Cận có được nhờ duyệt hết cây

Trang chỉ nhận những bố cục mà refiner nào cũng hoạt động, nên đáp án ở đây là năng lượng cao nhất trong số đó. Bộ
duyệt (cách duyệt ghi ở [Cách tìm](search.md)) xét mọi cách đặt đủ bộ refiner và amp lên những ô đặt được trên bản đồ.
Trong lúc duyệt, nó giữ một mốc là năng lượng của bố cục tốt nhất tìm được tới lúc đó. Với mỗi cách đặt có năng lượng cao
hơn mốc, nó thử lần lượt mọi cách chọn loại center, tới khi refiner nào cũng đủ center thì thôi. Chỉ khi gặp một trong ba
trường hợp sau, nó mới bỏ qua nhánh đang xét:

- Lấy mức trần trừ đi phần năng lượng chắc chắn đã mất thì ra một số không cao hơn mốc. Phần đã mất chỉ tính trên những refiner mà bộ duyệt đã quyết định xong mọi ô đặt được amp phủ tới chúng, nên hệ số của chúng không đổi được nữa. Các refiner còn lại thì coi như được nhân hệ số lớn nhất. Vì vậy mọi bố cục trong nhánh đều có năng lượng không quá số vừa tính, tức là không cao hơn mốc.
- Có refiner không còn đủ ô trống kề bên để đặt các loại center nó cần. Đi sâu thêm thì số ô trống chỉ giảm, nên refiner đó không thể hoạt động.
- Mốc đã chạm cận trên mà lượt chạy đang dùng. Khi đó lượt chạy dừng được là nhờ đã có cận ấy, và `provenBy` ghi nguồn của cận. Nguồn này có thể là `exhaustive`, nếu một lượt chạy trước đó đã duyệt hết cây rồi lưu cận lại, và lượt này dùng đúng cận ấy.

Hai trường hợp đầu không làm mất bố cục nào tốt hơn mốc. Vậy khi bộ duyệt đã duyệt hết cây thì không bố cục nào có năng
lượng cao hơn mốc cuối cùng. Mà mốc đó là năng lượng của một bố cục có thật, nên nó chính là đáp án, và lấy nó làm cận trên
thì không sợ cận thấp hơn đáp án. Có hai trường hợp lượt chạy báo lỗi chứ không ghi cận: bộ duyệt báo đã gặp một bố cục có
năng lượng cao hơn mọi bố cục mà lượt chạy đã nhận, hoặc lượt chạy chưa nhận bố cục nào.

Cận này chỉ phụ thuộc vào bộ công trình và bản đồ. Kết quả được lưu theo khoá gồm đúng hai thứ đó, nên lần sau chạy lại
cùng cấu hình thì dùng lại được cận đã lưu.

## Kết quả đã biết

Với cấu hình mặc định: cấp 6 tối ưu 1672 (`zone-capacity`, `zone-split` cũng ra 1672), cấp 7 tối ưu 2182 và cấp 8
tối ưu 4212 (`zone-capacity`), cấp 10 tối ưu 6690 (`ceiling`). Khi đã qua màn RA cao hơn: căn cứ cấp 2, 3 qua RA-8
tối ưu 72 (`ceiling`); căn cứ cấp 4 qua RA-8 tối ưu 295,2, cấp 5 qua RA-8 tối ưu 468, cấp 6 qua RA-15 tối ưu 1746,4 và
cấp 7 qua RA-15 tối ưu 2280,4 (đều `zone-capacity`).

Cấu hình tự đặt có amp khác hệ số cũng chứng minh được theo cùng cách. Ví dụ: căn cứ cấp 10 đặt số refiner
tối đa, cùng 3 Energy Amp cấp 2 và 2 Efficient Energy Amp cấp 5, thì tối ưu là 6510 (`zone-capacity`). Căn cứ cấp 6
có 8 Wood Refiner cấp 2, 4 Wood Refiner cấp 3 và hai Energy Amp cấp 1, cấp 3 thì tối ưu là 1608,4 (`zone-capacity`).
Nếu chỉ đếm số refiner thì cận ra 1610,8, vì cách đếm đó không biết rằng vùng bán kính 2 chứa 10 refiner thì chỉ chứa
được tối đa 6 refiner cần hai loại center. Còn hở hai chỗ: cấu hình mà cận lỏng vì chỉ đếm số center kề chứ không xét
loại center, và cấu hình mà `splitPack` không lấp đầy được các vùng. Tới giờ chưa gặp trường hợp nào trong hai trường
hợp này.

Những hướng đã thử để chứng minh mà không giúp được gì nằm ở [Những hướng đã thử](failed-approaches.md).
