package com.delivery.backend.security;

import com.delivery.backend.modules.auth.Role;
import com.delivery.backend.modules.auth.User;
import com.delivery.backend.modules.delivery.Delivery;
import com.delivery.backend.modules.delivery.DeliveryRepository;
import com.delivery.backend.modules.delivery.DeliveryStatus;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * Attribute-Based Access Control for delivery resources.
 *
 * <p>Instead of "role X may call URL Y", every decision combines attributes:
 * <ul>
 *   <li><b>subject</b>: user id + role (one attribute among others, not the
 *       whole decision),</li>
 *   <li><b>resource</b>: the delivery's owner ({@code client}), assignee
 *       ({@code courier}) and lifecycle state,</li>
 *   <li><b>action</b>: what is being attempted (read, pay, cancel, rate,
 *       delete, update status/location, assign, read trajectory, write review).</li>
 * </ul>
 *
 * <p>Used from controllers via {@code @PreAuthorize("@abac.can(authentication.principal, #id, 'ACTION')")}.
 * The URL-level role gate in {@code SecurityConfig} remains as a coarse
 * pre-filter, but ownership and state decisions are made here from resource
 * attributes. Rules are deliberately conservative: an unknown role, unknown
 * action, missing delivery or missing subject all return false.
 */
@Component("abac")
public class AbacPolicy {

    private final DeliveryRepository deliveries;

    public AbacPolicy(DeliveryRepository deliveries) {
        this.deliveries = deliveries;
    }

    /** Loads the delivery and evaluates the policy. Unknown ids fail closed. */
    public boolean can(User subject, UUID deliveryId, String action) {
        if (subject == null || subject.getId() == null || deliveryId == null || action == null) {
            return false;
        }
        AbacAction parsed;
        try {
            parsed = AbacAction.valueOf(action);
        } catch (IllegalArgumentException e) {
            return false;
        }
        Delivery delivery = deliveries.findById(deliveryId).orElse(null);
        if (delivery == null) {
            // Non-admins fail closed on unknown ids (no probing). Admins pass
            // through so the service answers its honest "Delivery not found"
            // instead of a misleading 403.
            return subject.getRole() == Role.ADMIN;
        }
        return allows(subject, delivery, parsed);
    }

    /**
     * Pure rule table, separated from persistence so it can be tested as a
     * matrix without a database.
     */
    public static boolean allows(User subject, Delivery delivery, AbacAction action) {
        if (subject == null || subject.getId() == null || delivery == null || action == null) {
            return false;
        }
        Role role = subject.getRole();
        if (role == Role.ADMIN) {
            return true;
        }
        UUID subjectId = subject.getId();
        boolean owner = delivery.getClient() != null && subjectId.equals(delivery.getClient().getId());
        boolean assignee = delivery.getCourier() != null && subjectId.equals(delivery.getCourier().getId());
        if (role == Role.CLIENT) {
            if (!owner) {
                return false;
            }
            return switch (action) {
                case READ, PAY, CANCEL, RATE -> true;
                case DELETE -> delivery.getStatus() == DeliveryStatus.DELIVERED
                        || delivery.getStatus() == DeliveryStatus.CANCELLED;
                default -> false;
            };
        }
        if (role == Role.LIVREUR) {
            if (!assignee) {
                return false;
            }
            return switch (action) {
                case READ, UPDATE_STATUS, UPDATE_LOCATION -> true;
                default -> false;
            };
        }
        return false;
    }
}
