package me.firestone82.solaxmanager.inverter.cloud;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import me.firestone82.solaxmanager.common.IntegrationMode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class SolaxCloudClientTest {

    private HttpServer server;
    private final AtomicInteger tokens = new AtomicInteger();
    private final AtomicInteger commands = new AtomicInteger();
    /** The one token the fake cloud accepts - like the real one, only the newest is valid. */
    private volatile String validToken;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/openapi/auth/oauth/token", exchange -> {
            validToken = "token-" + tokens.incrementAndGet();
            reply(exchange, "{\"code\":0,\"result\":{\"access_token\":\"" + validToken + "\",\"expires_in\":2592000}}");
        });
        server.createContext("/openapi/v2/device/inverter_vpp_mode/push_power/positive_or_negative_mode", exchange -> {
            commands.incrementAndGet();
            String bearer = exchange.getRequestHeaders().getFirst("Authorization");
            reply(exchange, ("bearer " + validToken).equals(bearer)
                    ? "{\"code\":10000,\"result\":{\"SN1\":{\"status\":3}}}"
                    : "{\"code\":10402,\"message\":\"Invalid access token\"}");
        });
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    @Test
    void anotherClientTakingTheTokenDoesNotLoseTheCommand() {
        SolaxCloudClient client = client();
        assertThat(client.pushPower(-1000, Duration.ofMinutes(5))).isTrue();
        assertThat(tokens).hasValue(1);

        // someone else with the same credentials asks for a token
        validToken = "token-of-another-client";

        assertThat(client.pushPower(-1000, Duration.ofMinutes(5))).isTrue();
        assertThat(tokens).hasValue(2);
        assertThat(commands).hasValue(3);
    }

    @Test
    void aRefusedRetryIsNotRepeatedForever() {
        SolaxCloudClient client = client();
        server.removeContext("/openapi/auth/oauth/token");
        server.createContext("/openapi/auth/oauth/token", exchange ->
                // a token the cloud then refuses
                reply(exchange, "{\"code\":0,\"result\":{\"access_token\":\"stale-" + tokens.incrementAndGet() + "\",\"expires_in\":2592000}}"));

        assertThat(client.pushPower(-1000, Duration.ofMinutes(5))).isFalse();
        assertThat(commands).hasValue(2);
    }

    private SolaxCloudClient client() {
        String base = "http://127.0.0.1:" + server.getAddress().getPort();
        SolaxCloudProperties properties = new SolaxCloudProperties(IntegrationMode.REAL, base, "id", "secret", "plant",
                "SN1", null, 1, Duration.ofSeconds(30), Duration.ofSeconds(5), Duration.ofMinutes(5), true, 10, 100);
        return new SolaxCloudClient(properties, RestClient.builder(), Clock.systemUTC());
    }

    private static void reply(HttpExchange exchange, String json) throws IOException {
        byte[] body = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(200, body.length);
        exchange.getResponseBody().write(body);
        exchange.close();
    }
}
