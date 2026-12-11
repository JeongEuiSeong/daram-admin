package com.daram.admin.sdk.policy;

import com.daram.admin.sdk.policy.PolicyResolution.Reason;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Immutable declaration of a Daram system policy: key, code fallback and validation constraints.
 * Raw values are never included in exception messages.
 */
public final class DaramPolicy<T> {

    private enum Kind { STRING, INT, LONG, DOUBLE, BOOLEAN, DURATION_SECONDS, ENUM, STRING_LIST, JSON }

    private final String key;
    private final Kind kind;
    private final Class<?> valueType;
    private final T fallback;
    private final Long min;
    private final Long max;
    private final String elementPattern;
    private final Pattern compiledPattern;

    private DaramPolicy(String key, Kind kind, Class<?> valueType, T fallback,
                        Long min, Long max, String elementPattern) {
        if (key == null || key.isBlank()) {
            throw new IllegalArgumentException("policy key must not be blank");
        }
        this.key = key;
        this.kind = kind;
        this.valueType = valueType;
        this.fallback = fallback;
        this.min = min;
        this.max = max;
        this.elementPattern = elementPattern;
        this.compiledPattern = elementPattern == null ? null : Pattern.compile(elementPattern);
    }

    public static DaramPolicy<String> ofString(String key, String fallback) {
        return new DaramPolicy<>(key, Kind.STRING, String.class, fallback, null, null, null);
    }

    public static DaramPolicy<Integer> ofInt(String key, int fallback) {
        return new DaramPolicy<>(key, Kind.INT, Integer.class, fallback, null, null, null);
    }

    public static DaramPolicy<Long> ofLong(String key, long fallback) {
        return new DaramPolicy<>(key, Kind.LONG, Long.class, fallback, null, null, null);
    }

    public static DaramPolicy<Double> ofDouble(String key, double fallback) {
        return new DaramPolicy<>(key, Kind.DOUBLE, Double.class, fallback, null, null, null);
    }

    public static DaramPolicy<Boolean> ofBoolean(String key, boolean fallback) {
        return new DaramPolicy<>(key, Kind.BOOLEAN, Boolean.class, fallback, null, null, null);
    }

    public static DaramPolicy<Duration> ofDurationSeconds(String key, Duration fallback) {
        return new DaramPolicy<>(key, Kind.DURATION_SECONDS, Duration.class, fallback, null, null, null);
    }

    public static <E extends Enum<E>> DaramPolicy<E> ofEnum(String key, Class<E> type, E fallback) {
        Objects.requireNonNull(type, "type");
        return new DaramPolicy<>(key, Kind.ENUM, type, fallback, null, null, null);
    }

    public static DaramPolicy<List<String>> ofStringList(String key, List<String> fallback) {
        List<String> copy = fallback == null ? null : List.copyOf(fallback);
        return new DaramPolicy<>(key, Kind.STRING_LIST, List.class, copy, null, null, null);
    }

    public static <J> DaramPolicy<J> ofJson(String key, Class<J> type, J fallback) {
        Objects.requireNonNull(type, "type");
        return new DaramPolicy<>(key, Kind.JSON, type, fallback, null, null, null);
    }

    /** Inclusive range. Numeric kinds only (Int/Long/Double/DurationSeconds). */
    public DaramPolicy<T> range(long min, long max) {
        if (kind != Kind.INT && kind != Kind.LONG && kind != Kind.DOUBLE && kind != Kind.DURATION_SECONDS) {
            throw new IllegalStateException("range() is only supported for numeric policies: " + key);
        }
        if (min > max) {
            throw new IllegalArgumentException("range min must not exceed max: " + key);
        }
        return new DaramPolicy<>(key, kind, valueType, fallback, min, max, elementPattern);
    }

    /** Regex every list element must match. StringList only. */
    public DaramPolicy<T> elementPattern(String regex) {
        if (kind != Kind.STRING_LIST) {
            throw new IllegalStateException("elementPattern() is only supported for StringList policies: " + key);
        }
        Objects.requireNonNull(regex, "regex");
        return new DaramPolicy<>(key, kind, valueType, fallback, min, max, regex);
    }

    public String key() {
        return key;
    }

    public T fallback() {
        return fallback;
    }

    public PolicyResolution<T> resolve(String raw, ObjectMapper mapper) {
        if (raw == null || raw.isBlank()) {
            return fallbackResult(Reason.MISSING);
        }
        String s = raw.trim();
        try {
            if (kind == Kind.STRING_LIST) {
                return resolveList(s);
            }
            Object parsed = parse(s, mapper);
            if (parsed == null) {
                return fallbackResult(Reason.INVALID);
            }
            if (min != null && !inRange(parsed)) {
                return fallbackResult(Reason.OUT_OF_RANGE);
            }
            @SuppressWarnings("unchecked")
            T value = (T) parsed;
            return new PolicyResolution<>(value, false, Reason.OK, List.of());
        } catch (Exception e) {
            return fallbackResult(Reason.INVALID);
        }
    }

    private Object parse(String s, ObjectMapper mapper) throws Exception {
        switch (kind) {
            case STRING:
                return s;
            case INT:
                return Integer.parseInt(s);
            case LONG:
                return Long.parseLong(s);
            case DOUBLE: {
                double d = Double.parseDouble(s);
                return Double.isNaN(d) || Double.isInfinite(d) ? null : d;
            }
            case BOOLEAN:
                if (s.equalsIgnoreCase("true")) return Boolean.TRUE;
                if (s.equalsIgnoreCase("false")) return Boolean.FALSE;
                return null;
            case DURATION_SECONDS:
                return Duration.ofSeconds(Long.parseLong(s));
            case ENUM:
                for (Object c : valueType.getEnumConstants()) {
                    if (((Enum<?>) c).name().equalsIgnoreCase(s)) return c;
                }
                return null;
            case JSON:
                return mapper.readValue(s, valueType);
            default:
                return null;
        }
    }

    private boolean inRange(Object parsed) {
        double v;
        if (parsed instanceof Integer i) v = i;
        else if (parsed instanceof Long l) {
            return l >= min && l <= max;
        } else if (parsed instanceof Double d) v = d;
        else if (parsed instanceof Duration d) {
            long sec = d.getSeconds();
            return sec >= min && sec <= max;
        } else return true;
        return v >= min && v <= max;
    }

    private PolicyResolution<T> resolveList(String s) {
        List<String> kept = new ArrayList<>();
        List<String> dropped = new ArrayList<>();
        for (String part : s.split(",")) {
            String e = part.trim();
            if (e.isEmpty()) continue;
            if (compiledPattern != null && !compiledPattern.matcher(e).matches()) {
                dropped.add(e);
            } else {
                kept.add(e);
            }
        }
        if (kept.isEmpty()) {
            return new PolicyResolution<>(fallback, true, Reason.INVALID, dropped);
        }
        @SuppressWarnings("unchecked")
        T value = (T) List.copyOf(kept);
        return new PolicyResolution<>(value, false, Reason.OK, dropped);
    }

    private PolicyResolution<T> fallbackResult(Reason reason) {
        return new PolicyResolution<>(fallback, true, reason, List.of());
    }

    /** True when key, value type, fallback, range and element pattern are all identical. */
    public boolean sameDeclaration(DaramPolicy<?> other) {
        if (other == null) return false;
        return key.equals(other.key)
                && kind == other.kind
                && valueType.equals(other.valueType)
                && Objects.equals(fallback, other.fallback)
                && Objects.equals(min, other.min)
                && Objects.equals(max, other.max)
                && Objects.equals(elementPattern, other.elementPattern);
    }
}
