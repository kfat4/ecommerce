# Glossary

Two parts. **Domain language** is this shop's own words, one section per bounded context: use them in code,
docs and conversation, and challenge a word that contradicts them. **Architecture terms** are the patterns
this codebase teaches; they are general concepts, kept here on purpose because this is a learning project.

Rules for the domain language (adapted from mattpocock/skills `domain-modeling`):

- One or two sentences per term. Say what it **is**, not how it is implemented.
- Pick one word per concept. List the rejected synonyms under `_Avoid_`.
- Bold another term when a definition uses it (`**Order**`).
- Only words specific to this domain. Update the entry in the same change that settles a meaning.

## Domain language

### Identity (auth-service)

**User account**:
A registered identity (e-mail, password hash, full name, roles) that can log in and receive a JWT.
_Avoid_: user profile, login

**Customer**:
A **User account** with the `CUSTOMER` role, seen from the shop's side; every account gets this role on
registration. Other contexts know a customer only by its id (`customerId` = the JWT subject).
_Avoid_: buyer, client, account (when the person who orders is meant)

**Admin**:
A **User account** that also has the `ADMIN` role and may manage the catalogue and see every **Order**.
_Avoid_: operator, superuser

### Catalogue (product-service, search-service)

**Product**:
Something the shop sells, identified by its product id (`PRD-1003`). It has a **SKU**, name, category,
price and currency. Every other context refers to it by product id only.
_Avoid_: item (that word belongs to **Order item**), article

**SKU**:
The merchant's own human-readable code for a **Product** (`TSHIRT-BASIC`). Not used across contexts:
the product id is.
_Avoid_: product code

**Active product**:
A **Product** that is offered for sale. A deleted product is also inactive.
_Avoid_: enabled, published

### Ordering (order-service)

**Order**:
A **Customer**'s request to buy one or more **Order items** at the prices of the moment, in one currency.
Its status is `PENDING` → `AWAITING_PAYMENT` → `CONFIRMED`, or `CANCELLED` from any non-final state.
_Avoid_: purchase, basket, cart (no cart exists yet)

**Order item**:
One line of an **Order**: a product id and name, a quantity and the unit price, copied from the catalogue
when the order was placed.
_Avoid_: order line (except in `ReserveInventoryCommand`, where the contract calls it `OrderLine`)

**Confirmed order**:
An **Order** whose stock is reserved and whose **Payment** completed. Final.
_Avoid_: completed order, successful order

**Cancelled order**:
An **Order** that was rejected or undone. Final. Its `failureReason` says why: `INSUFFICIENT_STOCK:<productId>`,
`UNKNOWN_PRODUCT:<productId>`, `PAYMENT_FAILED:<provider reason>` or `INVENTORY_TIMEOUT`.
_Avoid_: failed order, rejected order

### Inventory (inventory-service)

**Available quantity**:
How many units of a **Product** can still be reserved. Never negative: the database refuses an oversell.
_Avoid_: stock level, on hand

**Reservation**:
Units of a **Product** held for one **Order** while it waits for **Payment**. Its status is `RESERVED`, then
either `COMMITTED` (the order was confirmed) or `RELEASED` (the order was cancelled).
_Avoid_: hold, lock, allocation

**Release**:
Giving a **Reservation**'s units back to the **Available quantity** when an **Order** is cancelled. The
order is then remembered as released, so a late reservation for it is refused (`ALREADY_RELEASED`).
_Avoid_: rollback, unreserve

### Payment (payment-service)

**Payment**:
The charge of a **Customer** for one **Order** through the external payment provider; an order has at
most one. Its status is `PENDING`, then `COMPLETED` or `FAILED`.
_Avoid_: transaction, charge

**Decline**:
The provider's refusal of a **Payment**. Its reason (`INSUFFICIENT_FUNDS`, or `DECLINED` when the provider
gives none) becomes the **Cancelled order**'s `PAYMENT_FAILED:` reason.
_Avoid_: rejection, payment error (an error is a technical failure, not a refusal)

## Architecture terms

| Term | Meaning in this project |
|---|---|
| Aggregate | The consistency unit a single transaction may change (an `Order` with its items). Its id is the Kafka key. |
| Bounded context | A part of the domain with its own model and language; here roughly one service each. |
| Command (message) | An instruction to one service (`ReserveInventoryCommand`). Owned by the receiver. |
| Event (message) | A fact that already happened (`OrderConfirmedEvent`). Owned by the producer. |
| Saga | A business process spanning services as a chain of local transactions with compensations. |
| Orchestration | One coordinator (`OrderSagaOrchestrator`) tells participants what to do. The opposite is choreography. |
| Compensation | The business-level undo of a completed step (`ReleaseInventoryCommand`). Not a rollback. |
| Outbox | Table written in the business transaction; a relay publishes its rows to Kafka afterwards. |
| Inbox | `processed_messages`: consumed message ids, written with the business change, to drop duplicates. |
| At-least-once | A message is delivered one or more times. The reason every consumer must be idempotent. |
| Idempotency key | Client-generated id sent with a create request so a retry returns the first result. |
| Read model | A store shaped for queries and fed by events (the Elasticsearch `products` index). |
| Tombstone | A document marked deleted (kept for its version) instead of physically removed. |
| DLT | Dead-letter topic `<topic>.DLT` for messages that failed all retries or are poison. |
| Exemplar | A trace id attached to a metric sample, linking a latency spike to one concrete request. |
| EDOT | Elastic Distribution of OpenTelemetry: the collector that writes OTLP data to Elasticsearch. |
