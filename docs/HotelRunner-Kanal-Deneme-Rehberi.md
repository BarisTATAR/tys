# HotelRunner kanal entegrasyonu: deneme rehberi

TYS, Hotels.com/Expedia, Otelz, ETS Tur, Trivago ve HotelRunner'a bağlı diğer kanalların rezervasyonlarını HotelRunner üzerinden otomatik alır. TYS'deki doluluğu da HotelRunner'a gönderir.

Bu rehberin iki bölümü var:

- **A. Yerel deneme.** Sahte HotelRunner ile yapılır, hesap gerekmez. Ekranı ve akışı tanımak içindir.
- **B. Gerçek HotelRunner denemesi.** Test tesisiyle yapılır ve canlıya çıkmadan önce zorunludur.

---

## A. Yerel deneme (sahte HotelRunner, yaklaşık 10 dakika)

Sahte HotelRunner gerçek HotelRunner'a ya da herhangi bir kanala bağlanmaz. Denemede yazılan her şey yalnız seçtiğiniz veritabanına (kopya veya test) gider.

### 1. Uygulamayı açın

Claude'a "kanal denemesi için uygulamayı aç" demeniz yeterli. Elle açmak isterseniz PowerShell'de proje kökünden üç pencere açın.

**Backend** (kendi verinizin kopyası `tys_devcopy_hr`; SMS kapalı; HotelRunner yerine sahte sunucu):

```powershell
cd tys
$env:SERVER_PORT='8081'; $env:SPRING_DATASOURCE_URL='jdbc:postgresql://localhost:5432/tys_devcopy_hr'; $env:CORS_ALLOWED_ORIGINS='http://localhost:3001'; $env:FRONTEND_BASE_URL='http://localhost:3001'; $env:SMS_API_ID=''; $env:SMS_API_KEY=''; $env:SMS_SENDER=''
java -Dfile.encoding=UTF-8 -jar build/libs/tys-0.0.1-SNAPSHOT.jar --spring.config.additional-location=optional:file:src/main/resources/application-local.properties --hotelrunner.base-url=http://localhost:18999
```

**Frontend** (production derlemesi `qa/fe-build`, adres http://localhost:3001):

```powershell
node qa/serve-spa.mjs
```

**Sahte HotelRunner** (http://localhost:18999):

```powershell
node qa/hotelrunner-ui-mock.mjs
```

### 2. Bağlantıyı kurun

1. http://localhost:3001 adresinde işletme kullanıcınızla girin ve menüden **Kanal Yönetimi**'ni açın.
2. **HotelRunner ID** ve **Token** alanlarına `qa/test-env.json` dosyasındaki `hotelRunnerMock` değerlerini yazın ve **Kaydet**'e basın. Bunlar sahte sunucunun değerleridir, gerçek hesap değildir.
   - Token kayıttan sonra ekranda bir daha gösterilmez; alanda "Kayıtlı" yazar.
3. **Bağlantıyı test et**'e basın. "Bağlantı başarılı: HotelRunner'da 2 oda tipi bulundu" mesajı çıkar.
   - Tablo Standard Room, Family Room ve Default Room satırlarını gösterir.
   - Default Room, HotelRunner'ın eşleşmeyen rezervasyonlar için kullandığı varsayılan tiptir. Odaya bağlanamaz ve sayıya katılmaz.
4. **Oda eşleme** bölümünde odaları bağlayın ve **Eşlemeyi kaydet**'e basın:
   - **Standard Room** → 2 kişilik odalar.
   - **Family Room** → 3–4 kişilik odalar.
   - Kayıttan sonra 365 günün müsaitliği gönderilir.
5. **Bağlantı açık** anahtarını açın, **Kaydet**'e basın.

### 3. Rezervasyonları alın

1. **Şimdi eşitle**'ye basın. Mesaj "Rezervasyonlar: 3 yeni. Müsaitlik gönderildi: …" olur. Gelen üç rezervasyon:

   | Kanal | Oda tipi | Giriş tarihi |
   |---|---|---|
   | Otelz | Standard | bugünden 150 gün sonra |
   | ETS Tur | Family | bugünden 155 gün sonra |
   | Expedia | Standard | bugünden 14 gün sonra |

2. **Gelen rezervasyonlar** tablosunda her biri "İşlendi · TYS #…" görünür. Aynı rezervasyonlar **Rezervasyonlar** listesinde ve **Ana Ekran**'da da "Rezervasyon Yapıldı" durumunda yer alır.
3. Family Room'u eşlemediyseniz ETS rezervasyonu **İlgilenilmeli** olur ve menüde rozet çıkar. Bu da denenmesi gereken bir akıştır: eşlemeyi yapın, ardından o satırdaki **Yeniden işle**'ye basın.

### 4. Kanaldan değişiklik, iptal ve yeni rezervasyon

Sahte sunucu çalışırken ayrı bir PowerShell penceresinden aşağıdaki komutları kullanın. `<numara>` yerine Gelen rezervasyonlar tablosundaki "Rezervasyon no" değerini yazın (ör. `R-UI-604143-3`). Her komuttan sonra ekranda **Şimdi eşitle**'ye basın.

```powershell
Invoke-RestMethod -Method Post "http://localhost:18999/qa/modify?hr=<numara>&days=20&nights=2"
```

```powershell
Invoke-RestMethod -Method Post "http://localhost:18999/qa/cancel?hr=<numara>"
```

```powershell
Invoke-RestMethod -Method Post "http://localhost:18999/qa/new?days=20&nights=2&inv=HR:STD"
```

| Komut | Beklenen sonuç |
|---|---|
| `modify` | TYS rezervasyonunun tarihleri değişir; durum "İşlendi · Rezervasyon güncellendi" olur. |
| `cancel` | TYS rezervasyonu iptal edilir, oda boşalır; durum "İptal" olur. |
| `new` | Yeni bir Expedia rezervasyonu gelir. |
| `new` ile `inv=HR:DEF` | Varsayılan tipe rezervasyon gelir; kayıt **İlgilenilmeli** olur, menüde rozet çıkar. **Çözüldü** ile kapatılır. |

### 5. TYS'den kanala müsaitlik

Sahte sunucuya en son gönderilen müsaitliği görmek için:

```powershell
Invoke-RestMethod "http://localhost:18999/qa/availability"
```

Çıktı oda tipine ve güne göre listelenir. Şu üç durumu deneyin:

1. **Rezervasyon girin.** Eşli bir odaya TYS'de rezervasyon girin. Birkaç saniye içinde ekrandaki **Son müsaitlik gönderimi** satırı güncellenir ve o günlerin müsaitliği 1 azalır.
2. **Rezervasyonu silin veya check-out yapın.** Müsaitlik geri artar.
3. **Kanaldan gelen bir rezervasyonu silin** (Rezervasyonlar → Sil). Rezervasyon silinmez, iptal edilir ve şu uyarı çıkar: "Rezervasyon kanalda hâlâ geçerli olabilir…". Kanal kaydı **İlgilenilmeli** olur. Gerçekte bu durumda iptalin kanalda veya HotelRunner panelinde de yapılması gerekir.

Ekrandaki **HotelRunner istek kayıtları** bölümünde her istek, sonucu ve süresiyle görünür. Token bu kayıtlara yazılmaz.

### 6. Bitirmek

Sahte sunucuyu ve diğer pencereleri Ctrl+C ile kapatın. Deneme verisi yalnız kopya veritabanındadır, asıl geliştirme veritabanına dokunulmaz.

---

## B. Gerçek HotelRunner ile deneme (canlıdan önce)

Bu bölüm sahte sunucuyla yapılamayan doğrulamalar içindir. Gerçek tesis takvimine yazıldığı için satışta olmayan bir **test tesisi** ve **canlı olmayan bir TYS veritabanı** (ör. `tys_devcopy_hr`) kullanın.

### Hazırlık (bir kez)

1. **Test tesisi.** HotelRunner'dan satışa kapalı bir test tesisi isteyin. Partner programına "Property management system" (PMS) olarak başvurabilir ya da HotelRunner hesap yöneticinize yazabilirsiniz.
2. **Uygulama anahtarı.** HotelRunner tesis panelinde **Tesisim (My Property) → Apps API** bölümünden TYS için uygulama oluşturun. **HR ID** ve **token** buradadır.
3. **HotelRunner'dan iki şeyi isteyin** (integrations@hotelrunner.com):
   - Bu uygulama için **teslim onayı** (Confirm Reservation Delivery) uç noktasının açılması. Açılmazsa rezervasyonlar yine bir kez işlenir, ama her kontrolde yeniden gelir ve ekranda "Teslim onayı verilemedi" uyarısı görünür.
   - **Anlık bildirim** (Realtime Push) adresinin tanımlanması: `https://<API adresiniz>/public/hotelrunner/callback`. Bu adres yalnız internetten erişilen bir HTTPS adresle çalışır. Yerel denemede bu adım atlanır; rezervasyonlar seçilen aralıkta (10–60 dk) veya **Şimdi eşitle** ile gelir.

### TYS'yi gerçek HotelRunner'a bağlamak

1. Backend'i sahte sunucu ayarı **olmadan** başlatın:
   - `--hotelrunner.base-url` parametresini kaldırın; varsayılan adres `https://app.hotelrunner.com`'dur.
   - İstek sınırlarını değiştirmeyin: dakikada 5, günde 240.
   - HTTPS adresiniz varsa `PUBLIC_API_BASE_URL` değişkenini verin. Ekrandaki anlık bildirim adresi buna göre gösterilir.
2. **Kanal Yönetimi** ekranında:
   1. HR ID ve token'ı girin, **Kaydet**'e basın.
   2. **Bağlantıyı test et**'e basın. HotelRunner'daki gerçek oda tipleriniz listelenmelidir.
   3. Her HotelRunner oda tipine o tipte satılan TYS odalarını bağlayın ve **Eşlemeyi kaydet**'e basın. Eşlenmemiş oda kanallarda satılmaz.
3. **Bağlantıyı açmadan önce** kanallardaki mevcut, gelecek tarihli rezervasyonların TYS'de olduğunu doğrulayın. Eksik rezervasyon varsa ilk gönderim olduğundan fazla müsaitlik bildirir ve aynı oda iki kez satılabilir.
4. Bağlantıyı açın:
   1. **Bağlantı açık**, **Rezervasyonları al** ve **Müsaitliği gönder** anahtarlarını açıp **Kaydet**'e basın.
   2. **Tüm müsaitliği yeniden gönder**'e basın.
   3. HotelRunner takviminde her oda tipi ve gün için müsaitliğin, TYS'deki boş ve eşli oda sayısına eşit olduğunu kontrol edin.

### Deneme kontrol listesi

- [ ] **Yeni rezervasyon.** HotelRunner panelinden test rezervasyonu girin.
  - TYS'ye düşer: anlık bildirim açıksa hemen, değilse **Şimdi eşitle** ile ya da kontrol aralığında.
  - "Rezervasyon Yapıldı" durumundadır. Oda tipi, misafir adı, telefon, tarih, kişi sayısı ve tutar doğrudur.
- [ ] **Onay.** "Odası atanan rezervasyonu HotelRunner'da onayla" açıksa rezervasyon HotelRunner'da onaylanmış görünür. PMS numarası TYS rezervasyon numarasıdır.
- [ ] **Değişiklik.** HotelRunner'da tarihi veya kişi sayısını değiştirin. TYS rezervasyonu güncellenir; işletmenin elle yazdığı açıklama korunur.
- [ ] **Kanal iptali.** HotelRunner'da iptal edin. TYS'de rezervasyon iptal olur, oda boşalır ve HotelRunner'da müsaitlik geri artar.
- [ ] **TYS'den doluluk.** TYS'de eşli bir odaya rezervasyon girin. HotelRunner takviminde o günler 1–2 dakika içinde 1 azalır.
- [ ] **TYS'den boşalma.** TYS'de rezervasyonu silin veya erken check-out yapın. Müsaitlik geri artar.
- [ ] **TYS'de kanal rezervasyonunu silme.** Kanaldan gelen bir rezervasyonu TYS'de silin.
  - Rezervasyon silinmez, iptal edilir; kayıt **İlgilenilmeli** olur.
  - İptali HotelRunner'da da yapın. HotelRunner'dan iptal mesajı gelince kayıt kendiliğinden "İptal" olur.
- [ ] **Eşlenmemiş tip.** Eşlenmemiş bir oda tipine rezervasyon girin. Kayıt **İlgilenilmeli** olur, menüde rozet çıkar. Eşlemeyi yapıp **Yeniden işle**'ye basın.
- [ ] **Check-in sonrası değişiklik.** Check-in yapılmış misafirin rezervasyonunu HotelRunner'da değiştirin. TYS otomatik değiştirmez, kayıt **İlgilenilmeli** olur.
- [ ] **İstek kayıtları.** **HotelRunner istek kayıtları** bölümünde 401, 403 ya da 404 yoktur. "Bugün kullanılan HotelRunner isteği" 240'ın altındadır.
- [ ] **Temizlik.** Deneme bitince test rezervasyonlarını HotelRunner'da iptal edin. Test tesisiyle işiniz bittiyse **Bağlantı açık** anahtarını kapatıp **Kaydet**'e basın.

### Bilinen sınırlar

- **Yalnız müsaitlik gönderilir.** Fiyat, minimum konaklama ve satış durdurma HotelRunner panelinden yönetilir.
- **TYS'deki iptal kanala gitmez.** TYS'de iptal edilen kanal rezervasyonu kanalda iptal edilmez; TYS uyarır ve kaydı **İlgilenilmeli** yapar. İptal kanalda veya HotelRunner panelinde de yapılmalıdır.
- **Her alan güncellenmez.** Kanal değişikliğinde tarih, oda, kişi sayısı ve açıklama güncellenir. Misafir adı, iletişim bilgisi ve ödeme tutarı otomatik değişmez.
- **İstek sınırı.** HotelRunner tesis başına günde 250, dakikada 5 istek kabul eder; TYS günde 240 ile sınırlar.
  - 10 dakikalık kontrol aralığı günde 144 istek kullanır.
  - Anlık bildirim açıldıktan sonra aralık 30–60 dakikaya çıkarılabilir.

### Sorun giderme

| Ekrandaki mesaj | Anlamı / yapılacak |
|---|---|
| "kimlik bilgileri (HR ID / token) geçersiz … (401/403)" | HR ID veya token yanlış ya da uygulamanın yetkisi yok. Değerleri HotelRunner'dan yeniden kopyalayın. |
| "Teslim onayı verilemedi … (404)" | Teslim onayı uç noktası açılmamış. HotelRunner'dan açtırın. |
| "İlgilenilmeli · Oda tipi eşlenmemiş" | Oda eşleme bölümünden tipi odalara bağlayın, sonra **Yeniden işle**'ye basın. |
| "İlgilenilmeli · … oda dolu" | O tarihlerde eşli boş oda yok. TYS'de odayı düzenleyin veya rezervasyonu elle açın, sonra **Çözüldü**'ye basın. |
| İstek kayıtlarında kırmızı "200" ve "HotelRunner "try_again" döndü" | HotelRunner geçici olarak kabul etmedi. TYS bir sonraki taramada yeniden gönderir; bir şey yapmanız gerekmez. |
| Anlık bildirim adresi sarı uyarı (localhost) | Yerelde beklenen bir durumdur. Canlıda HTTPS adres (`PUBLIC_API_BASE_URL`) verilince kalkar. |
