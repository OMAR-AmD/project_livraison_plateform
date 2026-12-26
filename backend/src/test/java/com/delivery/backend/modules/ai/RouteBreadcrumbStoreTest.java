package com.delivery.backend.modules.ai;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.ListOperations;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.util.ArrayList;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class RouteBreadcrumbStoreTest {

    private final Map<String, LinkedList<String>> db = new ConcurrentHashMap<>();
    private RouteBreadcrumbStore store;
    private RuntimeException redisDown;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        db.clear();
        redisDown = null;

        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ListOperations<String, String> lists = mock(ListOperations.class);

        when(lists.leftPush(anyString(), anyString())).thenAnswer(inv -> {
            if (redisDown != null) {
                throw redisDown;
            }
            String key = inv.getArgument(0);
            db.computeIfAbsent(key, k -> new LinkedList<>()).addFirst(inv.getArgument(1));
            return db.get(key).size();
        });
        doNothing().when(lists).trim(anyString(), anyLong(), anyLong());
        when(lists.range(anyString(), anyLong(), anyLong())).thenAnswer(inv -> {
            if (redisDown != null) {
                throw redisDown;
            }
            LinkedList<String> v = db.get(inv.getArgument(0));
            return v == null ? List.of() : new ArrayList<>(v);
        });
        when(redis.opsForList()).thenReturn(lists);
        when(redis.expire(anyString(), any(java.time.Duration.class))).thenReturn(true);

        store = new RouteBreadcrumbStore(redis);
    }

    @Test
    @DisplayName("breadcrumbs are read oldest-first and carry their coordinates")
    void pathIsOldestFirst() {
        UUID id = UUID.randomUUID();
        store.record(id, 33.500, -7.600, 1_000L);
        store.record(id, 33.505, -7.595, 2_000L);
        store.record(id, 33.510, -7.590, 3_000L);

        List<RouteBreadcrumbStore.Breadcrumb> path = store.path(id);

        assertEquals(3, path.size());
        assertEquals(33.500, path.get(0).lat(), 1e-9, "oldest first");
        assertEquals(-7.600, path.get(0).lng(), 1e-9);
        assertEquals(33.510, path.get(2).lat(), 1e-9, "newest last");
        assertEquals(3_000L, path.get(2).at());
    }

    @Test
    @DisplayName("the breadcrumb keeps the transport source of each fix")
    void breadcrumbKeepsSource() {
        UUID id = UUID.randomUUID();
        store.record(id, 33.500, -7.600, 1_000L, "FIELD");
        store.record(id, 33.510, -7.590, 2_000L, "SIMULATED");

        List<RouteBreadcrumbStore.Breadcrumb> path = store.path(id);

        assertEquals("FIELD", path.get(0).source());
        assertEquals("SIMULATED", path.get(1).source());
    }

    @Test
    @DisplayName("an absent path reads as empty")
    void absentPathIsEmpty() {
        assertTrue(store.path(UUID.randomUUID()).isEmpty());
    }

    @Test
    @DisplayName("record never throws: a lost breadcrumb must not cost a broadcast")
    void recordNeverThrows() {
        redisDown = new RuntimeException("OOM command not allowed");
        assertDoesNotThrow(() -> store.record(UUID.randomUUID(), 33.5, -7.6, 1_000L));
    }

    @Test
    @DisplayName("an unreadable path returns null, so the caller can tell blind from clean")
    void unreadablePathReturnsNull() {
        redisDown = new RuntimeException("connection refused");
        assertNull(store.path(UUID.randomUUID()));
    }

    @Test
    @DisplayName("one corrupt breadcrumb does not drop the rest of the path")
    void corruptPointIsSkipped() {
        UUID id = UUID.randomUUID();
        store.record(id, 33.500, -7.600, 1_000L);
        db.get(RouteBreadcrumbStore.KEY_PREFIX + id).addFirst("{not json at all");
        store.record(id, 33.510, -7.590, 3_000L);

        List<RouteBreadcrumbStore.Breadcrumb> path = store.path(id);

        assertEquals(2, path.size(), "the two readable points survive");
        assertEquals(33.500, path.get(0).lat(), 1e-9);
        assertEquals(33.510, path.get(1).lat(), 1e-9);
    }
}
