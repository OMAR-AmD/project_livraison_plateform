package com.delivery.backend.modules.telemetry;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GpsTimeSeriesStoreTest {

    @Test
    @DisplayName("line protocol carries tags, numeric fields and millisecond timestamp")
    void lineProtocolFormat() {
        UUID delivery = UUID.fromString("11111111-1111-1111-1111-111111111111");
        UUID courier = UUID.fromString("22222222-2222-2222-2222-222222222222");

        String line = GpsTimeSeriesStore.lineProtocol(
                delivery, courier, "SIMULATED", 33.5, -7.6, 7.25, 0.1235, true, 1_700_000_000_000L);

        assertEquals("gps_fix,delivery_id=11111111-1111-1111-1111-111111111111,"
                + "courier_id=22222222-2222-2222-2222-222222222222,source=SIMULATED "
                + "lat=33.500000,lng=-7.600000,speed_mps=7.250,score=0.1235,flagged=1i "
                + "1700000000000", line);
    }

    @Test
    @DisplayName("tag values unsafe for line protocol are sanitised, missing source becomes API")
    void lineProtocolSanitisesSource() {
        UUID delivery = UUID.randomUUID();
        String line = GpsTimeSeriesStore.lineProtocol(delivery, null, "bad source,with comma",
                1.0, 2.0, 3.0, 4.0, false, 5L);
        assertTrue(line.contains("courier_id=none"));
        assertTrue(line.contains("source=bad_source_with_comma"));
        assertTrue(line.contains("flagged=0i 5"));
    }

    @Test
    @DisplayName("annotated Flux CSV is parsed into ordered GPS points")
    void parsesAnnotatedCsv() {
        String csv = """
                #datatype,string,long,dateTime:RFC3339,double,double,double,double,long
                #group,false,false,false,false,false,false,false,false
                #default,_result,,,,,,,,
                ,result,table,_time,lat,lng,speed_mps,score,flagged
                ,,0,2026-12-26T10:00:00Z,33.5,-7.6,7.2,0.12,0
                ,,0,2026-12-26T10:00:10Z,33.501,-7.599,7.0,0.85,1
                """;

        List<GpsTimeSeriesStore.GpsPoint> points = GpsTimeSeriesStore.parseCsv(csv);

        assertEquals(2, points.size());
        assertEquals(Instant.parse("2026-12-26T10:00:00Z"), points.get(0).at());
        assertEquals(33.5, points.get(0).lat(), 1e-9);
        assertFalse(points.get(0).flagged());
        assertEquals(0.85, points.get(1).score(), 1e-9);
        assertTrue(points.get(1).flagged());
    }

    @Test
    @DisplayName("a disabled store never calls the network and reports no history")
    void disabledStoreIsNoOp() {
        GpsTimeSeriesStore store = new GpsTimeSeriesStore(
                false, "http://127.0.0.1:1", "", "swiftdeliver", "gps");
        assertFalse(store.isEnabled());
        store.record(UUID.randomUUID(), UUID.randomUUID(), "API", 33.5, -7.6, 5.0, 0.1, false);
        assertTrue(store.history(UUID.randomUUID(), 10).isEmpty());
    }
}
