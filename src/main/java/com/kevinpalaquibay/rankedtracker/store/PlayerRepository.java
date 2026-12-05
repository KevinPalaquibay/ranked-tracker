package com.kevinpalaquibay.rankedtracker.store;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class PlayerRepository {

    private final JdbcClient jdbc;
    private final Map<String, Long> ids = new ConcurrentHashMap<>();

    public PlayerRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Returns the player's id, creating the row on first sight. */
    public long upsert(String name, String platform) {
        Long cached = ids.get(name);
        if (cached != null) {
            return cached;
        }
        long id = jdbc.sql("""
                        INSERT INTO players (name, platform) VALUES (:name, :platform)
                        ON CONFLICT (name) DO UPDATE SET platform = EXCLUDED.platform
                        RETURNING id""")
                .param("name", name)
                .param("platform", platform)
                .query(Long.class)
                .single();
        ids.put(name, id);
        return id;
    }

    public Long idOf(String name) {
        Long cached = ids.get(name);
        if (cached != null) {
            return cached;
        }
        return jdbc.sql("SELECT id FROM players WHERE name = :name")
                .param("name", name)
                .query(Long.class)
                .optional()
                .map(id -> {
                    ids.put(name, id);
                    return id;
                })
                .orElse(null);
    }
}
