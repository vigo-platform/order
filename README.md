# Vigo Order service

Order uses the Vigo User service's Java 21, Spring Boot, Maven, REST envelope,
JWT, structured logging, and release conventions. User creates plan orders
over the internal `vigo.order.v1.OrderService` gRPC contract. Athletes use
Order's REST API to review orders and complete test checkout.

## Plan order creation

Order uses `ir.vigoapp.contracts:order-grpc-contract:2.0.0`.
`CreatePlanOrder` receives the quote that User committed from its catalog before
the RPC. Flyway V1 creates `plan_orders` in `vigo_order_service`. The row stores
the plan and coach identifiers, title, `quote_amount` in whole rials,
`quote_currency`, and `quote_duration_days`. The snapshot is preserved when the
catalog changes.

The database enforces one order per User `purchase_reference`. A successful
`CreatePlanOrder` returns only `order_id`. An identical retry returns the
original ID. A different athlete or quote for the same purchase reference
returns `ALREADY_EXISTS`. New orders have status `CREATED` for both positive
and zero amounts. The only supported currency is `IRR`.

Flyway V2 renames the original reference column to `purchase_reference` and
preserves order IDs, quotes and historical states. User's V19 migration carries
the same numeric references into its purchase table. Upgrade User and Order
together so both use contract 2.0.0 for order creation.

## Order REST API

| Method and path | Behavior |
|---|---|
| `GET /api/v1/orders/{order_id}` | Returns the order status, timestamps and original plan snapshot, including price in rials, currency and duration. |
| `GET /api/v1/orders` | Returns newest orders first. Exact filters `orderId`, `purchaseReference`, `athleteId`, `planId`, `coachId`, `title`, `amount`, `currency` and `status` can be combined. Set `page` (default 0) and `size` (default 20, maximum 100). |
| `POST /api/v1/orders/{order_id}/fake-payment` | Settles the signed-in athlete's order and asks User to activate the plan. Send the ID in the path with an empty body. |

Athletes can read and pay their own orders. Admins can read all orders. An
order outside the athlete's scope returns `404`. Status values are `CREATED`
(awaiting payment), `PROCESSING` (legacy), `SETTLED` and `CANCELLED`.
Test payment starts in `CREATED`. An unsupported payment state returns `409`.

Flyway V3 tracks subscription activation separately from settlement. Order saves
`SETTLED`, `settledAt` and `subscriptionActivationStatus=PENDING` before
calling `ActivatePlanSubscription`. HTTP `200` from the payment endpoint
includes `subscriptionActivationStatus=ACTIVATED` after User confirmation.
For a gRPC timeout or transient outage, Order retries once and returns `503`
if confirmation is still pending. Repeat the same POST to resume activation
with the saved settlement time. A completed POST replay returns the prior
result. User can safely receive concurrent activation requests for the same
purchase and order. The activation status is null before checkout and on
legacy orders that lack activation tracking.

## Order-to-User activation

Order uses `ir.vigoapp.contracts:users-grpc-contract:3.1.1` to call
`vigo.user.v1.UserService/ActivatePlanSubscription` with
`purchase_reference`, `order_id` and `settled_at`. User activates the
subscription for the duration in its saved purchase quote.

Set `ORDER_FAKE_PAYMENT_ENABLED=true` in the test environment to enable payment.
Set `USER_GRPC_HOST` and `USER_GRPC_PORT` to User's internal listener (defaults
`user:50051`). For mTLS, the User server certificate needs a DNS SAN matching that host.
`USER_GRPC_TIMEOUT_MS` defaults to 2000 per attempt.
`USER_GRPC_TLS_CERTIFICATE` and `USER_GRPC_TLS_PRIVATE_KEY` point to the Order
client certificate and key. `USER_GRPC_TLS_TRUST_CERTIFICATE` points to the
CA that issued User's server certificate. User must trust the Order client
CA in its `GRPC_TLS_TRUST_CERTIFICATE` bundle and set
`GRPC_ORDER_SERVICE_IDENTITY` to the client certificate's exact URI SAN,
for example `spiffe://vigo.local/service/order`.

## User-to-Order gRPC

Order listens on port `50052` and defaults to mutual TLS. It trusts the configured
client CA and requires the User certificate's exact URI SAN, defaulting to
`spiffe://vigo.local/service/user`. Set `ORDER_GRPC_TLS_CERTIFICATE`,
`ORDER_GRPC_TLS_PRIVATE_KEY`, and `ORDER_GRPC_TLS_TRUST_CERTIFICATE` for Order.
The server certificate's DNS SAN must match the name User dials, for example
`order` on the shared Docker network. The gRPC port stays on the shared network.

In User, point `ORDER_GRPC_HOST` to `order` and use the same
`ORDER_GRPC_PORT`. Configure User's `ORDER_GRPC_TLS_CERTIFICATE` and
`ORDER_GRPC_TLS_PRIVATE_KEY` with its client certificate/key. Point User's
`ORDER_GRPC_TLS_TRUST_CERTIFICATE` to the CA that issued the Order server
certificate. Host runs can use `127.0.0.1` for the bind address and a
certificate with a SAN matching the host used by User.

### Development Plaintext

Set `SPRING_PROFILES_ACTIVE=dev` and `ORDER_GRPC_DEV_PLAINTEXT_ENABLED=true`
in both services. In User, also set `GRPC_DEV_PLAINTEXT_ENABLED=true` and
`ORDER_GRPC_HOST=order`. This configures Plaintext for `CreatePlanOrder`
and `ActivatePlanSubscription`. For host runs, use `127.0.0.1` for the two
clients' destination hosts. Use the base Compose files on a trusted
Development network. Certificate paths and `.keys` are optional in this mode.
Use the updated User and Order builds together.

### Production mTLS

Set `SPRING_PROFILES_ACTIVE=prod` in both services and leave the Plaintext
flags disabled. Configure the certificate paths and SPIFFE identities above.
To mount PEM files in Order's standalone Compose, set the paths under
`/app/.keys` and start it with the mTLS overlay. `ORDER_KEYS_DIR` overrides
the default host directory `./.keys`.

```bash
docker compose -f compose.yml -f compose.mtls.yml up -d
```

## Security

Auth issues access tokens. Send them as `Authorization: Bearer <token>`.
Order verifies the `RS256` signature against Auth's JWKS and validates the
`at+jwt` header, configured issuer and audience, expiry and not-before time,
`token_use=access`, and the positive numeric user ID in `sub`. The ID is a
canonical decimal string. The signed `roles` claim contains a non-empty array
of `ATHLETE`, `COACH`, or `ADMIN` values and maps to Spring's `ROLE_*` authorities.

The security chain is stateless and denies routes by default. Identity comes
from the verified token. API errors use User's `success`, `code`, `message`,
`messageFa`, `data`, and `timestamp` envelope, including bilingual 401 and 403
responses. User also intersects token roles with the current account and
checks its status against its own database. In Order, roles and identity
currently have the lifetime of the signed token. Mutations that require
immediate account-status or role enforcement need an authoritative User
lookup as part of their integration.

## Build and run

Configure your Maven settings server `github-vigo-contracts` with GitHub
Packages read access to `vigo-platform/api-contracts`. For Docker builds,
`MAVEN_SETTINGS_FILE` points to the host settings file that BuildKit mounts as a
secret. It defaults to `~/.m2/settings.xml`. For the full gRPC integration tests,
use Docker and OpenSSL.

```bash
./mvnw -B -ntp verify
./mvnw -B -ntp -P integration verify
```

For Development, copy `.env.example` to `.env` and fill in the Order database credentials.
Set `APP_NETWORK_NAME` to the Docker network shared with PostgreSQL, Kafka,
Auth, and the monitoring stack. Use a dedicated `vigo_order_service` PostgreSQL
database, provisioned by the development stack's initialization script or by
the database administrator. Flyway manages schema migrations and Hibernate
validates mappings. Use `src/main/resources/db/migration` for Order migrations.

```bash
docker compose up --build -d
docker compose exec order curl -fsS http://127.0.0.1:8087/actuator/health/readiness
```

For a host process, export the environment variables and use endpoints
reachable from the host, such as `jdbc:postgresql://localhost:5432/vigo_order_service`
and `http://localhost:8084/.well-known/jwks.json`. Set `KAFKA_BOOTSTRAP_SERVERS`
to the host listener advertised by the broker. Spring does not read `.env`
automatically. Run `./mvnw spring-boot:run` after exporting the variables.
`JWT_ISSUER` and `JWT_AUDIENCE` must match the Auth deployment independently
of the JWKS URL. Use a trusted HTTPS JWKS endpoint outside the local network.

The app defaults to `8086`. Compose publishes it on loopback. The app expects an
edge proxy to set forwarded headers and overwrite client-supplied values.
Actuator uses a separate management listener on `8087`, bound to loopback
for host runs and internal to the Docker network under Compose.
The Docker health check calls `/actuator/health`. Use `/actuator/health/liveness`
for liveness and `/actuator/health/readiness` for application, database and gRPC readiness.
The Prometheus target on the shared network is `order:8087/actuator/prometheus`.

## Logging

Host runs use the User terminal format and send structured JSON to Vector at
`localhost:5044`. Override the address with `LOGGING_VECTOR_DESTINATION` or
set it to an empty value for terminal output only. Docker uses JSON on stdout,
`service_name=order`, and the same `logging=true` collector label as User.

Use SLF4J key/value fields for events. Security and API failures use
`event`, `result`, `status`, and `http_method`, with the verified `actor_user_id`
and matched route template when available. Keep authorization headers,
tokens, request bodies, raw URLs, and payment details out of application logs.

## GitHub Actions

`Test` verifies and packages the service on pull requests, pushes to
`main`, and manual runs, including PostgreSQL and mutual TLS tests. Both
workflows use the GitHub Actions token when this repository has package read
access. Repository secrets `MAVEN_USERNAME` and `MAVEN_TOKEN` can supply separate
registry credentials. `Docker Build & Push` publishes
`logtaha/vigo-order-service` using the `DOCKERHUB_USERNAME` and
`DOCKERHUB_TOKEN` repository secrets. The `build-and-push` Git tag or an
empty manual tag publishes `sha-<short-sha>`. The Git tag
`build-and-push-<version>` or a manual version publishes both that version
and `latest`.
