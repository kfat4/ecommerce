---
name: code-context
description: Find how code is connected before reading many files - the flow catalog for anything that crosses a service boundary (Kafka topics, HTTP calls, gateway routes, saga steps), the graphify code graph for Java structure inside the repo (who uses a class, what a change affects, how two classes connect). Use before an impact analysis, a refactor, a review of a contract or listener change, or when asked how two parts of the code relate.
---

# Code context: catalog first, graph second, code always

Two cheap maps exist so you do not have to grep the whole repository. Both are summaries: verify in code
before you act on or report anything they say.

## 1. Crosses a service boundary? Read the flow catalog

`docs/architecture/04-akis-katalogu.md` lists every topic (producer and consumer class, idempotency
mechanism, key), every sync HTTP call (timeouts, retry, circuit breaker), every gateway route and what the
saga does on each reply or timeout. Questions like "who consumes `order.events`", "what calls
`/internal/products`" or "what happens when payment times out" start there.

graphify cannot answer them: it has zero service-to-service edges. Kafka topics, `lb://` routes and SQL
are invisible to it.

## 2. Java structure inside the repo? Ask graphify

Only for "who imports or calls this class", "what does changing this record affect", "how is A connected
to B" within code that references each other directly.

1. `command -v graphify` - if missing, skip this section and use grep. Never install it yourself and never
   run `graphify install` (see `docs/ai/graphify.md`).
2. Refresh if Java changed since the graph was built (about 3 seconds):
   ```bash
   c=$(python3 -c 'import json; print(json.load(open("graphify-out/graph.json"))["built_at_commit"])')
   git diff --quiet "$c" -- '*.java' 2>/dev/null && [ -z "$(git ls-files -o --exclude-standard -- '*.java')" ] || make graph
   ```
3. Query:
   - `graphify affected <Name>` - what depends on it (best use: contract and shared-lib changes)
   - `graphify explain <Name>` - its direct connections
   - `graphify path "<from id>" "<to id>"` - shortest directed path
   - `graphify query "<question>" --budget 1200` - noisy; last resort
   On `Ambiguous`, rerun with the full id from the list.
4. Read the result with care:
   - Edges are mostly import-level; `INFERRED` edges are guesses.
   - Same-package `Foo.class` references are missed (e.g. `affected ReserveInventoryCommand` does not list
     `MessageTypes`): also `grep -rln "<Name>" --include='*.java' .` before you call the list complete.
   - No path does not mean no connection (check the catalog).
   - An `--undirected` path through a shared class (`OutboxPublisher`, `JdbcTemplate`) is not a message flow.

## 3. Keep the maps honest

- **Never stage `graphify-out/`** in a feature change. Refreshing and querying rewrite tracked files there.
  Before committing, the main session runs `git restore graphify-out/ && git clean -fdq graphify-out/`.
  Committing a refreshed graph is its own `chore:` commit, only when the user asks.
- If your change adds, removes or moves a topic, `@KafkaListener`, `outbox.publish` call, HTTP client,
  `/internal/**` endpoint or gateway route, update `04-akis-katalogu.md` in the same change and run the
  checks in its last section.
- In your report, say which map you used and what you confirmed in code.
