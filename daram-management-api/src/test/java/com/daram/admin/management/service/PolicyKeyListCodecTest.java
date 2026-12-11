package com.daram.admin.management.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class PolicyKeyListCodecTest {

    private final PolicyKeyListCodec codec = new PolicyKeyListCodec(new ObjectMapper());

    @Test
    void nullStaysNull() {
        assertThat(codec.encode(null, "i")).isNull();
        assertThat(codec.decode(null)).isNull();
    }

    @Test
    void emptyListEncodesToEmptyArray() {
        assertThat(codec.encode(List.of(), "i")).isEqualTo("[]");
        assertThat(codec.decode("[]")).isEmpty();
    }

    @Test
    void sanitizes() {
        String json = codec.encode(Arrays.asList(" B ", "A", "", null, "A"), "i");
        assertThat(codec.decode(json)).containsExactly("A", "B");
    }

    @Test
    void dropsOverlongKeys() {
        String ok = "k".repeat(128);
        String bad = "k".repeat(129);
        assertThat(codec.decode(codec.encode(List.of(ok, bad), "i"))).containsExactly(ok);
    }

    @Test
    void capsAt500() {
        List<String> keys = new ArrayList<>();
        for (int i = 0; i < 600; i++) {
            keys.add(String.format("key-%04d", i));
        }
        List<String> decoded = codec.decode(codec.encode(keys, "i"));
        assertThat(decoded).hasSize(500);
        assertThat(decoded.get(0)).isEqualTo("key-0000");
        assertThat(decoded.get(499)).isEqualTo("key-0499");
    }

    @Test
    void corruptJsonDecodesToNull() {
        assertThat(codec.decode("not-json")).isNull();
    }
}
