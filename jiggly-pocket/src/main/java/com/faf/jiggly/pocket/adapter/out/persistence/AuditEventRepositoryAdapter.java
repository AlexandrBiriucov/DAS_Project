package com.faf.jiggly.pocket.adapter.out.persistence;

import com.faf.jiggly.pocket.domain.model.AuditEvent;
import com.faf.jiggly.pocket.domain.model.UserId;
import com.faf.jiggly.pocket.domain.port.AuditEventRepository;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;

/** The Postgres implementation of {@link AuditEventRepository}. Only named parameters, never values in the SQL text. */
@Component
public class AuditEventRepositoryAdapter implements AuditEventRepository {

    private final JdbcClient jdbc;

    public AuditEventRepositoryAdapter(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void add(AuditEvent event) {
        jdbc.sql("""
                insert into audit_events (type, user_id, actor_id, browser, system, created_at)
                values (:type, :userId, :actorId, :browser, :system, :createdAt)
                """)
                .param("type", event.type().name())
                .param("userId", event.user().map(UserId::id).orElse(null), Types.OTHER)
                .param("actorId", event.actor().map(UserId::id).orElse(null), Types.OTHER)
                .param("browser", event.browser())
                .param("system", event.system())
                .param("createdAt", Timestamp.from(event.createdAt()))
                .update();
    }

    @Override
    public void deleteOlderThan(Instant moment) {
        jdbc.sql("delete from audit_events where created_at < :moment").param("moment", Timestamp.from(moment)).update();
    }
}
