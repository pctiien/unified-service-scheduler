package org.pct.uss;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.pct.uss.support.AbstractIntegrationTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

class SchemaIndexIntegrationTest extends AbstractIntegrationTest {

    @Autowired
    JdbcTemplate jdbcTemplate;

    @Test
    void indexesMatchAvailabilityAndHistoryAccessPatterns() {
        assertIndex("technicians", "idx_technicians_dealership_active",
                "dealership_id", "active");
        assertIndex("service_bays", "idx_service_bays_dealership_active",
                "dealership_id", "active");
        assertIndex("appointments", "idx_appointments_technician_status_range",
                "technician_id", "status", "start_time", "end_time");
        assertIndex("appointments", "idx_appointments_bay_status_range",
                "service_bay_id", "status", "start_time", "end_time");
        assertIndex("appointments", "idx_appointments_vehicle_time",
                "vehicle_id", "start_time", "end_time");
        assertIndex("appointments", "idx_appointments_customer_time",
                "customer_id", "start_time", "end_time");

        assertThat(indexNames("technicians")).doesNotContain("idx_technicians_dealership");
        assertThat(indexNames("appointments")).doesNotContain(
                "idx_appointments_technician_range",
                "idx_appointments_bay_range",
                "idx_appointments_vehicle");
    }

    private void assertIndex(String table, String indexName, String... expectedColumns) {
        assertThat(indexColumns(table, indexName)).containsExactly(expectedColumns);
    }

    private List<String> indexColumns(String table, String indexName) {
        return jdbcTemplate.queryForList("""
                SELECT column_name
                FROM information_schema.statistics
                WHERE table_schema = DATABASE()
                  AND table_name = ?
                  AND index_name = ?
                ORDER BY seq_in_index
                """, String.class, table, indexName);
    }

    private List<String> indexNames(String table) {
        return jdbcTemplate.queryForList("""
                SELECT DISTINCT index_name
                FROM information_schema.statistics
                WHERE table_schema = DATABASE()
                  AND table_name = ?
                """, String.class, table);
    }
}
