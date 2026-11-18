package com.delivery.backend.modules.ai;

import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Deterministic guardrail for the small, static customer FAQ.
 *
 * <p>The FAQ has eight stable policy topics. The local 3B model paraphrases
 * them unreliably: during the audit rehearsal it turned the max/floor pricing
 * formula into "base price plus per-km" and claimed that a 15-minute delay did
 * not qualify for the 10% refund. High-confidence FAQ intents are therefore
 * answered in code, before the LLM.</p>
 *
 * <p>This is a guardrail, not a replacement for the assistant. The LLM, vector
 * store and tools remain responsible for specific orders, live telemetry and
 * open-ended questions. The deterministic path also keeps the FAQ usable when
 * Ollama is down.</p>
 */
public final class FaqPolicyAnswerer {

    private static final String DELAY =
            "Delay policy: if your parcel is more than 10 minutes late, you are entitled "
                    + "to a 10% automatic refund. If the delay exceeds 45 minutes, the delivery "
                    + "is refunded in full.";

    private static final String COLD_CHAIN =
            "Cold chain policy: orders containing fresh products are transported in insulated "
                    + "bags maintaining a temperature of 4 degrees Celsius.";

    private static final String DAMAGED =
            "Damaged item policy: take a photo and send it to support within 24 hours for a "
                    + "full refund.";

    private static final String PAYMENT =
            "Payment policy: online payments are secure. We do not accept cash on delivery.";

    private static final String COVERAGE =
            "Coverage area: we currently deliver across the whole of Casablanca; Rabat is "
                    + "outside our coverage area.";

    private static final String PRICING =
            "Pricing policy: the fare is max(15 MAD, ceil(5 x road distance in km)); 15 MAD "
                    + "is a floor, not a base added on top. For example, a 2.5 km trip costs "
                    + "15 MAD, and a 4 km trip costs 20 MAD. The price is computed by the server "
                    + "from the real road route between pickup and drop-off; the browser figure "
                    + "cannot be changed by the client.";

    private static final String CANCELLATION =
            "Cancellation policy: an order can be cancelled free of charge while it is still "
                    + "pending. Once a courier has been assigned and the parcel is in transit, "
                    + "cancellation is no longer possible.";

    private static final String PHONE =
            "I don't know a customer support phone number. Please use the online chat support.";

    /**
     * Matches a concrete delivery UUID. A question containing one is a specific
     * order question and must go to the LLM/tools, not to the policy fast path.
     */
    private static final Pattern ORDER_ID = Pattern.compile(
            "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");

    private FaqPolicyAnswerer() {
    }

    public static Optional<String> answer(String question) {
        if (question == null || question.isBlank()) {
            return Optional.empty();
        }
        String q = question.toLowerCase(Locale.ROOT);

        if (isSpecificOrderQuestion(q)) {
            return Optional.empty();
        }
        if (containsAny(q, "phone", "telephone", "support number")) {
            return Optional.of(PHONE);
        }
        if (containsAny(q, "damaged", "damage", "broken")) {
            return Optional.of(DAMAGED);
        }
        if (containsAny(q, "cold", "fresh", "temperature", "insulated")) {
            return Optional.of(COLD_CHAIN);
        }
        if (containsAny(q, "cash", "payment", "secure", "pay ")) {
            return Optional.of(PAYMENT);
        }
        if (containsAny(q, "rabat", "casablanca", "coverage", "deliver to", "delivery area")) {
            return Optional.of(COVERAGE);
        }
        if (containsAny(q, "cancel", "cancellation")) {
            return Optional.of(CANCELLATION);
        }
        if (containsAny(q, "price", "pricing", "cost", "fare", "minimum", "km",
                "kilometre", "kilometer", "charge", "quote")) {
            return Optional.of(PRICING);
        }
        if (containsAny(q, "late", "delay", "refund", "refunded")) {
            return Optional.of(DELAY);
        }
        return Optional.empty();
    }

    private static boolean isSpecificOrderQuestion(String q) {
        if (q.contains("where is") || q.contains("status of") || q.contains("track")) {
            return true;
        }
        if (ORDER_ID.matcher(q).find()) {
            return true;
        }
        return q.contains("my order")
                && containsAny(q, "price", "cost", "status", "where", "track", "arrive",
                "delivery date", "refund");
    }

    private static boolean containsAny(String text, String... needles) {
        for (String needle : needles) {
            if (text.contains(needle)) {
                return true;
            }
        }
        return false;
    }
}
