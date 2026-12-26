# ABAC — Attribute-Based Access Control

The platform authenticates with a JWT (local or Keycloak) and gates URLs by
role (`/api/v1/client/**` → CLIENT, `/courier/**` → LIVREUR, `/admin/**` →
ADMIN). Those URL gates are only a coarse first filter. **Resource-level
decisions are attribute-based**: the policy in
`backend/src/main/java/com/delivery/backend/security/AbacPolicy.java` combines
three families of attributes instead of the role alone.

## Attributes

| Family | Attributes |
|---|---|
| **Subject** | user id, role (one attribute among others) |
| **Resource** (delivery) | owner `client.id`, assignee `courier.id`, lifecycle status (`PENDING` … `DELIVERED`, `CANCELLED`) |
| **Action** | `READ`, `UPDATE_STATUS`, `UPDATE_LOCATION`, `CANCEL`, `PAY`, `RATE`, `DELETE`, `ASSIGN`, `READ_TRAJECTORY`, `WRITE_REVIEW` |

## Policy matrix (non-admin)

| Action | CLIENT (owner) | CLIENT (other) | LIVREUR (assignee) | LIVREUR (other) |
|---|---|---|---|---|
| `READ` | allow | deny | allow | deny |
| `PAY` / `CANCEL` / `RATE` | allow | deny | deny | deny |
| `DELETE` | allow only if status is `DELIVERED` or `CANCELLED` | deny | deny | deny |
| `UPDATE_STATUS` / `UPDATE_LOCATION` | deny | deny | allow (domain service still enforces transitions) | deny |
| `ASSIGN`, `READ_TRAJECTORY`, `WRITE_REVIEW` | deny | deny | deny | deny |

ADMIN is allowed every action. An unknown action or missing subject **fails
closed** (deny); an unknown delivery is denied for non-admins (no id probing),
while an admin passes through so the service answers its honest "Delivery not
found" instead of a misleading 403.

## How it is enforced

Controllers call the policy through Spring method security:

```java
@PreAuthorize("@abac.can(authentication.principal, #id, 'UPDATE_LOCATION')")
@PatchMapping("/{id}/location")
```

`AbacPolicy.can(subject, deliveryId, action)` loads the delivery and evaluates
the pure rule table `allows(subject, delivery, action)`. Covered endpoints:

- `ClientDeliveryController`: pay, cancel, delete, rate, handover-code, read location
- `CourierDeliveryController`: update status, update location
- `AdminDeliveryController`: assign, update status, delete, read location, fraud-trail, proof, chain anchor
- `DeliveryIntegrityController`, `TrajectoryReviewController`: read trajectory/review, write review

When a policy denies, `GlobalExceptionHandler` maps `AccessDeniedException` to
HTTP 403. The role URL gate remains as defense in depth; ABAC adds the
owner/assignee/state dimension RBAC alone cannot express.

## Tested rules

`AbacPolicyTest` covers the matrix above: admin allowed everywhere, client
ownership and delete-on-closed-state, courier assignment only, and fail-closed
unknown subjects/deliveries/actions.

## Honest limits

- Policies are code-defined (in Java), not written in an external policy
  language such as Rego/OPA or XACML. For this scale that keeps the rules
  testable in the same suite as the code they protect; a multi-team deployment
  would likely extract them.
- The URL role gate is still role-based on purpose (cheap pre-filter); the
  attribute policy is the authoritative resource decision.
