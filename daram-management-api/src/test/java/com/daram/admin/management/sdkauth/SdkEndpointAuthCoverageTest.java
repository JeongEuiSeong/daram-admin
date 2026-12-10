package com.daram.admin.management.sdkauth;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

/** /api/v1/sync/**, /api/v1/telemetry/** 의 모든 핸들러가 ENFORCE 모드에서 키 없이 401 이어야 한다(신규 엔드포인트 누락 방지). */
@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = "daram.sdk-auth.mode=ENFORCE")
class SdkEndpointAuthCoverageTest {

    @Autowired private MockMvc mvc;
    @Autowired @Qualifier("requestMappingHandlerMapping") private RequestMappingHandlerMapping mapping;

    private static boolean isSdkPath(String pattern, String prefix) {
        return pattern.equals(prefix) || pattern.startsWith(prefix + "/");
    }

    @Test
    void everySdkHandlerRequiresKey() throws Exception {
        List<String> failures = new ArrayList<>();
        int checked = 0;
        for (RequestMappingInfo info : mapping.getHandlerMethods().keySet()) {
            for (String pattern : info.getPatternValues()) {
                if (!isSdkPath(pattern, "/api/v1/sync") && !isSdkPath(pattern, "/api/v1/telemetry")) {
                    continue;
                }
                Set<RequestMethod> methods = info.getMethodsCondition().getMethods();
                if (methods.isEmpty()) {
                    methods = Set.of(RequestMethod.GET);
                }
                for (RequestMethod m : methods) {
                    checked++;
                    String path = pattern.replaceAll("\\{[^/}]+}", "x");
                    MockHttpServletRequestBuilder b = request(m.asHttpMethod(), path);
                    if (m == RequestMethod.POST || m == RequestMethod.PUT || m == RequestMethod.PATCH) {
                        b.contentType(MediaType.APPLICATION_JSON).content("{}");
                    }
                    int st = mvc.perform(b).andReturn().getResponse().getStatus();
                    if (st != 401) {
                        failures.add(m + " " + path + " -> " + st);
                    }
                }
            }
        }
        assertThat(checked).as("SDK 핸들러가 하나 이상 있어야 한다").isGreaterThan(0);
        assertThat(failures).as("키 없이 401 이 아닌 핸들러").isEmpty();
    }
}
