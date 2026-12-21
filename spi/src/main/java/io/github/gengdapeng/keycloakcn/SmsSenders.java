package io.github.gengdapeng.keycloakcn;

import java.net.URI;

final class SmsSenders {
    static final String ENDPOINT_VARIABLE = "KC_CN_SMS_ENDPOINT";
    static final String SECRET_VARIABLE = "KC_CN_SMS_WEBHOOK_SECRET";

    /**
     * Codes leave Keycloak only through the signed webhook, whose endpoint and secret come only from the
     * environment: execution configuration and realm attributes, which realm administrators can change,
     * cannot send codes anywhere else.
     */
    static SmsSender create(CnSettings settings) {
        String endpoint = settings.environment(ENDPOINT_VARIABLE);
        if (endpoint == null) throw new IllegalArgumentException("SMS delivery disabled");
        String secret = settings.environment(SECRET_VARIABLE);
        if (secret == null) throw new IllegalArgumentException("Missing configuration: " + SECRET_VARIABLE);
        return new WebhookSmsSender(parseEndpoint(endpoint), secret);
    }

    private static URI parseEndpoint(String raw) {
        try {
            return URI.create(raw);
        } catch (IllegalArgumentException e) {
            throw new HttpTransport.InvalidEndpointException("Invalid SMS endpoint URI");
        }
    }

    private SmsSenders() {}
}
