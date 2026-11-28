# Akış kataloğu: servisler birbirine nereden bağlı

Servisler arası her bağlantının tek sayfalık listesi: Kafka topic'leri, senkron HTTP çağrıları, gateway
rotaları ve saga adımları. Statik araçlar (IDE "Find Usages", [graphify](../ai/graphify.md)) bu bağlantıları
**göremez**, çünkü kodda bir sınıf diğerini çağırmaz; araya bir topic adı ya da `lb://` adresi girer.

Bu sayfa kodun özetidir, kodun yerine geçmez. Her satır bir dosyayı gösterir; ayrıntı için oraya git.
Bir topic, listener, outbox çağrısı, HTTP istemcisi ya da gateway rotası değişirse bu sayfa **aynı PR'da**
güncellenir. Sayfanın güncel olup olmadığını kontrol etmek için: [Doğrulama](#6-doğrulama).

Son kontrol: 28.11.2026 (`origin/main` 4e06111).

## 1. Kafka topic'leri

Ortak kurallar ([genel bakış §4](01-genel-bakis.md#4-güvenilir-mesajlaşmanın-üç-parçası)):

- Her mesaj outbox üzerinden gider; iş kodu `KafkaTemplate.send` çağırmaz.
- Topic adları [Topics.java](../../libs/common-lib/src/main/java/com/ecommerce/common/contracts/Topics.java),
  mesaj tipleri [MessageTypes.java](../../libs/common-lib/src/main/java/com/ecommerce/common/contracts/MessageTypes.java).
- Tüketici grubu `spring.application.name`: bir servisin bütün replikaları tek grup, partition'ları paylaşır.
- Her topic 3 partition ve `.DLT` ölü mektup topic'iyle açılır. Mesaj 4 kez denenir, sonra DLT'ye gider.
  `NonRetryableMessageException` denenmeden DLT'ye gider.

| Topic | Mesaj | Üreten | Tüketen | Tekrar koruması | Anahtar |
|---|---|---|---|---|---|
| `inventory.commands` | `ReserveInventoryCommand`, `ReleaseInventoryCommand` | order: `OrderSagaOrchestrator` | inventory: `InventoryMessageHandler.onCommand` | inbox (`inventory-service`) | orderId |
| `inventory.events` | `InventoryReservedEvent`, `InventoryReservationFailedEvent`, `InventoryReleasedEvent` | inventory: `InventoryMessageHandler.onCommand` | order: `SagaReplyListener` | inbox (`order-service`) + saga adım kontrolü | orderId |
| `payment.commands` | `ProcessPaymentCommand` | order: `OrderSagaOrchestrator` | payment: `PaymentCommandHandler` | doğal: sipariş başına tek `Payment` satırı; sonuçlanmış ödemede yalnızca cevap tekrar gönderilir | orderId |
| `payment.events` | `PaymentCompletedEvent`, `PaymentFailedEvent` | payment: `PaymentCommandHandler` | order: `SagaReplyListener` | inbox (`order-service`) + saga adım kontrolü | orderId |
| `order.events` | `OrderConfirmedEvent`, `OrderCancelledEvent` | order: `OrderSagaOrchestrator` | notification: `OrderEventsListener`; inventory: `InventoryMessageHandler.onOrderEvent` | notification: Mongo benzersiz anahtarı (mesaj kimliği); inventory: inbox | orderId |
| `product.events` (compacted) | `ProductUpsertedEvent`, `ProductDeletedEvent` | product: `ProductService` (Mongo outbox) | search: `ProductEventsListener` | Elasticsearch external versioning | productId |

`order.events` iki ayrı iş yapar:

- notification: müşteriye "onaylandı" / "iptal edildi" bildirimi yazar.
- inventory (koreografi): onayda rezervasyonu kesinleştirir (`commit`), iptalde stoğu serbest bırakır.
  Serbest bırakma saga telafisinde zaten yapılmıştır; bu ikinci çağrı idempotent bir güvenlik ağıdır.

Outbox'ı Kafka'ya taşıyan süreçler: PostgreSQL servisleri için
[OutboxRelay.java](../../libs/common-lib/src/main/java/com/ecommerce/common/outbox/OutboxRelay.java)
(`outbox_events` tablosu), product-service için
[MongoOutboxRelay.java](../../services/product-service/src/main/java/com/ecommerce/product/outbox/MongoOutboxRelay.java).

Dosyalar:

- [OrderSagaOrchestrator.java](../../services/order-service/src/main/java/com/ecommerce/order/saga/OrderSagaOrchestrator.java)
- [SagaReplyListener.java](../../services/order-service/src/main/java/com/ecommerce/order/messaging/SagaReplyListener.java)
- [InventoryMessageHandler.java](../../services/inventory-service/src/main/java/com/ecommerce/inventory/application/InventoryMessageHandler.java)
- [PaymentCommandHandler.java](../../services/payment-service/src/main/java/com/ecommerce/payment/application/PaymentCommandHandler.java)
- [OrderEventsListener.java](../../services/notification-service/src/main/java/com/ecommerce/notification/OrderEventsListener.java)
- [ProductService.java](../../services/product-service/src/main/java/com/ecommerce/product/application/ProductService.java)
- [ProductEventsListener.java](../../services/search-service/src/main/java/com/ecommerce/search/projection/ProductEventsListener.java)

## 2. Saga adımları

Mutlu yolun sıra diyagramı: [genel bakış §3](01-genel-bakis.md#3-sipariş-akışı-saga). Aşağıdaki tablo her
gelen mesajda orkestratörün ne yaptığını gösterir. Beklenen adımda olmayan saga için gelen mesaj loglanıp
atlanır (geç ya da tekrar gelen cevap).

| Tetik | Beklenen saga durumu | Sipariş | Saga | Gönderilen |
|---|---|---|---|---|
| Sipariş oluşturuldu (`start`) | – | `PENDING` | `RESERVE_INVENTORY` / `STARTED` | `ReserveInventoryCommand` → `inventory.commands` |
| `InventoryReservedEvent` | `RESERVE_INVENTORY` / `STARTED` | `AWAITING_PAYMENT` | `PROCESS_PAYMENT` | `ProcessPaymentCommand` → `payment.commands` |
| `InventoryReservationFailedEvent` | `RESERVE_INVENTORY` / `STARTED` | iptal | abort (telafi yok) | `OrderCancelledEvent` → `order.events` |
| `PaymentCompletedEvent` | `PROCESS_PAYMENT` / `STARTED` | `CONFIRMED` | complete | `OrderConfirmedEvent` → `order.events` |
| `PaymentCompletedEvent` (geç) | başka bir durum | – | – | yok; `ERROR` log + `latePayment` metriği, elle iade |
| `PaymentFailedEvent` | `PROCESS_PAYMENT` / `STARTED` | iptal | `RELEASE_INVENTORY` / `COMPENSATING` | `ReleaseInventoryCommand` → `inventory.commands` |
| `InventoryReleasedEvent` | `RELEASE_INVENTORY` / `COMPENSATING` | – | abort | `OrderCancelledEvent` → `order.events` |
| Zaman aşımı: `RESERVE_INVENTORY` | – | iptal | `RELEASE_INVENTORY` / `COMPENSATING` | `ReleaseInventoryCommand` |
| Zaman aşımı: `PROCESS_PAYMENT` | deneme < `max-payment-retries` (3) | – | retry | `ProcessPaymentCommand` tekrar |
| Zaman aşımı: `PROCESS_PAYMENT` | deneme ≥ 3 | – | `STUCK` | yok; `ERROR` log + `stuck` metriği |
| Zaman aşımı: `RELEASE_INVENTORY` | – | – | retry | `ReleaseInventoryCommand` tekrar |

Adım zaman aşımı `ecommerce.saga.step-timeout` (30 sn), zamanlayıcı `SagaTimeoutScheduler`.
Karar: [ADR-0002](../adr/0002-saga-orkestrasyon.md).

## 3. Senkron HTTP çağrıları (servisler arası ve dış)

`/internal/**` yolları gateway'den yönlendirilmez; yalnızca servisler arasında kullanılır. Adres
`http://<servis-adı>`, replika Eureka'dan load balancer ile seçilir.

| Çağıran | Çağrılan | Ne zaman | Zaman aşımı (bağlantı / okuma) | Retry / circuit breaker |
|---|---|---|---|---|
| order: `ProductCatalogClient` (`ProductCatalogApi.findByIds`) | product: `GET /internal/products?ids=` | `POST /api/v1/orders`, fiyatlamada | 1 sn / 2 sn | var / var |
| search: `BackfillService` (`ProductCatalogApi.export`) | product: `GET /internal/products/export?page&size` | `POST /api/v1/search/admin/reindex` | 1 sn / 10 sn | **yok / yok** |
| payment: `PaymentProviderClient` | dış ödeme sağlayıcısı (yerelde WireMock, `PAYMENT_PROVIDER_URL`) | `ProcessPaymentCommand` işlenirken | 1 sn / 3 sn | var / var; `Idempotency-Key: order-<id>` |

Sağlayıcı ([InternalProductController.java](../../services/product-service/src/main/java/com/ecommerce/product/api/InternalProductController.java))
iki tüketiciye de aynı sınıftan hizmet verir. Tüketiciler kendi DTO'larını tutar (tolerant reader).

## 4. Gateway rotaları

Tek dış giriş [RoutesConfig.java](../../services/api-gateway/src/main/java/com/ecommerce/gateway/RoutesConfig.java).
Her rotada Redis hız sınırı ve fallback'li circuit breaker vardır. JWT zorunludur; açık yollar
`/api/v1/auth/register`, `/api/v1/auth/login`, ürünlerde ve ürün aramasında GET
([SecurityConfig.java](../../services/api-gateway/src/main/java/com/ecommerce/gateway/SecurityConfig.java)).

| Yol | Hedef | Ek |
|---|---|---|
| `/api/v1/auth/**` | `lb://auth-service` | – |
| `/api/v1/products/**` | `lb://product-service` | yalnızca GET 2 kez yeniden denenir |
| `/api/v1/search/**` | `lb://search-service` | yalnızca GET 2 kez yeniden denenir |
| `/api/v1/orders/**` | `lb://order-service` | – |
| `/api/v1/inventory/**` | `lb://inventory-service` | – |
| `/api/v1/payments/**` | `lb://payment-service` | – |
| `/api/v1/notifications/**` | `lb://notification-service` | – |

auth-service başka servisi çağırmaz ve Kafka kullanmaz; ürettiği JWT'yi gateway ve servisler kendileri doğrular.

## 5. Bilinen boşluklar

- search-service backfill istemcisinde retry ve circuit breaker yok (yalnızca zaman aşımı). CLAUDE.md
  kural 6'ya göre eksik; elle tetiklenen bir yönetim işlemi olduğu için etkisi sınırlı.

## 6. Doğrulama

Tablolar kodla şu komutlarla karşılaştırılır. Çıktıdaki her satır yukarıdaki tablolardan birinde olmalı.

```bash
grep -rn "@KafkaListener" services --include='*.java' | grep -v /test/
```

```bash
grep -rn "[oO]utboxPublisher\.publish(" services --include='*.java' | grep -v /test/
```

```bash
grep -rn "@HttpExchange\|baseUrl(" services --include='*.java' | grep -v /test/
```

```bash
grep -n "\.route(\|\.uri(" services/api-gateway/src/main/java/com/ecommerce/gateway/RoutesConfig.java
```
