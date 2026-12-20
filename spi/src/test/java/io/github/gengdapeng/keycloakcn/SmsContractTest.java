package io.github.gengdapeng.keycloakcn;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.net.URI;
import org.junit.jupiter.api.Test;
import org.keycloak.util.JsonSerialization;

/** The webhook is the only way codes leave Keycloak: its signature, transport rules and outcome classification. */
class SmsContractTest {
    @Test
    void webhookSignsExactBodyWithTimestampAndRequestId() throws Exception {
        assertEquals("sha256=22bee34bc2a079660b2f8ac8b4f07d8fb507c0a452b3dbb6c09e946247a8226f",
                WebhookSmsSender.signature("fixture-key", "1750000000", "request-1", "{\"code\":\"003821\"}"));
        try (var server = new TestHttpServer(exchange -> {
            var headers = exchange.getRequestHeaders();
            var body = new String(exchange.getRequestBody().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            assertEquals("POST", exchange.getRequestMethod());
            assertEquals("application/json", headers.getFirst("Content-Type"));
            String timestamp = headers.getFirst("X-Keycloak-CN-Timestamp");
            assertEquals("request-1", headers.getFirst("X-Keycloak-CN-Request-Id"));
            assertEquals(WebhookSmsSender.signature("fixture-key", timestamp, "request-1", body),
                    headers.getFirst("X-Keycloak-CN-Signature"));
            var json = JsonSerialization.mapper.readTree(body);
            assertEquals("003821", json.get("code").textValue());
            assertEquals(Long.parseLong(timestamp), json.get("timestamp").longValue());
            assertEquals(300, json.get("ttlSeconds").intValue());
            assertEquals("login", json.get("scene").textValue());
            TestHttpServer.json(exchange, exchange.getRequestURI().getPath().equals("/ok") ? 204 : 403, "{}");
        })) {
            new WebhookSmsSender(server.uri("/ok"), "fixture-key").send(message());
            assertThrows(IOException.class, () -> new WebhookSmsSender(server.uri("/error"), "fixture-key").send(message()));
        }
    }

    @Test
    void transportRequiresHttpsUnlessExplicitlyAllowed() {
        var local = URI.create("http://localhost/sms");
        assertThrows(HttpTransport.InvalidEndpointException.class, () -> HttpTransport.endpoint(local, false));
        assertEquals(local, HttpTransport.endpoint(local, true));
        var secure = URI.create("https://sms.example.test/send");
        assertEquals(secure, HttpTransport.endpoint(secure, false));
        assertThrows(HttpTransport.InvalidEndpointException.class, () -> HttpTransport.endpoint(URI.create("ftp://host/send"), true));
        assertThrows(HttpTransport.InvalidEndpointException.class,
                () -> new WebhookSmsSender(URI.create("ftp://sms.example.test/send"), "secret"));
        assertThrows(HttpTransport.InvalidEndpointException.class,
                () -> new WebhookSmsSender(URI.create("https://user@sms.example.test/send"), "secret"));
    }

    @Test
    void deliveryFailureOutcomeClassifiesNotSentVsUnknown() throws Exception {
        try (var server = new TestHttpServer(exchange -> {
            String path = exchange.getRequestURI().getPath();
            int status = switch (path) {
                case "/bad" -> 400;
                case "/request-timeout" -> 408;
                case "/unavailable" -> 503;
                case "/timeout" -> 504;
                default -> 500;
            };
            TestHttpServer.json(exchange, status, "{}");
        })) {
            var bad = assertThrows(SmsDeliveryException.class,
                    () -> new WebhookSmsSender(server.uri("/bad"), "k").send(message()));
            assertEquals(SmsDeliveryException.Outcome.NOT_SENT, bad.outcome());
            var reqTimeout = assertThrows(SmsDeliveryException.class,
                    () -> new WebhookSmsSender(server.uri("/request-timeout"), "k").send(message()));
            assertEquals(SmsDeliveryException.Outcome.UNKNOWN, reqTimeout.outcome());
            var unavail = assertThrows(SmsDeliveryException.class,
                    () -> new WebhookSmsSender(server.uri("/unavailable"), "k").send(message()));
            assertEquals(SmsDeliveryException.Outcome.UNKNOWN, unavail.outcome());
            var timeout = assertThrows(SmsDeliveryException.class,
                    () -> new WebhookSmsSender(server.uri("/timeout"), "k").send(message()));
            assertEquals(SmsDeliveryException.Outcome.UNKNOWN, timeout.outcome());
            var err = assertThrows(SmsDeliveryException.class,
                    () -> new WebhookSmsSender(server.uri("/err"), "k").send(message()));
            assertEquals(SmsDeliveryException.Outcome.UNKNOWN, err.outcome());
        }
    }

    private static SmsSender.Message message() {
        return new SmsSender.Message("request-1", "13900001001", "003821", "login", 300);
    }
}
