package com.daram.admin.management.support;

import com.daram.admin.management.DaramManagementApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.servlet.context.ServletWebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * 한 JVM 안에 관리 서버 인스턴스 2개(애플리케이션 컨텍스트 2개, 랜덤 포트)를 띄워 같은 H2 DB 를 공유하게 한다.
 * pod 여러 대가 같은 DB 에 세션을 두는 운영 구조를 흉내 낸다. 두 인스턴스 모두 Spring Session JDBC 를 켠다
 * (테스트 기본 설정은 끔). 시드는 첫 번째 인스턴스만 넣는다. 다 쓰면 {@link #close()} 로 둘 다 닫는다.
 */
public final class TwoInstanceCluster implements AutoCloseable {

    private final List<ConfigurableApplicationContext> contexts = new ArrayList<>();

    private TwoInstanceCluster() {
    }

    public static TwoInstanceCluster start() {
        String url = "jdbc:h2:mem:cluster-" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1;MODE=PostgreSQL";
        TwoInstanceCluster cluster = new TwoInstanceCluster();
        try {
            cluster.contexts.add(run(url, true));
            cluster.contexts.add(run(url, false));
        } catch (RuntimeException e) {
            cluster.close();
            throw e;
        }
        return cluster;
    }

    private static ConfigurableApplicationContext run(String url, boolean seed) {
        // 명령줄 인자로 넘겨 테스트 application.yml 보다 우선하게 한다(builder.properties 는 기본값이라 yml 에 진다).
        return new SpringApplicationBuilder(DaramManagementApplication.class)
                .run("--server.port=0",
                        "--spring.datasource.url=" + url,
                        "--spring.autoconfigure.exclude=",
                        "--daram.seed.enabled=" + seed);
    }

    /** i 번째 인스턴스(0 또는 1)의 주소. */
    public String baseUrl(int i) {
        int port = ((ServletWebServerApplicationContext) contexts.get(i)).getWebServer().getPort();
        return "http://localhost:" + port;
    }

    public <T> T bean(int i, Class<T> type) {
        return contexts.get(i).getBean(type);
    }

    /** 공유 DB 에 붙은 JdbcTemplate. */
    public JdbcTemplate jdbc() {
        return bean(0, JdbcTemplate.class);
    }

    @Override
    public void close() {
        for (int i = contexts.size() - 1; i >= 0; i--) {
            contexts.get(i).close();
        }
        contexts.clear();
    }
}
