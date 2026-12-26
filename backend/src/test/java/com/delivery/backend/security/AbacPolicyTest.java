package com.delivery.backend.security;

import com.delivery.backend.modules.auth.Role;
import com.delivery.backend.modules.auth.User;
import com.delivery.backend.modules.delivery.Delivery;
import com.delivery.backend.modules.delivery.DeliveryRepository;
import com.delivery.backend.modules.delivery.DeliveryStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The ABAC matrix: subject attributes x resource attributes x action.
 * Roles are only one attribute; ownership, assignment and delivery state
 * decide the rest.
 */
class AbacPolicyTest {

    private DeliveryRepository repository;
    private AbacPolicy policy;
    private User admin;
    private User owner;
    private User otherClient;
    private User assignee;
    private User otherCourier;
    private Delivery delivery;

    @BeforeEach
    void setUp() {
        repository = mock(DeliveryRepository.class);
        policy = new AbacPolicy(repository);
        admin = user(Role.ADMIN);
        owner = user(Role.CLIENT);
        otherClient = user(Role.CLIENT);
        assignee = user(Role.LIVREUR);
        otherCourier = user(Role.LIVREUR);

        delivery = new Delivery("parcel", "pickup", "dropoff", owner);
        delivery.setId(UUID.randomUUID());
        delivery.setCourier(assignee);
        delivery.setStatus(DeliveryStatus.IN_TRANSIT);
        when(repository.findById(delivery.getId())).thenReturn(Optional.of(delivery));
    }

    private static User user(Role role) {
        User u = new User("u@swift.com", "x", role);
        u.setId(UUID.randomUUID());
        return u;
    }

    @Test
    @DisplayName("an admin may do every action on every delivery")
    void adminCanDoEverything() {
        for (AbacAction action : AbacAction.values()) {
            assertTrue(AbacPolicy.allows(admin, delivery, action), "admin should be allowed " + action);
        }
    }

    @Test
    @DisplayName("a client may read, pay, cancel and rate their own delivery, never someone else's")
    void clientOwnership() {
        assertTrue(AbacPolicy.allows(owner, delivery, AbacAction.READ));
        assertTrue(AbacPolicy.allows(owner, delivery, AbacAction.PAY));
        assertTrue(AbacPolicy.allows(owner, delivery, AbacAction.CANCEL));
        assertTrue(AbacPolicy.allows(owner, delivery, AbacAction.RATE));

        for (AbacAction action : AbacAction.values()) {
            assertFalse(AbacPolicy.allows(otherClient, delivery, action),
                    "another client must not be allowed " + action);
        }
        assertFalse(AbacPolicy.allows(owner, delivery, AbacAction.UPDATE_STATUS));
        assertFalse(AbacPolicy.allows(owner, delivery, AbacAction.UPDATE_LOCATION));
        assertFalse(AbacPolicy.allows(owner, delivery, AbacAction.ASSIGN));
        assertFalse(AbacPolicy.allows(owner, delivery, AbacAction.READ_TRAJECTORY));
        assertFalse(AbacPolicy.allows(owner, delivery, AbacAction.WRITE_REVIEW));
    }

    @Test
    @DisplayName("a client may delete only a closed delivery, not one still in transit")
    void clientDeleteDependsOnStateAttribute() {
        assertFalse(AbacPolicy.allows(owner, delivery, AbacAction.DELETE), "in-transit cannot be deleted");

        delivery.setStatus(DeliveryStatus.DELIVERED);
        assertTrue(AbacPolicy.allows(owner, delivery, AbacAction.DELETE), "delivered may be deleted");

        delivery.setStatus(DeliveryStatus.CANCELLED);
        assertTrue(AbacPolicy.allows(owner, delivery, AbacAction.DELETE), "cancelled may be deleted");
    }

    @Test
    @DisplayName("a courier may only read/update the delivery assigned to them")
    void courierAssignment() {
        assertTrue(AbacPolicy.allows(assignee, delivery, AbacAction.READ));
        assertTrue(AbacPolicy.allows(assignee, delivery, AbacAction.UPDATE_STATUS));
        assertTrue(AbacPolicy.allows(assignee, delivery, AbacAction.UPDATE_LOCATION));

        for (AbacAction action : AbacAction.values()) {
            assertFalse(AbacPolicy.allows(otherCourier, delivery, action),
                    "another courier must not be allowed " + action);
        }
        assertFalse(AbacPolicy.allows(assignee, delivery, AbacAction.ASSIGN));
        assertFalse(AbacPolicy.allows(assignee, delivery, AbacAction.DELETE));
        assertFalse(AbacPolicy.allows(assignee, delivery, AbacAction.PAY));
        assertFalse(AbacPolicy.allows(assignee, delivery, AbacAction.WRITE_REVIEW));
    }

    @Test
    @DisplayName("unknown delivery fails closed for non-admins; an admin reaches the service's not-found")
    void failsClosed() {
        UUID unknown = UUID.randomUUID();
        assertFalse(policy.can(owner, unknown, "READ"));
        assertFalse(policy.can(null, delivery.getId(), "READ"));
        assertFalse(policy.can(owner, delivery.getId(), "NOT_AN_ACTION"));
        assertFalse(policy.can(owner, delivery.getId(), null));
        assertTrue(policy.can(owner, delivery.getId(), "READ"));
        assertFalse(policy.can(otherClient, delivery.getId(), "READ"));
        assertTrue(policy.can(admin, unknown, "READ"),
                "admin passes ABAC so the service can answer Delivery not found");
    }
}
