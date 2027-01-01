package com.api.localportfogram.batch;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.HashSet;
import java.util.Set;

@Slf4j
@Component
@RequiredArgsConstructor
@Order(Ordered.HIGHEST_PRECEDENCE) // Before JobLauncherApplicationRunner reads the last job instance.
public class MySqlBatchSchema implements ApplicationRunner {
    private static final String SCRIPTS = "org/springframework/batch/core/";
    private static final String OLD_SEQUENCE = "BATCH_JOB_SEQ";
    private static final String NEW_SEQUENCE = "BATCH_JOB_INSTANCE_SEQ";
    private static final Set<String> SHARED_TABLES = Set.of(
            "BATCH_JOB_INSTANCE", "BATCH_JOB_EXECUTION", "BATCH_JOB_EXECUTION_PARAMS",
            "BATCH_JOB_EXECUTION_CONTEXT", "BATCH_STEP_EXECUTION", "BATCH_STEP_EXECUTION_CONTEXT",
            "BATCH_JOB_EXECUTION_SEQ", "BATCH_STEP_EXECUTION_SEQ");

    private final DataSource dataSource;

    @Override
    public void run(ApplicationArguments args) throws SQLException {
        try (Connection connection = dataSource.getConnection()) {
            if (!"MySQL".equals(connection.getMetaData().getDatabaseProductName())) {
                return;
            }
            // A transaction alone cannot serialize MySQL DDL because it implicitly commits.
            try (Statement sql = connection.createStatement()) {
                if (!isTrue(sql, "SELECT GET_LOCK('portfogram.batch.schema', 15)")) {
                    throw new IllegalStateException("Could not acquire the Batch schema lock");
                }
                try {
                    prepareSchema(connection, sql);
                } finally {
                    sql.execute("SELECT RELEASE_LOCK('portfogram.batch.schema')");
                }
            }
        }
    }

    private void prepareSchema(Connection connection, Statement sql) throws SQLException {
        Set<String> tables = new HashSet<>();
        try (ResultSet rows = sql.executeQuery("""
                SELECT UPPER(TABLE_NAME) FROM information_schema.TABLES
                WHERE TABLE_SCHEMA = DATABASE() AND LEFT(UPPER(TABLE_NAME), 6) = 'BATCH_'
                """)) {
            while (rows.next()) {
                tables.add(rows.getString(1));
            }
        }
        if (tables.isEmpty()) {
            ScriptUtils.executeSqlScript(connection, new ClassPathResource(SCRIPTS + "schema-mysql.sql"));
            log.info("Initialized Spring Batch metadata in MySQL");
            return;
        }
        if (!tables.containsAll(SHARED_TABLES) || tables.contains(OLD_SEQUENCE) == tables.contains(NEW_SEQUENCE)) {
            throw new IllegalStateException("Incomplete or conflicting Spring Batch metadata. Check the schema before retrying");
        }
        if (tables.contains(NEW_SEQUENCE)) {
            return;
        }

        // An earlier failure may have been resolved by a subsequent execution of the same instance.
        if (isTrue(sql, """
                SELECT EXISTS (
                    SELECT 1 FROM BATCH_JOB_EXECUTION e
                    WHERE e.STATUS IS NULL OR e.STATUS IN ('STARTING', 'STARTED', 'STOPPING', 'UNKNOWN')
                       OR (e.STATUS NOT IN ('COMPLETED', 'ABANDONED') AND NOT EXISTS (
                            SELECT 1 FROM BATCH_JOB_EXECUTION later
                            WHERE later.JOB_INSTANCE_ID = e.JOB_INSTANCE_ID
                              AND later.JOB_EXECUTION_ID > e.JOB_EXECUTION_ID
                       ))
                )
                """)) {
            throw new IllegalStateException("Resolve unfinished Spring Batch 5 executions before migration");
        }
        if (!isTrue(sql, """
                SELECT COUNT(*) = 1 AND MIN(ID) >= COALESCE((SELECT MAX(JOB_INSTANCE_ID) FROM BATCH_JOB_INSTANCE), 0)
                FROM BATCH_JOB_SEQ
                """)) {
            throw new IllegalStateException("Invalid Spring Batch 5 job instance sequence");
        }
        ScriptUtils.executeSqlScript(connection, new ClassPathResource(SCRIPTS + "migration/6.0/migration-mysql.sql"));
        log.info("Migrated Spring Batch metadata from BATCH_JOB_SEQ to BATCH_JOB_INSTANCE_SEQ");
    }

    private boolean isTrue(Statement sql, String query) throws SQLException {
        try (ResultSet rows = sql.executeQuery(query)) {
            return rows.next() && rows.getBoolean(1);
        }
    }
}
