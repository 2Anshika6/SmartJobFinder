package com.jobfinder.config;

import org.flywaydb.core.api.MigrationVersion;
import org.flywaydb.core.api.callback.Callback;
import org.flywaydb.core.api.callback.Context;
import org.flywaydb.core.api.callback.Event;
import org.springframework.stereotype.Component;

import java.sql.SQLException;

/** Preserves ownerless history before the original V10 runs, without changing its Flyway checksum. */
@Component
public class LegacyHistoryArchive implements Callback {

    @Override
    public boolean supports(Event event, Context context) {
        return event == Event.BEFORE_EACH_MIGRATE
                && MigrationVersion.fromVersion("10").equals(context.getMigrationInfo().getVersion());
    }

    @Override
    public boolean canHandleInTransaction(Event event, Context context) {
        return true;
    }

    @Override
    public void handle(Event event, Context context) {
        try (var statement = context.getConnection().createStatement()) {
            statement.execute("CREATE TABLE IF NOT EXISTS legacy_v9_application AS TABLE application");
            statement.execute("CREATE TABLE IF NOT EXISTS legacy_v9_ats_scan AS TABLE ats_scan");
        } catch (SQLException e) {
            throw new IllegalStateException("Could not archive ownerless history before Flyway V10", e);
        }
    }

    @Override
    public String getCallbackName() {
        return "archive ownerless V9 history";
    }
}
