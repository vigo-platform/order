package ir.vigoapp.order.grpc;

import com.google.protobuf.Empty;
import io.grpc.ManagedChannel;
import io.grpc.Server;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.netty.shaded.io.grpc.netty.GrpcSslContexts;
import io.grpc.netty.shaded.io.grpc.netty.NettyChannelBuilder;
import io.grpc.netty.shaded.io.grpc.netty.NettyServerBuilder;
import io.grpc.netty.shaded.io.netty.handler.ssl.ClientAuth;
import io.grpc.stub.StreamObserver;
import ir.vigoapp.contracts.order.v1.CreatePlanOrderRequest;
import ir.vigoapp.contracts.order.v1.CreatePlanOrderResponse;
import ir.vigoapp.contracts.order.v1.OrderServiceGrpc;
import ir.vigoapp.contracts.order.v1.PlanQuote;
import ir.vigoapp.contracts.user.v1.ActivatePlanSubscriptionRequest;
import ir.vigoapp.contracts.user.v1.UserServiceGrpc;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Testcontainers
@AutoConfigureMockMvc
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "management.server.port=-1",
        "app.jwt.jwks-uri=https://auth.example.test/.well-known/jwks.json",
        "app.jwt.issuer=auth.example.test",
        "app.jwt.audience=vigo-api",
        "spring.kafka.bootstrap-servers=localhost:9092",
        "logging.vector.destination="
})
class OrderGrpcIT {
    @Container
    static final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:16-alpine")
            .withDatabaseName("vigo_order_service");
    private static Path tlsDirectory;
    private static long legacyOrderId;
    private static Server userServer;
    private static final ConcurrentLinkedQueue<ActivatePlanSubscriptionRequest> activations = new ConcurrentLinkedQueue<>();
    private static volatile boolean userUnavailable;

    @Autowired
    private OrderGrpcServer server;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private MockMvc mvc;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) throws Exception {
        legacyOrderId = seedVersionOneOrder();
        tlsDirectory = Files.createTempDirectory("order-grpc-tls");
        openssl("req", "-x509", "-newkey", "rsa:2048", "-nodes", "-days", "1",
                "-subj", "/CN=Test Order CA", "-keyout", "ca.key", "-out", "ca.crt");
        certificate("server", "subjectAltName=DNS:localhost\nextendedKeyUsage=serverAuth");
        certificate("user", "subjectAltName=URI:spiffe://vigo.local/service/user\nextendedKeyUsage=clientAuth");
        certificate("other", "subjectAltName=URI:spiffe://vigo.local/service/other\nextendedKeyUsage=clientAuth");
        certificate("order-client", "subjectAltName=URI:spiffe://vigo.local/service/order\nextendedKeyUsage=clientAuth");
        var tls = GrpcSslContexts.forServer(tlsDirectory.resolve("server.crt").toFile(),
                        tlsDirectory.resolve("server.key").toFile()).trustManager(tlsDirectory.resolve("ca.crt").toFile())
                .clientAuth(ClientAuth.REQUIRE).build();
        userServer = NettyServerBuilder.forPort(0).sslContext(tls).addService(new UserServiceGrpc.UserServiceImplBase() {
            @Override
            public void activatePlanSubscription(ActivatePlanSubscriptionRequest request, StreamObserver<Empty> response) {
                activations.add(request);
                if (userUnavailable) {
                    response.onError(Status.UNAVAILABLE.asRuntimeException());
                    return;
                }
                response.onNext(Empty.getDefaultInstance());
                response.onCompleted();
            }
        }).build().start();
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("app.order.grpc.port", () -> 0);
        registry.add("app.order.grpc.certificate", () -> tlsDirectory.resolve("server.crt").toString());
        registry.add("app.order.grpc.private-key", () -> tlsDirectory.resolve("server.key").toString());
        registry.add("app.order.grpc.trust-certificate", () -> tlsDirectory.resolve("ca.crt").toString());
        registry.add("app.order.fake-payment-enabled", () -> true);
        registry.add("app.order.user-grpc.host", () -> "localhost");
        registry.add("app.order.user-grpc.port", userServer::getPort);
        registry.add("app.order.user-grpc.certificate", () -> tlsDirectory.resolve("order-client.crt").toString());
        registry.add("app.order.user-grpc.private-key", () -> tlsDirectory.resolve("order-client.key").toString());
        registry.add("app.order.user-grpc.trust-certificate", () -> tlsDirectory.resolve("ca.crt").toString());
    }

    @AfterAll
    static void cleanCertificates() throws IOException {
        if (userServer != null) {
            userServer.shutdownNow();
        }
        if (tlsDirectory != null) {
            try (var files = Files.walk(tlsDirectory)) {
                for (var file : files.sorted(Comparator.reverseOrder()).toList()) {
                    Files.delete(file);
                }
            }
        }
    }

    @Test
    void persistsSnapshotAndReturnsOnlyTheOrderId() throws Exception {
        var channel = channel("user");
        try {
            var client = client(channel);
            var request = request(101, 42, 350_000);
            var order = client.createPlanOrder(request);
            assertThat(order.getOrderId()).isPositive();
            assertThat(order).isEqualTo(CreatePlanOrderResponse.newBuilder().setOrderId(order.getOrderId()).build());
            assertThat(OrderServiceGrpc.getServiceDescriptor().getMethods()).hasSize(1);
            assertThat(client.createPlanOrder(request)).isEqualTo(order);
            var stored = jdbc.queryForMap("""
                    SELECT purchase_reference, athlete_id, plan_id, coach_id, quote_title, quote_amount,
                           quote_currency, quote_duration_days, status, settled_at
                    FROM plan_orders WHERE id = ?
                    """, order.getOrderId());
            assertThat(stored).containsEntry("purchase_reference", 101L).containsEntry("athlete_id", 42L)
                    .containsEntry("plan_id", 41L).containsEntry("coach_id", 9L)
                    .containsEntry("quote_title", "برنامه تمرین").containsEntry("quote_amount", 350_000L)
                    .containsEntry("quote_currency", "IRR").containsEntry("quote_duration_days", 30)
                    .containsEntry("status", "CREATED").containsEntry("settled_at", null);
        } finally {
            close(channel);
        }
    }

    @Test
    void replaysMigratedReferenceWithTheOriginalOrderIdAndState() throws Exception {
        var channel = channel("user");
        try {
            var client = client(channel);
            assertThat(client.createPlanOrder(request(105, 42, 0)).getOrderId()).isEqualTo(legacyOrderId);
            failsWith(Status.Code.ALREADY_EXISTS, () -> client.createPlanOrder(request(105, 42, 1)));
            var stored = jdbc.queryForMap("SELECT status, version, settled_at FROM plan_orders WHERE id = ?", legacyOrderId);
            assertThat(stored).containsEntry("status", "SETTLED").containsEntry("version", 3L);
            assertThat(stored.get("settled_at")).isNotNull();
        } finally {
            close(channel);
        }
    }

    @Test
    void identicalConcurrentRequestsCreateOneOrderAndConflictingReplaysAreRejected() throws Exception {
        var channel = channel("user");
        try (var pool = Executors.newFixedThreadPool(8)) {
            var request = request(102, 42, 200_000);
            var start = new CountDownLatch(1);
            var responses = new ArrayList<Future<CreatePlanOrderResponse>>();
            for (int i = 0; i < 8; i++) {
                responses.add(pool.submit(() -> {
                    start.await();
                    return client(channel).createPlanOrder(request);
                }));
            }
            start.countDown();
            var winner = responses.getFirst().get(15, TimeUnit.SECONDS);
            for (var response : responses) {
                assertThat(response.get(15, TimeUnit.SECONDS)).isEqualTo(winner);
            }
            var client = client(channel);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM plan_orders WHERE purchase_reference = 102", Long.class))
                    .isEqualTo(1);
            failsWith(Status.Code.ALREADY_EXISTS, () -> client.createPlanOrder(request(102, 42, 300_000)));
            failsWith(Status.Code.ALREADY_EXISTS, () -> client.createPlanOrder(request(102, 43, 200_000)));
        } finally {
            close(channel);
        }
    }

    @Test
    void validatesQuoteAndCreatesZeroPriceOrdersWithoutSettlement() throws Exception {
        var channel = channel("user");
        try {
            var client = client(channel);
            var free = request(103, 42, 0);
            failsWith(Status.Code.INVALID_ARGUMENT, () -> client.createPlanOrder(request(0, 42, 0)));
            failsWith(Status.Code.INVALID_ARGUMENT, () -> client.createPlanOrder(request(103, 0, 0)));
            failsWith(Status.Code.INVALID_ARGUMENT, () -> client.createPlanOrder(request(103, 42, -1)));
            failsWith(Status.Code.INVALID_ARGUMENT, () -> client.createPlanOrder(free.toBuilder().clearQuote().build()));
            failsWith(Status.Code.INVALID_ARGUMENT,
                    () -> client.createPlanOrder(free.toBuilder().setQuote(free.getQuote().toBuilder().clearAmount()).build()));
            failsWith(Status.Code.FAILED_PRECONDITION,
                    () -> client.createPlanOrder(free.toBuilder().setQuote(free.getQuote().toBuilder().setCurrency("USD")).build()));
            var order = client.createPlanOrder(free);
            var stored = jdbc.queryForMap("SELECT quote_amount, status, settled_at FROM plan_orders WHERE id = ?", order.getOrderId());
            assertThat(stored).containsEntry("quote_amount", 0L).containsEntry("status", "CREATED")
                    .containsEntry("settled_at", null);
            assertThat(client.createPlanOrder(free)).isEqualTo(order);
        } finally {
            close(channel);
        }
    }

    @Test
    void requiresMtlsAndTheExactUserServiceIdentity() throws Exception {
        var other = channel("other");
        var anonymous = channel(null);
        try {
            failsWith(Status.Code.PERMISSION_DENIED, () -> client(other).createPlanOrder(request(104, 42, 100_000)));
            failsWith(Status.Code.UNAVAILABLE, () -> client(anonymous).createPlanOrder(request(104, 42, 100_000)));
            assertThat(jdbc.queryForObject("SELECT count(*) FROM plan_orders WHERE purchase_reference = 104", Long.class))
                    .isZero();
        } finally {
            close(other);
            close(anonymous);
        }
    }

    @Test
    void testPaymentPersistsSettlementThenRetriesActivationWithTheSameRequest() throws Exception {
        var channel = channel("user");
        long id;
        try {
            id = client(channel).createPlanOrder(request(106, 42, 350_000)).getOrderId();
        } finally {
            close(channel);
        }
        var owner = jwt().jwt(token -> token.subject("42")).authorities(new SimpleGrantedAuthority("ROLE_ATHLETE"));
        var payment = "/api/v1/orders/" + id + "/fake-payment";
        userUnavailable = true;
        try {
            mvc.perform(post(payment).with(owner)).andExpect(status().isServiceUnavailable());
        } finally {
            userUnavailable = false;
        }
        var settledAt = jdbc.queryForObject("SELECT settled_at FROM plan_orders WHERE id = ?", OffsetDateTime.class, id);
        var first = activations.element();
        assertThat(first.getPurchaseReference()).isEqualTo(106);
        assertThat(first.getOrderId()).isEqualTo(id);
        assertThat(first.getSettledAt().getSeconds()).isEqualTo(settledAt.toEpochSecond());
        assertThat(first.getSettledAt().getNanos()).isEqualTo(settledAt.getNano());
        assertThat(activations).containsExactly(first, first);
        mvc.perform(get("/api/v1/orders/" + id).with(owner)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.subscriptionActivationStatus").value("PENDING"));
        mvc.perform(post(payment).with(owner)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.subscriptionActivationStatus").value("ACTIVATED"));
        mvc.perform(post(payment).with(owner)).andExpect(status().isOk());
        assertThat(activations).containsExactly(first, first, first);
        assertThat(jdbc.queryForObject("SELECT settled_at FROM plan_orders WHERE id = ?", OffsetDateTime.class, id))
                .isEqualTo(settledAt);
    }

    @Test
    void filtersStoredOrdersAndRejectsCrossAthleteAndCancelledPayments() throws Exception {
        var channel = channel("user");
        long id;
        try {
            id = client(channel).createPlanOrder(request(107, 11, 0)).getOrderId();
        } finally {
            close(channel);
        }
        jdbc.update("UPDATE plan_orders SET status = 'CANCELLED' WHERE id = ?", id);
        var owner = jwt().jwt(token -> token.subject("11")).authorities(new SimpleGrantedAuthority("ROLE_ATHLETE"));
        var other = jwt().jwt(token -> token.subject("42")).authorities(new SimpleGrantedAuthority("ROLE_ATHLETE"));
        var route = "/api/v1/orders";
        mvc.perform(get(route).with(owner).param("planId", "41").param("status", "CANCELLED"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.items[0].orderId").value(id))
                .andExpect(jsonPath("$.data.totalElements").value(1));
        mvc.perform(get(route).with(other).param("athleteId", "11").param("status", "CANCELLED"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.totalElements").value(0));
        mvc.perform(get(route + "/" + id).with(other)).andExpect(status().isNotFound());
        mvc.perform(post(route + "/" + id + "/fake-payment").with(other)).andExpect(status().isNotFound());
        mvc.perform(post(route + "/" + id + "/fake-payment").with(owner)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ORDER_NOT_PAYABLE"));
    }

    private ManagedChannel channel(String identity) throws Exception {
        var tls = GrpcSslContexts.forClient().trustManager(tlsDirectory.resolve("ca.crt").toFile());
        if (identity != null) {
            tls.keyManager(tlsDirectory.resolve(identity + ".crt").toFile(), tlsDirectory.resolve(identity + ".key").toFile());
        }
        return NettyChannelBuilder.forAddress("localhost", server.port()).sslContext(tls.build()).disableRetry().build();
    }

    private static OrderServiceGrpc.OrderServiceBlockingStub client(ManagedChannel channel) {
        return OrderServiceGrpc.newBlockingStub(channel).withDeadlineAfter(10, TimeUnit.SECONDS);
    }

    private static void close(ManagedChannel channel) throws InterruptedException {
        channel.shutdownNow().awaitTermination(5, TimeUnit.SECONDS);
    }

    private static CreatePlanOrderRequest request(long purchaseReference, long athleteId, long amount) {
        return CreatePlanOrderRequest.newBuilder().setPurchaseReference(purchaseReference).setAthleteId(athleteId)
                .setQuote(PlanQuote.newBuilder().setPlanId(41).setCoachId(9).setTitle("برنامه تمرین")
                        .setAmount(amount).setCurrency("IRR").setDurationDays(30)).build();
    }

    private static long seedVersionOneOrder() throws Exception {
        Flyway.configure().dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                .target(MigrationVersion.fromVersion("1")).load().migrate();
        try (var connection = DriverManager.getConnection(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
             var statement = connection.createStatement();
             var row = statement.executeQuery("""
                     INSERT INTO plan_orders (subscription_id, athlete_id, plan_id, coach_id, quote_title,
                         quote_amount, quote_currency, quote_duration_days, status, version, settled_at)
                     VALUES (105, 42, 41, 9, 'برنامه تمرین', 0, 'IRR', 30, 'SETTLED', 3, statement_timestamp())
                     RETURNING id
                     """)) {
            row.next();
            return row.getLong(1);
        }
    }

    private static void failsWith(Status.Code status, org.assertj.core.api.ThrowableAssert.ThrowingCallable operation) {
        assertThatThrownBy(operation).isInstanceOfSatisfying(StatusRuntimeException.class,
                failure -> assertThat(failure.getStatus().getCode()).isEqualTo(status));
    }

    private static void certificate(String name, String extensions) throws Exception {
        Files.writeString(tlsDirectory.resolve(name + ".ext"), extensions + "\n");
        openssl("req", "-new", "-nodes", "-newkey", "rsa:2048", "-subj", "/CN=" + name,
                "-keyout", name + ".key", "-out", name + ".csr");
        openssl("x509", "-req", "-days", "1", "-in", name + ".csr", "-CA", "ca.crt", "-CAkey", "ca.key",
                "-CAcreateserial", "-extfile", name + ".ext", "-out", name + ".crt");
    }

    private static void openssl(String... args) throws Exception {
        var command = new ArrayList<>(List.of("openssl"));
        command.addAll(List.of(args));
        var process = new ProcessBuilder(command).directory(tlsDirectory.toFile()).redirectErrorStream(true).start();
        var output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        if (process.waitFor() != 0) {
            throw new IllegalStateException("Could not generate test certificate: " + output);
        }
    }
}
