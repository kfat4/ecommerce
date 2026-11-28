# E-commerce Microservices

Reference e-commerce backend (Spring Boot 4.0.9, Java 25, Spring Cloud 2025.1.4, Maven multi-module).
It has two jobs: be a realistic architecture to learn from, and be the playground where the owner practises
agentic development. The owner is a senior Java developer growing into a microservices architect.

## Language

- Talk to the user in **Turkish**. Docs under `docs/` are Turkish.
- Code, comments, commit messages, identifiers, logs and files under `.claude/` are **English**.

## Commands

```bash
./mvnw -q -DskipTests package                 # compile everything
./mvnw test                                   # all unit tests (no Docker needed)
./mvnw -pl services/order-service -am test    # one module + what it depends on
./mvnw verify                                 # + Testcontainers ITs (*IT, failsafe; need a working Docker)
docker compose config -q                      # validate compose after editing it
docker compose up -d --build                  # core stack                      (make up)
docker compose --profile observability up -d  # + Kibana, Prometheus, Grafana   (make up-obs)
scripts/smoke-test.sh                         # end-to-end order through the gateway (make smoke)
make console                                  # API console at http://localhost:5500 (tools/api-console)
make up-db-ui                                 # pgAdmin :5050, mongo-express :8091, RedisInsight :5540 (compose)
make k8s-up                                   # same images on Docker Desktop Kubernetes via Helm (run `make down` first)
make k8s-ui                                   # port-forward cluster UIs to 127.0.0.1: Kafka UI 8090, pgAdmin 5050, mongo-express 8091, RedisInsight 5540
make graph                                    # optional local code graph (static Java; no Kafka/HTTP/SQL links): docs/ai/graphify.md
```

`make help` lists the shortcuts. CI (`.github/workflows/ci.yml`) runs `verify`, config validation and the
smoke test on every pull request.

Run the narrowest test that proves the change, then the full `./mvnw test` before saying "done".
Docker is often not running on this machine: if you could not start the stack, say so plainly. A hung Docker
Desktop makes `./mvnw verify` stall in the first `*IT` (Testcontainers waits on the socket); use `./mvnw test`.

## Layout

```
libs/common-lib          contracts (events/commands), outbox, inbox, idempotency, security, web, messaging
libs/observability-lib   OTel logs+traces, Prometheus registry, shared logback, low-precedence defaults
services/<name>          one Spring Boot app each: api/ application/ domain/ (+ saga/, outbox/, client/ ...)
infra/                   observability configs, postgres init, wiremock, pom template
deploy/helm/ecommerce    Helm chart: services + infrastructure for Kubernetes (ADR-0009)
tools/api-console        browser console to call the API and watch the saga
scripts/                 smoke test, guard-hook test
docs/                    architecture, ADRs, roadmap (Turkish)
.claude/                 agents, skills, rules, hooks, shared memory
```

| Service | Port | Store | Role |
|---|---|---|---|
| api-gateway | 8080 | Redis (rate limit) | only public entry; JWT check, routing, retry on GET, circuit breaker |
| discovery-server | 8761 | – | Eureka registry |
| auth-service | 8086 | PostgreSQL `auth_db` | users, login, JWT issuing |
| product-service | 8081 | MongoDB `product_db` + Redis cache | catalogue, Mongo outbox → `product.events` |
| inventory-service | 8083 | PostgreSQL `inventory_db` | stock reservation (PL/pgSQL procedures) |
| order-service | 8082 | PostgreSQL `order_db` | orders + saga orchestrator |
| payment-service | 8084 | PostgreSQL `payment_db` | payments, calls external provider (WireMock) |
| notification-service | 8085 | MongoDB `notification_db` | reacts to `order.events` |
| search-service | 8087 | Elasticsearch `products` alias | CQRS read model fed by `product.events` |

## Architecture rules (do not break without an ADR)

1. **Database per service.** No service reads another service's tables or collections. Data crosses a
   boundary only through a public API or an event.
2. **State change + message = one local transaction.** Never call `KafkaTemplate.send` from business code.
   Publish through `OutboxPublisher` (PostgreSQL) or `MongoOutboxPublisher` inside the transaction.
3. **Every consumer is idempotent.** Delivery is at-least-once. Use `ProcessedMessageStore.markProcessed`
   in the same transaction as the business change, or a naturally idempotent write (search-service uses
   Elasticsearch external versioning).
4. **Contracts live in `common-lib/contracts`** and are registered in `MessageTypes`. Changes must be
   backward compatible: add optional fields, never rename or remove. A breaking change is a new type.
5. **Commands that create something over HTTP require `Idempotency-Key`** (`ecommerce.idempotency.paths`).
6. **Sync calls between services need a timeout, retry (idempotent calls only) and a circuit breaker.**
   Prefer events over sync calls; a sync call is a runtime coupling.
7. **Only the gateway is public.** `/internal/**` is never routed. Services trust the JWT, not the network.
8. **Schema belongs to Flyway.** Applied migrations are immutable: add `V<n+1>__*.sql`, never edit an old one.
9. **Observable by default.** New flows get logs with context, are covered by tracing, and expose a metric
   if someone would want to alert on them. Metric tags must be low-cardinality (never ids or free text).
10. **Secrets never enter the repo.** Config comes from the environment; `.env.example` holds placeholders only.

Why each rule exists is in `docs/adr/`. Read the relevant ADR before changing a rule's area.

## How to work here

- **Find connections before reading files.** Cross-service links (topics, HTTP calls, routes, saga):
  `docs/architecture/04-akis-katalogu.md`. Java structure inside the repo: graphify (`code-context` skill).
  Both are summaries; verify in code.
- **Think before coding.** State assumptions. If a request has two reasonable readings, say which you chose.
  Ask only when a wrong guess would be expensive.
- **Simplicity first.** Write the least code that solves the stated problem. No speculative abstraction,
  no config knobs nobody asked for. This is a teaching codebase: readable beats clever.
- **Surgical changes.** Touch what the task needs. Match the surrounding style. Mention unrelated problems
  you notice instead of fixing them silently.
- **Goal-driven.** Turn the task into something checkable (a failing test, a command that must pass) and
  loop until it passes. Report what you verified and what you could not.
- **Teach while you build.** After a non-trivial change, explain in Turkish what pattern was applied, why,
  what the trade-off is and which production concern it addresses. Link the file and line.
- **Decisions leave a trace.** An architectural choice gets an ADR (`/write-adr`). A gotcha that cost real
  time goes into shared memory (`/remember`).
- **Words are agreed once.** When a design or review settles what a domain word means (or exposes two words
  for one thing), update the domain language in `.claude/memory/glossary.md` in the same change, not later.
  Challenge a term that contradicts it.

## Git

Every change follows the same flow (owner's rule since 2026-11-15):

1. **Branch from an up-to-date `main`**: `feat/…`, `fix/…`, `docs/…`. One branch per piece of work.
2. **Commit on the branch.** Small, single-topic commits.
3. **Merge the branch into `develop` and prove it works there**: `./mvnw test`, and for runtime changes
   the stack plus `make smoke`. `develop` is the integration branch; nothing is fixed directly on it.
4. **Push the feature branch and open a PR from it to `main`** (never from `develop`, never stacked on
   another feature branch: every PR targets `main`).
5. **The owner merges to `main`.** Never merge or push to `main`, never enable auto-merge.
6. **Never delete branches**, local or remote.

Anything outside this flow (force-push, pushing `develop`, rewriting published history) needs the owner's
explicit go-ahead.
- The commit identity is the GitHub noreply address already set in this repo. Do not change it.
- Never stage `.env*` (except `.env.example`), keys, certificates or anything with personal data.
- Learning material is local-only: never commit it or `git add -f` the learning paths in `.gitignore`.

## Agent team

Specialists live in `.claude/agents/`. Delegate when the work matches; keep small edits in the main session.

| Agent | Use for |
|---|---|
| `solution-architect` | design options, service boundaries, ADR drafts; read-only on code |
| `java-backend-developer` | implementing features and fixes in services and libs |
| `test-engineer` | unit, slice, Testcontainers and contract tests; reproducing bugs |
| `code-reviewer` | reviewing a diff against the rules above |
| `security-reviewer` | authn/authz, secrets, injection, PII in logs |
| `platform-engineer` | Docker, compose, CI/CD, Kubernetes, config |
| `sre-observability` | metrics, alerts, dashboards, tracing, SLOs, incident analysis |

A multi-step feature is orchestrated by the main session with superpowers: `superpowers:brainstorming` →
`superpowers:writing-plans` → `superpowers:subagent-driven-development`, dispatching the agents above where
they fit (design → implement → test → review). Project rules win over the skills:

- Show the design to the user and wait for their agreement before any implementation.
- One writer per set of files; never two agents editing the same files.
- Subagents never commit or push. The main session runs `./mvnw test` itself before reporting done.
- Finish with the Git flow below and record lessons with `/remember`. `finishing-a-development-branch` and
  `using-git-worktrees` follow that flow too: never merge into `main`, never delete a branch.

## Memory

Shared, committed project memory is imported below and is part of every session. Protocol and layers:
`docs/ai/hafiza-sistemi.md`. Treat memory as a claim to verify, not as truth: check the code before acting on it.

@.claude/memory/MEMORY.md
