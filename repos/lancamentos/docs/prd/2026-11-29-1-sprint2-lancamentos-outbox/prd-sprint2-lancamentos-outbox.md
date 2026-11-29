---
project: lancamentos
---

# PRD: Sprint 2 — Microsserviço A · Lançamentos (POST /lancamentos + Transactional Outbox)

## 1. Introduction/Overview

Esta é a Sprint 2 da solução **Fluxo de Caixa (CQRS)** — o caminho de escrita do Microsserviço A (**Lançamentos**). Hoje o serviço A é um scaffold com contrato CDC `lancamento.criado` congelado, logging JSON e health check, mas **sem** endpoint de escrita e **sem** persistência.

A Sprint 2 entrega o núcleo transacional:

1. `POST /lancamentos` — grava um lançamento (ENTRADA | SAIDA) e retorna `201`;
2. **Transactional Outbox** — o lançamento e o evento `lancamento.criado` são gravados **na mesma transação** (sem dual-write DB↔Kafka);
3. **Outbox worker (relay)** — publica os eventos pendentes no Kafka com entrega **at-least-once**, respeitando o contrato CDC já congelado (`schemaVersion=1`).

O consumidor (Microsserviço B · Consolidado) e a projeção de saldo ficam para a Sprint 3; este PRD cobre **apenas a escrita**.

## 2. Goals

- Expor `POST /lancamentos` que valida, persiste e retorna o lançamento criado (`201 Created`).
- Garantir **atomicidade**: `lancamento` + `outbox_event` na **mesma transação** (Transactional Outbox — premissa do roadmap).
- Publicar `lancamento.criado` no Kafka com **at-least-once**, exatamente conforme o contrato CDC (ADR-0015, `schemaVersion=1`).
- Não usar ORM (Hibernate/JPA) no núcleo transacional — JDBI + Spring Data JDBC (ADR-0006/0008).
- Não criar lib compartilhada A↔B (ADR-0015): o contrato CDC é o único acoplamento em runtime.
- Manter cobertura JaCoCo ≥ 80% (linhas) no núcleo outbox/endpoint.
- Versionar o schema do banco com **Flyway** (SQL-first).

## 3. User Stories

### US-001: Schema do banco + modelo de domínio (Flyway)

**type:** feature

**required_intelligence:** "pro"

**Description:** As a desenvolvedor, quero o schema versionado e o modelo de domínio de `Lançamento` persistido, para que a escrita tenha uma base de dados estável e testável.

**Acceptance Criteria:**

- [x] Adicionar dependência `flyway-core` + `flyway-database-postgresql` ao `pom.xml`.
- [x] Migration `V1__create_lancamento_outbox.sql` cria: - `lancamento`: `id uuid PK`, `tipo varchar CHECK (tipo IN ('ENTRADA','SAIDA'))`,   `valor numeric(19,2) CHECK (valor > 0)`, `data timestamptz`, `descricao varchar(255)`,   `criado_em timestamptz NOT NULL DEFAULT now()`. - `outbox_event`: `id uuid PK` (= eventId), `aggregate_id uuid NOT NULL` (= lancamento.id), `topic varchar NOT NULL`, `payload jsonb NOT NULL`, `schema_version int NOT NULL DEFAULT 1`, `status varchar CHECK (status IN ('PENDING','PUBLISHED')) DEFAULT 'PENDING'`, `tentativas int NOT NULL DEFAULT 0`, `created_at timestamptz DEFAULT now()`, `published_at timestamptz NULL`.
- [x] Enum `TipoLancamento` (`ENTRADA`, `SAIDA`) e record/entidade `Lancamento` no pacote `domain`.
- [x] Repositório JDBI (SQL Object) capaz de `INSERT` em `lancamento` e `outbox_event`.
- [x] Migration sobe limpa em banco vazio (Testcontainers PostgreSQL).
- [x] `mvn -pl repos/lancamentos test` verde (JaCoCo ≥ 80% nas novas classes).

### US-002: Endpoint POST /lancamentos com Transactional Outbox

**type:** feature

**required_intelligence:** "pro"

**Description:** As um cliente, quero criar um lançamento via `POST /lancamentos`, para registrar uma entrada ou saída no fluxo de caixa com garantia de consistência entre o banco e o evento publicado.

**Acceptance Criteria:**

- [x] Controller expõe `POST /lancamentos` aceitando `{ tipo, valor, data, descricao }` (JSON).
- [x] Validação (`jakarta.validation`): `tipo` ∈ {`ENTRADA`,`SAIDA`}, `valor > 0`, `descricao` não-vazia e `data` ISO-8601 — `400 Bad Request` com corpo de erro em caso de violação.
- [x] Service transacional grava `lancamento` **e** `outbox_event` (payload do contrato CDC, `schemaVersion=1`, `eventId` UUID, `eventType=lancamento.criado`, `occurredAt` ISO-8601) **na mesma transação** JDBI — sem enviar ao Kafka diretamente.
- [x] Retorna `201 Created` com header `Location: /lancamentos/{id}` e corpo com o lançamento criado.
- [x] Falha de persistência retorna `500` e **não** publica nada (rollback atômico).
- [x] Teste unitário do service (mock do repositório) + teste de integração (Testcontainers PostgreSQL) provando que `lancamento` e `outbox_event` são commitados juntos (TDD RED → GREEN).
- [x] `mvn -pl repos/lancamentos test` verde.

### US-003: Outbox worker (relay) — publica no Kafka

**type:** feature

**required_intelligence:** "pro"

**Description:** As um operador do sistema, quero que os eventos pendentes do outbox sejam publicados no Kafka automaticamente, para que o consumidor B receba `lancamento.criado` com entrega at-least-once e sem dupla publicação concorrente.

**Acceptance Criteria:**

- [x] Componente `OutboxRelay` com `@Scheduled` poll do outbox: `SELECT ... FROM outbox_event WHERE status = 'PENDING' ORDER BY created_at LIMIT :batch FOR UPDATE SKIP LOCKED`.
- [x] Para cada evento pendente: publica no tópico `lancamento.criado` (key = `aggregate_id`, value = `payload`) via `KafkaTemplate`.
- [x] Publicação com sucesso → `status='PUBLISHED'` + `published_at=now()` na mesma transação do claim.
- [x] Falha de publicação → mantém `PENDING` e incrementa `tentativas` (retry no próximo tick, at-least-once).
- [x] `schemaVersion` publicado é sempre `1` (asserção do contrato CDC).
- [x] Teste unitário do relay (mock `KafkaTemplate`; cobre sucesso, falha e incremento de `tentativas`) + teste de integração (Testcontainers PostgreSQL + broker Kafka de teste) provando o evento publicado no tópico `lancamento.criado`.
- [x] `mvn -pl repos/lancamentos test` verde (JaCoCo ≥ 80% no relay).

## 4. Functional Requirements

- FR-1: `POST /lancamentos` valida e persiste um lançamento e retorna `201 Created` com `Location`.
- FR-2: A gravação de `lancamento` e `outbox_event` é **atômica** (mesma transação) — Transactional Outbox.
- FR-3: O payload do outbox segue exatamente o contrato CDC `lancamento.criado` (`schemaVersion=1`, `eventId`, `eventType`, `occurredAt`, `lancamento{id,tipo,valor,data,descricao}`).
- FR-4: O `OutboxRelay` publica eventos `PENDING` no tópico `lancamento.criado` com at-least-once.
- FR-5: Falha de publicação mantém o evento `PENDING` para reprocessamento, incrementando `tentativas`.
- FR-6: O claim com `FOR UPDATE SKIP LOCKED` evita processamento concorrente duplicado entre instâncias do A.
- FR-7: Flyway versiona o schema (`V1__create_lancamento_outbox.sql`).
- FR-8: Logs estruturados JSON reusam `CorrelationIdFilter` e `SensitiveDataMasker` (sem dados sensíveis — LGPD §2.1).

## 5. Non-Goals (Out of Scope)

- **Idempotência no `POST /lancamentos`** (header `Idempotency-Key`) — **deferida**: dedup fica no Inbox do B (Sprint 3) e resiliência/retry no cliente na Sprint 4.
- `GET /lancamentos` (leitura) — Sprint 3/B.
- Consumer Kafka, Inbox e projeção de saldo — Sprint 3.
- e2e funcional A→Kafka→B — Sprint 6 (junto com a correção do wrapper `./mvnw`, que permanece deferida).
- Debezium/CDC ou MSK Connect para o relay — rejeitado (ADR-0014); o relay é **in-process** (`@Scheduled`).
- Segurança de borda (API Gateway, WAF, Cognito) — Sprint 4.
- Correção do wrapper `./mvnw` (`.mvn/wrapper/maven-wrapper.properties`) — permanece **deferida** para a Sprint 6.

## 6. Design Considerations

- Reusar a estrutura de pacotes já existente: `domain` (modelo), `application` (caso de uso), `infra` (controller, persistência, relay, logging).
- Reusar `CorrelationIdFilter` (MDC) e `SensitiveDataMasker` já implementados no serviço A.
- Regra anti-monólito distribuído (ADR-0015): **nenhuma** lib compartilhada A↔B — o único acoplamento é o contrato CDC `lancamento.criado`.

## 7. Technical Considerations

- **Stack:** Java 21 · Spring Boot 3.4.x · JDBI3 (SQL Object) + Spring Data JDBC · Spring Kafka · Flyway · PostgreSQL.
- **Transactional Outbox:** transação única grava `lancamento` + `outbox_event` (JDBI `@Transaction`).
- **Outbox relay:** `@Scheduled` + `SELECT ... FOR UPDATE SKIP LOCKED` (batch) — at-least-once, sem processamento duplicado concorrente.
- **Kafka:** tópico `lancamento.criado`, key = `aggregate_id` (ordenação por chave), value = `payload` JSON.
- **Testes de integração:** Testcontainers PostgreSQL + broker Kafka de teste. JaCoCo ≥ 80% (linhas).
- **CDC:** contrato `lancamento.criado` já congelado (`src/test/resources/contracts/*.groovy`, ADR-0015); o produtor publica exatamente o corpo do contrato, `schemaVersion=1`.
- **ADR proposta:** registrar **ADR-0018 — Transactional Outbox (relay in-process, `FOR UPDATE SKIP LOCKED`)**, consolidando a decisão de implementação do relay (em linha com ADR-0014, que rejeitou MSK Connect).

## 8. Success Metrics

- 100% dos lançamentos aceitos produzem exatamente um `outbox_event` commitado na mesma transação.
- 100% dos eventos `PENDING` são eventualmente publicados (at-least-once), sem perda em falha de Kafka.
- Cobertura JaCoCo ≥ 80% (linhas) mantida no núcleo outbox/endpoint.
- Contrato CDC do produtor permanece verde (asserção `schemaVersion=1`).

## 9. Open Questions

- Precisão monetária de `valor`: adotar `numeric(19,2)` (centavos)? Proposto como default.
- Tamanho do batch e `fixedDelay` do relay: default `batch=100`, `fixedDelay=5000ms` configurável por env?
- Resposta `201` + `Location: /lancamentos/{id}` (proposto) ou `202 Accepted`?
- Confirmar registro da **ADR-0018** (relay in-process) como parte desta sprint.
