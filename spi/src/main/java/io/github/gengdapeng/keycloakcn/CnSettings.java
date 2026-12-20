package io.github.gengdapeng.keycloakcn;

import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import org.keycloak.models.RealmModel;

final class CnSettings {
    private final Map<String, String> execution;
    private final Function<String, String> realm;
    private final Function<String, String> environment;
    private final String area;

    CnSettings(String area, Map<String, String> execution, RealmModel realm) {
        this(area, execution, realm::getAttribute, System::getenv);
    }

    CnSettings(String area, Map<String, String> execution, Function<String, String> realm,
               Function<String, String> environment) {
        this.area = area;
        this.execution = execution == null ? Map.of() : execution;
        this.realm = realm;
        this.environment = environment;
    }

    String get(String name, String fallback) {
        String prefix = name.equals("loginIdentifierMode") ? "" : area + "_";
        String key = prefix + name.replaceAll("([a-z0-9])([A-Z])", "$1_$2").toLowerCase(Locale.ROOT);
        String value = execution.get(name);
        if (value == null || value.isBlank()) value = realm.apply("cn_" + key);
        if (value == null || value.isBlank()) value = environment.apply("KC_CN_" + key.toUpperCase(Locale.ROOT));
        return value == null || value.isBlank() ? fallback : value.strip();
    }

    /** A value from the environment only, never from execution configuration or realm attributes. */
    String environment(String variable) {
        String value = environment.apply(variable);
        return value == null || value.isBlank() ? null : value.strip();
    }

    String required(String name) {
        String value = get(name, null);
        if (value == null) throw new IllegalArgumentException("Missing configuration: " + name);
        return value;
    }

    int integer(String name, int fallback, int min, int max) {
        int value = Integer.parseInt(get(name, Integer.toString(fallback)));
        if (value < min || value > max) throw new IllegalArgumentException("Invalid configuration: " + name);
        return value;
    }

    boolean flag(String name, boolean fallback) {
        return switch (get(name, Boolean.toString(fallback))) {
            case "true" -> true;
            case "false" -> false;
            default -> throw new IllegalArgumentException("Invalid configuration: " + name);
        };
    }
}
