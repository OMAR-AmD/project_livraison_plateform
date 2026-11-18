package com.delivery.backend.modules.ai;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class FaqPolicyAnswererTest {

    @Test
    @DisplayName("the static FAQ is answered deterministically, without the LLM")
    void answersTheStaticFaq() {
        assertAnswer("My parcel is 15 minutes late. What refund can I get?",
                "10% automatic refund", "45 minutes", "full");
        assertAnswer("My delivery is 60 minutes late. What is the refund?",
                "10% automatic refund", "45 minutes", "full");
        assertAnswer("How are fresh products kept cold?",
                "insulated bags", "4 degrees Celsius");
        assertAnswer("My item arrived damaged. What should I do?",
                "photo", "24 hours", "full refund");
        assertAnswer("Can I pay cash on delivery?",
                "do not accept cash", "online payments are secure");
        assertAnswer("Do you deliver to Rabat?",
                "Casablanca", "Rabat is outside");
        assertAnswer("What is the delivery price formula?",
                "max(15 MAD", "ceil(", "4 km trip costs 20 MAD");
        assertAnswer("What is the minimum delivery price?",
                "15 MAD is a floor");
        assertAnswer("How much does a 4 km delivery cost?",
                "4 km trip costs 20 MAD");
        assertAnswer("Can I change the price in my browser?",
                "server", "cannot be changed");
        assertAnswer("Can I cancel my order while it is pending?",
                "cancelled free of charge", "still pending");
        assertAnswer("Can I cancel after a courier has been assigned?",
                "courier", "no longer possible");
        assertAnswer("Is online payment secure?",
                "online payments are secure");
        assertAnswer("Is the 10% refund automatic if my parcel is 15 minutes late?",
                "10% automatic refund");
        assertAnswer("What is your customer support phone number?",
                "don't know", "online chat");
    }

    @Test
    @DisplayName("a specific order or live tracking question is left to the LLM/tools")
    void leavesSpecificOrdersToTheLlm() {
        assertTrue(FaqPolicyAnswerer.answer("Where is my order?").isEmpty());
        assertTrue(FaqPolicyAnswerer.answer(
                "What is the status of order 550e8400-e29b-41d4-a716-446655440000?").isEmpty());
        assertTrue(FaqPolicyAnswerer.answer(
                "My order 550e8400-e29b-41d4-a716-446655440000 is late").isEmpty());
    }

    @Test
    @DisplayName("the delay answer does not deny a 15-minute delay")
    void delayAnswerIsLiteral() {
        String answer = FaqPolicyAnswerer.answer(
                "Is the 10% refund automatic if my parcel is 15 minutes late?").orElseThrow();
        assertTrue(answer.contains("more than 10 minutes"));
        assertFalse(answer.contains("not 15 minutes"));
    }

    private static void assertAnswer(String question, String... snippets) {
        String answer = FaqPolicyAnswerer.answer(question)
                .orElseThrow(() -> new AssertionError("no deterministic answer for: " + question));
        for (String snippet : snippets) {
            assertTrue(answer.contains(snippet),
                    () -> "missing '" + snippet + "' in: " + answer);
        }
    }
}
