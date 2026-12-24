package com.faf.jiggly.pocket.adapter.out.persistence;

import com.faf.jiggly.pocket.domain.model.Activity;
import com.faf.jiggly.pocket.domain.model.AuditEvent;
import com.faf.jiggly.pocket.domain.model.AuditEventType;
import com.faf.jiggly.pocket.domain.model.UserId;
import com.faf.jiggly.pocket.domain.port.AuditEventRepository;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.util.List;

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

    @Override
    public List<Activity> findByUser(UserId user, int size, int offset) {
        return jdbc.sql("""
                select type, browser, system, actor_id is not null as by_admin, created_at
                from audit_events
                where user_id = :userId
                order by id desc
                limit :size offset :offset
                """)
                .param("userId", user.id())
                .param("size", size)
                .param("offset", offset)
                .query((row, number) -> new Activity(
                        AuditEventType.valueOf(row.getString("type")),
                        row.getString("browser"),
                        row.getString("system"),
                        row.getBoolean("by_admin"),
                        row.getTimestamp("created_at").toInstant()))
                .list();
    }

    @Override
    public int countByUser(UserId user) {
        return jdbc.sql("select count(*) from audit_events where user_id = :userId")
                .param("userId", user.id())
                .query(Integer.class)
                .single();
    }
}
