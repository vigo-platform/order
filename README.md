# Vigo Order service

Order uses the Vigo User service's Java 21, Spring Boot, Maven, REST envelope,
JWT, structured logging, and release conventions. Its infrastructure is ready
for Order-specific migrations and Kafka producers. The current HTTP surface
consists of management probes and metrics. The internal `vigo.order.v1.OrderService`
contract in `api-contracts/grpc/order.proto` requires mTLS and User service
authorization. Its purchase and payment handlers are outside this scaffold.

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

```bash
./mvnw -B -ntp verify
```

Copy `.env.example` to `.env` and fill in the Order database credentials.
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
for liveness and `/actuator/health/readiness` for application and database readiness.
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
`main`, and manual runs. `Docker Build & Push` publishes
`logtaha/vigo-order-service` using the `DOCKERHUB_USERNAME` and
`DOCKERHUB_TOKEN` repository secrets. The `build-and-push` Git tag or an
empty manual tag publishes `sha-<short-sha>`. The Git tag
`build-and-push-<version>` or a manual version publishes both that version
and `latest`.
