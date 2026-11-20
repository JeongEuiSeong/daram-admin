package com.daram.admin.sdk.outbox;

import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * JDBC 기반 트랜잭셔널 아웃박스 저장소
 * - 비즈니스 데이터(JPA / MyBatis / JdbcTemplate) 트랜잭션과 동일한 물리 DB 트랜잭션에 참여하여 원자적(ACID) 저장을 보장합니다.
 */
@Slf4j
public class JdbcOutboxStore implements DaramOutboxStore {

    private final JdbcTemplate jdbcTemplate;
    private final String tableName;

    public JdbcOutboxStore(JdbcTemplate jdbcTemplate) {
        this(jdbcTemplate, "daram_outbox_events");
    }

    public JdbcOutboxStore(JdbcTemplate jdbcTemplate, String tableName) {
        this.jdbcTemplate = jdbcTemplate;
        this.tableName = (tableName != null && !tableName.isBlank()) ? tableName : "daram_outbox_events";
        initTable();
    }

    private void initTable() {
        try {
            String ddl = "CREATE TABLE IF NOT EXISTS " + tableName + " ("
                    + "event_id VARCHAR(64) PRIMARY KEY, "
                    + "event_type VARCHAR(100) NOT NULL, "
                    + "aggregate_type VARCHAR(100), "
                    + "aggregate_id VARCHAR(100), "
                    + "payload_json CLOB, "
                    + "destination_topic VARCHAR(200), "
                    + "status VARCHAR(20) NOT NULL, "
                    + "retry_count INT DEFAULT 0, "
                    + "last_error_message VARCHAR(500), "
                    + "created_at TIMESTAMP NOT NULL, "
                    + "published_at TIMESTAMP"
                    + ")";
            jdbcTemplate.execute(ddl);
            log.info("[JdbcOutboxStore] Outbox table initialized: {}", tableName);
        } catch (Exception e) {
            log.warn("[JdbcOutboxStore] Could not auto-create outbox table '{}': {}", tableName, e.getMessage());
        }
    }

    @Override
    public void save(DaramOutboxEvent event) {
        if (event == null || event.getEventId() == null) return;

        String sql = "INSERT INTO " + tableName + " ("
                + "event_id, event_type, aggregate_type, aggregate_id, payload_json, destination_topic, status, retry_count, last_error_message, created_at"
                + ") VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";

        Timestamp createdAt = event.getCreatedAt() != null ? Timestamp.from(event.getCreatedAt()) : Timestamp.from(Instant.now());

        jdbcTemplate.update(sql,
                event.getEventId(),
                event.getEventType(),
                event.getAggregateType(),
                event.getAggregateId(),
                event.getPayloadJson(),
                event.getDestinationTopic(),
                event.getStatus() != null ? event.getStatus().name() : DaramOutboxEvent.OutboxStatus.PENDING.name(),
                event.getRetryCount(),
                event.getLastErrorMessage(),
                createdAt
        );

        log.debug("[JdbcOutboxStore Saved] EventId: {}, Type: {}", event.getEventId(), event.getEventType());
    }

    @Override
    public Optional<DaramOutboxEvent> findById(String eventId) {
        if (eventId == null) return Optional.empty();
        String sql = "SELECT * FROM " + tableName + " WHERE event_id = ?";
        try {
            DaramOutboxEvent event = jdbcTemplate.queryForObject(sql, new OutboxRowMapper(), eventId);
            return Optional.ofNullable(event);
        } catch (EmptyResultDataAccessException e) {
            return Optional.empty();
        }
    }

    @Override
    public List<DaramOutboxEvent> findPendingEvents(int limit) {
        String sql = "SELECT * FROM " + tableName + " WHERE status = 'PENDING' ORDER BY created_at ASC FETCH FIRST " + limit + " ROWS ONLY";
        try {
            return jdbcTemplate.query(sql, new OutboxRowMapper());
        } catch (Exception e) {
            // Fallback for MySQL style LIMIT
            String fallbackSql = "SELECT * FROM " + tableName + " WHERE status = 'PENDING' ORDER BY created_at ASC LIMIT " + limit;
            return jdbcTemplate.query(fallbackSql, new OutboxRowMapper());
        }
    }

    @Override
    public List<DaramOutboxEvent> findFailedEvents(int limit) {
        String sql = "SELECT * FROM " + tableName + " WHERE status = 'FAILED' ORDER BY created_at DESC FETCH FIRST " + limit + " ROWS ONLY";
        try {
            return jdbcTemplate.query(sql, new OutboxRowMapper());
        } catch (Exception e) {
            String fallbackSql = "SELECT * FROM " + tableName + " WHERE status = 'FAILED' ORDER BY created_at DESC LIMIT " + limit;
            return jdbcTemplate.query(fallbackSql, new OutboxRowMapper());
        }
    }

    @Override
    public void markPublished(String eventId) {
        String sql = "UPDATE " + tableName + " SET status = 'PUBLISHED', published_at = ? WHERE event_id = ?";
        jdbcTemplate.update(sql, Timestamp.from(Instant.now()), eventId);
        log.debug("[JdbcOutboxStore Published] EventId: {}", eventId);
    }

    @Override
    public void markFailed(String eventId, String errorMessage, int maxRetries) {
        String msg = (errorMessage != null && errorMessage.length() > 500)
                ? errorMessage.substring(0, 497) + "..."
                : errorMessage;

        String sql = "UPDATE " + tableName + " "
                + "SET retry_count = retry_count + 1, "
                + "last_error_message = ?, "
                + "status = CASE WHEN retry_count + 1 >= ? THEN 'FAILED' ELSE 'PENDING' END "
                + "WHERE event_id = ?";

        jdbcTemplate.update(sql, msg, maxRetries, eventId);
    }

    @Override
    public boolean retryFailedEvent(String eventId) {
        String sql = "UPDATE " + tableName + " SET status = 'PENDING', retry_count = 0, last_error_message = NULL WHERE event_id = ? AND status = 'FAILED'";
        int updated = jdbcTemplate.update(sql, eventId);
        if (updated > 0) {
            log.info("[JdbcOutboxStore Retry Reset] EventId: {} reset to PENDING", eventId);
            return true;
        }
        return false;
    }

    @Override
    public int cleanupPublishedEvents(Instant before) {
        if (before == null) return 0;
        String sql = "DELETE FROM " + tableName + " WHERE status = 'PUBLISHED' AND published_at < ?";
        return jdbcTemplate.update(sql, Timestamp.from(before));
    }

    private static class OutboxRowMapper implements RowMapper<DaramOutboxEvent> {
        @Override
        public DaramOutboxEvent mapRow(ResultSet rs, int rowNum) throws SQLException {
            Timestamp createdTs = rs.getTimestamp("created_at");
            Timestamp publishedTs = rs.getTimestamp("published_at");

            return DaramOutboxEvent.builder()
                    .eventId(rs.getString("event_id"))
                    .eventType(rs.getString("event_type"))
                    .aggregateType(rs.getString("aggregate_type"))
                    .aggregateId(rs.getString("aggregate_id"))
                    .payloadJson(rs.getString("payload_json"))
                    .destinationTopic(rs.getString("destination_topic"))
                    .status(DaramOutboxEvent.OutboxStatus.valueOf(rs.getString("status")))
                    .retryCount(rs.getInt("retry_count"))
                    .lastErrorMessage(rs.getString("last_error_message"))
                    .createdAt(createdTs != null ? createdTs.toInstant() : null)
                    .publishedAt(publishedTs != null ? publishedTs.toInstant() : null)
                    .build();
        }
    }
}
