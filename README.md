# EventHub · Ticketing System

[![Java](https://img.shields.io/badge/Java-21-ED8B00?logo=openjdk&logoColor=white)](https://openjdk.org/)
[![Spring Boot](https://img.shields.io/badge/Spring_Boot-3.3-6DB33F?logo=springboot&logoColor=white)](https://spring.io/projects/spring-boot)
[![PostgreSQL](https://img.shields.io/badge/PostgreSQL-15-4169E1?logo=postgresql&logoColor=white)](https://www.postgresql.org/)
[![Redis](https://img.shields.io/badge/Redis-7-DC382D?logo=redis&logoColor=white)](https://redis.io/)

Aplicação de reserva e venda de ingressos com interface web e API REST. O foco está nos problemas centrais desse domínio: **disputa por assentos, idempotência de pagamentos e consistência quando o gateway falha**.

![Lista de eventos](docs/screenshots/eventos.png)

## Telas

| Mapa de assentos | Reserva e pagamento | Pagamento recusado |
|---|---|---|
| ![Mapa de assentos](docs/screenshots/assentos.png) | ![Reserva](docs/screenshots/reserva.png) | ![Pagamento recusado](docs/screenshots/pagamento-recusado.png) |

<sub>As três telas acima são prévias montadas com o CSS do projeto e dados de exemplo. Para substituir por capturas da aplicação em execução, use <code>scripts/capturar_prints.py</code>.</sub>

## Funcionalidades

- Catálogo de eventos com busca, ordenação e filtro por categoria.
- Mapa de assentos por setor, atualizado periodicamente.
- Reserva temporária com contagem regressiva e uma única extensão de prazo.
- Pagamento simulado, com nova tentativa após recusa.
- Reconciliação automática de pagamentos sem resposta.
- API REST documentada com OpenAPI/Swagger e health check com Actuator.

## Início rápido

Requisito: Docker com Compose.

```bash
docker compose --profile app up --build
```

| Serviço | Endereço |
|---|---|
| Aplicação | http://localhost:8080 |
| Swagger UI | http://localhost:8080/docs |
| Health check | http://localhost:8080/api/actuator/health |

Para desenvolvimento local (JDK 21 e Maven 3.9+):

```bash
docker compose up -d postgres redis
SEED_ENABLED=true mvn spring-boot:run          # Linux e macOS
```

No PowerShell, defina `$env:SEED_ENABLED="true"` antes de executar o Maven.

## Arquitetura

```text
Thymeleaf / API REST → Controllers → Services → Repositories → PostgreSQL
                                        ├──→ Redis (locks distribuídos)
                                        └──→ PaymentGateway (simulado)
```

**Stack:** Java 21, Spring Boot 3.3, Spring Data JPA, Flyway, Thymeleaf, PostgreSQL, Redis, JUnit 5 e Testcontainers.

## Garantias de consistência

**Assentos.** Lock distribuído no Redis, `SELECT ... FOR UPDATE` em ordem fixa (evento, assento, reserva) e índice único para uma só reserva ativa por assento. Só eventos publicados e ainda não iniciados aceitam reservas.

**Pagamentos.** O fluxo tem três etapas:

1. O pagamento é gravado como `PENDING` antes da cobrança.
2. O gateway é chamado fora da transação, com tempo limite de espera.
3. O resultado é registrado: `COMPLETED` (assento vendido) ou `FAILED` (reserva mantida para nova tentativa).

Enquanto houver um pagamento `PENDING`, o assento não é liberado por cancelamento nem por expiração. A rotina de reconciliação consulta o gateway e resolve a pendência. O banco permite várias tentativas recusadas, mas apenas uma em aberto ou concluída por reserva.

**Gateway real.** Antes de integrar um provedor, configure o timeout do cliente HTTP, envie `paymentId` como chave de idempotência e só retorne `NOT_FOUND` quando houver certeza de que nada foi cobrado. O simulador guarda as aprovações em memória e as perde ao reiniciar.

## API

| Método | Endpoint | Descrição |
|---|---|---|
| `GET` | `/api/events`, `/api/events/{id}` | Consulta de eventos |
| `GET` | `/api/events/{id}/seats` | Mapa de assentos |
| `POST` | `/api/reservations` | Cria uma reserva |
| `GET` / `DELETE` | `/api/reservations/{token}` | Consulta ou cancela |
| `POST` | `/api/reservations/{token}/confirm` | Estende o prazo (uma vez) |
| `GET` | `/api/reservations/{token}/validate` | Verifica a validade |
| `POST` | `/api/payments` | `201` concluído, `202` em processamento |
| `GET` | `/api/payments/idempotency/{key}` | Consulta pela chave |
| `GET` | `/api/payments/reservation/{token}` | Última tentativa da reserva |
| `GET` / `POST` | `/internal/expire-reservations` | Reconcilia e expira (Bearer `CRON_SECRET`) |

## Configuração

Todas as variáveis estão em [`.env.example`](.env.example).

| Variável | Padrão | Finalidade |
|---|---|---|
| `RESERVATION_TIMEOUT_MINUTES` | `10` | Duração da reserva |
| `PAYMENT_GATEWAY_TIMEOUT_MS` | `8000` | Espera máxima pelo gateway |
| `RECONCILIATION_AFTER_MS` | `120000` | Idade mínima para reconciliar; maior que o timeout |
| `EXPIRATION_JOB_ENABLED` | `true` | Job de reconciliação e expiração |
| `CRON_SECRET` | vazio | Habilita o endpoint interno |

## Testes

```bash
mvn test      # unitários
mvn verify    # unitários e integração (requer Docker)
```

Os testes de integração usam PostgreSQL e Redis reais para exercitar concorrência, idempotência, recusa, timeout e reconciliação. O GitHub Actions executa o mesmo pipeline.

## Limitações e próximos passos

- Não há autenticação, limite de reservas por usuário nem proteção CSRF. **Não exponha a aplicação em produção neste estado.**
- O gateway é simulado; reembolso ainda não foi implementado.
- Planejados: painel administrativo, compra de vários assentos e ingresso com QR Code.
- Atualizar o Spring Boot para uma linha com suporte.

## Licença

Este projeto ainda não define uma licença.
