package com.faf.jiggly.pocket.adapter.out.persistence;

import com.faf.jiggly.pocket.domain.model.Activity;
import com.faf.jiggly.pocket.domain.model.AuditEvent;
import com.faf.jiggly.pocket.domain.model.AuditEventType;
import com.faf.jiggly.pocket.domain.model.SecurityEvent;
import com.faf.jiggly.pocket.domain.model.UserId;
import com.faf.jiggly.pocket.domain.port.AuditEventRepository;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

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
    public List<Activity> findByUser(UserId user, Set<AuditEventType> types, int size, long offset) {
        return jdbc.sql("""
                select type, browser, system, actor_id is not null as by_admin, created_at
                from audit_events
                where user_id = :userId and type in (:types)
                order by id desc
                limit :size offset :offset
                """)
                .param("userId", user.id())
                .param("types", names(types))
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
    public int countByUser(UserId user, Set<AuditEventType> types) {
        return jdbc.sql("select count(*) from audit_events where user_id = :userId and type in (:types)")
                .param("userId", user.id())
                .param("types", names(types))
                .query(Integer.class)
                .single();
    }

    @Override
    public List<SecurityEvent> findByTypes(Set<AuditEventType> types, int size, long offset) {
        // left join: an event without an account (unknown email) or without an admin must stay in the list
        return jdbc.sql("""
                select e.type, e.user_id, account.email, e.browser, e.system, admin.email as done_by, e.created_at
                from audit_events e
                left join users account on account.id = e.user_id
                left join users admin on admin.id = e.actor_id
                where e.type in (:types)
                order by e.id desc
                limit :size offset :offset
                """)
                .param("types", names(types))
                .param("size", size)
                .param("offset", offset)
                .query((row, number) -> new SecurityEvent(
                        AuditEventType.valueOf(row.getString("type")),
                        row.getObject("user_id", UUID.class),
                        row.getString("email"),
                        row.getString("browser"),
                        row.getString("system"),
                        row.getString("done_by"),
                        row.getTimestamp("created_at").toInstant()))
                .list();
    }

    @Override
    public int countByTypes(Set<AuditEventType> types, Instant moment) {
        return jdbc.sql("select count(*) from audit_events where type in (:types) and created_at >= :moment")
                .param("types", names(types))
                .param("moment", Timestamp.from(moment))
                .query(Integer.class)
                .single();
    }

    private static List<String> names(Set<AuditEventType> types) {
        return types.stream().map(Enum::name).toList();
    }
}
