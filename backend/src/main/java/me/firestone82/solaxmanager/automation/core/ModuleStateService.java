package me.firestone82.solaxmanager.automation.core;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Modules switched on or off from the dashboard. The override is stored, so it survives a
 * restart; without one, the module's {@code enabled} configuration applies.
 */
@Service
public class ModuleStateService {

    private final JdbcClient jdbc;
    private final Map<String, Boolean> cache = new ConcurrentHashMap<>();

    public ModuleStateService(JdbcClient jdbc) {
        this.jdbc = jdbc;
        jdbc.sql("SELECT module, enabled FROM module_state")
                .query((rs, n) -> Map.entry(rs.getString("module"), rs.getInt("enabled") == 1))
                .list()
                .forEach(entry -> cache.put(entry.getKey(), entry.getValue()));
    }

    public boolean isEnabled(String module, boolean configured) {
        return Optional.ofNullable(cache.get(module)).orElse(configured);
    }

    public void setEnabled(String module, boolean enabled) {
        jdbc.sql("""
                        INSERT INTO module_state (module, enabled) VALUES (?, ?)
                        ON CONFLICT(module) DO UPDATE SET enabled = excluded.enabled""")
                .params(module, enabled ? 1 : 0)
                .update();
        cache.put(module, enabled);
    }
}
