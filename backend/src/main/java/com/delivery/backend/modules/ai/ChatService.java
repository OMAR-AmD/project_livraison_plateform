package com.delivery.backend.modules.ai;

import com.delivery.backend.modules.auth.User;
import com.delivery.backend.modules.delivery.DeliveryService;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.prompt.PromptTemplate;
import org.springframework.ai.document.Document;
import org.springframework.ai.reader.TextReader;
import org.springframework.ai.transformer.splitter.TokenTextSplitter;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * The customer-facing assistant: local RAG over the FAQ plus the caller's live
 * order state, served by a locally hosted language model.
 *
 * <p><strong>The assistant is optional and must never prevent the platform from
 * starting.</strong> Both the embedding model and the chat model live in Ollama.
 * When Ollama is not running, the retrieval corpus cannot be built and the model
 * cannot be called, so this service degrades: the delivery platform still boots,
 * still books, prices, dispatches and tracks, and only the chat feature reports
 * itself unavailable.
 *
 * <p>That behaviour is deliberate. Previously the corpus was loaded in a
 * {@code @PostConstruct} that was allowed to throw, which meant a missing local
 * LLM took down the entire Spring context — every endpoint 500'd because a
 * delivery platform could not deliver anything without a chatbot. The failure is
 * now captured into {@link #retrievalReady} and reported per-request.
 */
@Service
public class ChatService {

    private static final Logger log = LoggerFactory.getLogger(ChatService.class);

    /** Returned to the client when the local model stack is not available. */
    static final String UNAVAILABLE_MESSAGE =
            "The assistant is currently unavailable because the local language model is not "
                    + "responding. Everything else in the platform still works — start Ollama and "
                    + "pull the llama3.2:3b and nomic-embed-text models to enable chat.";

    private final ChatClient chatClient;
    private final VectorStore vectorStore;
    private final DeliveryService deliveryService;
    private final JdbcTemplate jdbcTemplate;

    /** False when the FAQ could not be embedded because Ollama was unreachable. */
    private volatile boolean retrievalReady = false;

    /**
     * The complete FAQ text, injected into every prompt because the corpus is
     * tiny. Retrieval still runs, but a missed chunk must not make the model
     * claim that a policy (or a price example) is unavailable.
     */
    private volatile String fullFaq = "";

    @Value("classpath:faq.txt")
    private Resource faqResource;

    @Value("${spring.ai.vectorstore.pgvector.table-name:vector_store}")
    private String tableName;

    @Value("${spring.ai.vectorstore.pgvector.dimensions:768}")
    private int dimensions;

    public ChatService(ChatClient.Builder chatClientBuilder,
                       VectorStore vectorStore,
                       DeliveryService deliveryService,
                       JdbcTemplate jdbcTemplate) {
        this.chatClient = chatClientBuilder.build();
        this.vectorStore = vectorStore;
        this.deliveryService = deliveryService;
        this.jdbcTemplate = jdbcTemplate;
    }

    /**
     * Creates the retrieval table if it is absent, and replaces it if an older,
     * incompatible one is in the way.
     *
     * <p>Spring AI can do this itself via {@code initialize-schema}, but it does
     * so while the application context is starting, where a failure is fatal.
     * The pgvector extension has to be installed by a superuser, which a real
     * deployment's application user frequently is not, so this is a realistic
     * failure rather than a theoretical one. Doing it here means a missing
     * extension disables the assistant instead of preventing the platform from
     * starting at all.
     *
     * <p>{@code CREATE TABLE IF NOT EXISTS} is not enough on its own: an earlier
     * build of this project left a {@code vector_store} table holding
     * {@code metadata json} and no {@code embedding} column at all, which the
     * {@code IF NOT EXISTS} check happily skips and every later query then fails
     * on. The table is a derived cache of faq.txt that is rebuilt on every
     * start, so discarding an incompatible one costs nothing.
     */
    private void ensureSchema() {
        Boolean tableExists = jdbcTemplate.queryForObject("""
                SELECT to_regclass(?) IS NOT NULL
                """, Boolean.class, tableName);

        if (Boolean.TRUE.equals(tableExists)) {
            Integer columns = jdbcTemplate.queryForObject("""
                    SELECT count(*) FROM information_schema.columns
                    WHERE table_name = ? AND column_name = 'embedding'
                    """, Integer.class, tableName);

            if (columns != null && columns == 0) {
                log.warn("Table {} exists but has no embedding column; recreating it", tableName);
                jdbcTemplate.execute("DROP TABLE IF EXISTS " + tableName);
            }
        }

        jdbcTemplate.execute("""
                CREATE TABLE IF NOT EXISTS %s (
                    id uuid PRIMARY KEY,
                    content text,
                    metadata jsonb,
                    embedding vector(%d)
                )
                """.formatted(tableName, dimensions));
    }

    /**
     * Builds the retrieval corpus at startup.
     *
     * <p>Never throws. The FAQ is the entire corpus and is only a few lines, so it
     * is rebuilt on every start: an "only load when the store is empty" check
     * would be a trap, because if the source text is edited or translated while
     * the store already holds chunks, the stale version keeps being served
     * alongside the new one.
     */
    @PostConstruct
    public void initVectorStore() {
        try {
            // Must happen before any query. If the pgvector extension is
            // missing this throws and the catch below disables the assistant.
            ensureSchema();

            // topK is deliberately oversized: a low value would clear only part of
            // the store, leaving stale chunks to be retrieved with the new ones.
            SearchRequest request = SearchRequest.query("delivery policy refund payment")
                    .withTopK(500)
                    .withSimilarityThresholdAll();
            List<Document> existing = vectorStore.similaritySearch(request);
            if (!existing.isEmpty()) {
                vectorStore.delete(existing.stream().map(Document::getId).toList());
                log.info("Cleared {} stale FAQ chunks from the vector store", existing.size());
            }

            TextReader textReader = new TextReader(faqResource);
            List<Document> documents = textReader.get();
            this.fullFaq = documents.stream()
                    .map(Document::getContent)
                    .collect(Collectors.joining("\n"));
            TokenTextSplitter splitter = new TokenTextSplitter();
            vectorStore.add(splitter.apply(documents));

            retrievalReady = true;
            log.info("FAQ loaded into the vector store ({} documents, {} chars). Assistant is ready.",
                    documents.size(), fullFaq.length());

        } catch (Exception e) {
            retrievalReady = false;
            log.warn("""

                    ================================================================
                     The AI assistant is DISABLED and the rest of the platform will run normally.
                     Cause: {}: {}
                     To enable it, start Ollama and pull the required models:
                       ollama serve
                       ollama pull llama3.2:3b
                       ollama pull nomic-embed-text
                    ================================================================
                    """,
                    e.getClass().getSimpleName(), e.getMessage());
        }
    }

    /** True when the local model stack answered during startup. */
    public boolean isReady() {
        return retrievalReady;
    }

    public String chatWithClient(String question, User client) {
        // The eight static FAQ topics are answered in code: the local 3B model
        // paraphrased the pricing floor and the 15-minute delay incorrectly.
        // Specific orders and open-ended questions still go through the LLM.
        String deterministic = FaqPolicyAnswerer.answer(question).orElse(null);
        if (deterministic != null) {
            return deterministic;
        }

        if (!retrievalReady) {
            return UNAVAILABLE_MESSAGE;
        }

        String faqContext;
        try {
            SearchRequest request = SearchRequest.query(question)
                    .withTopK(20)
                    .withSimilarityThresholdAll();
            faqContext = vectorStore.similaritySearch(request).stream()
                    .map(Document::getContent)
                    .collect(Collectors.joining("\n"));
        } catch (Exception e) {
            // The complete FAQ is still in the prompt, so a transient retrieval
            // miss should not take the assistant down.
            log.warn("Retrieval failed mid-request; using the complete FAQ only: {}", e.getMessage());
            faqContext = "";
        }

        // Live order state, so the assistant can answer about the caller's actual
        // deliveries rather than a generic policy answer.
        String deliveriesContext = deliveryService.getDeliveriesForClient(client).stream()
                .filter(d -> d.getStatus() != com.delivery.backend.modules.delivery.DeliveryStatus.DELIVERED)
                .filter(d -> d.getStatus() != com.delivery.backend.modules.delivery.DeliveryStatus.CANCELLED)
                .map(d -> "- Order " + d.getId()
                        + " | pickup: " + d.getPickupAddress()
                        + " | drop-off: " + d.getDropoffAddress()
                        + " | status: " + d.getStatus()
                        + " | price: " + d.getPrice() + " MAD"
                        + " | payment: " + d.getPaymentStatus())
                .collect(Collectors.joining("\n", "Orders:\n", ""));

        if (deliveriesContext.startsWith("Orders:\n") && deliveriesContext.length() == 8) {
            deliveriesContext = "No active orders.";
        }

        String officialFaq = fullFaq.isBlank() ? faqContext : fullFaq;
        String systemMessage = new PromptTemplate("""
                You are the virtual assistant of SwiftDeliver, a last-mile delivery company.
                Your job is to help the customer politely, concisely and professionally in English.

                Complete official FAQ:
                {faq}

                FAQ passages retrieved for this question (may be empty):
                {retrieved}

                The customer's currently active orders:
                {deliveries}

                Rules:
                1. Always answer in English.
                2. General policy questions (delay/refund, cold chain, damaged items,
                   payment, coverage, pricing, cancellation policy) must be answered
                   directly from the complete FAQ. Do NOT ask for an order ID and do
                   NOT call a tool for a general policy question. A generic "my parcel
                   is late" or "my item is damaged" is a policy question, not a
                   specific order.
                3. Only use the order list or a tool when the customer explicitly asks
                   about a specific order (status/details with an ID, or asks to cancel
                   a specific pending order). Use the exact ID from the list; never
                   guess, invent, or claim the customer provided an ID.
                4. Delay policy is literal: more than 10 minutes late qualifies for the
                   10% automatic refund; more than 45 minutes qualifies for a full
                   refund. 15 minutes is more than 10 minutes and qualifies for 10%,
                   not a full refund.
                5. Pricing: quote the FAQ formula exactly: max(15 MAD,
                   ceil(5 x road distance in km)); 15 MAD is a floor, not a base added
                   on top; a 4 km trip costs 20 MAD. The real quote is computed by the
                   server, not by you; do not invent a price for a specific route.
                6. General cancellation policy: pending orders can be cancelled free of
                   charge; once a courier is assigned and the parcel is in transit,
                   cancellation is no longer possible. Do not propose or confirm a
                   cancellation for a policy question.
                7. For a specific order status question, call 'deliveryDetailsFunction'
                   with the exact ID from the list. The tool carries live telemetry
                   (speed, metres to drop-off, position age): use it for "where is my
                   courier" and "how fast" questions; if telemetry is null, say the
                   position is not fresh instead of inventing one.
                8. For a specific cancellation, follow the two-step flow: first call
                   'proposeCancellationFunction' with the ID of one of THEIR OWN PENDING
                   orders, tell them exactly which order is about to be cancelled and
                   ask for confirmation; only after an explicit "yes" call
                   'confirmCancellationFunction' with no arguments. Never confirm
                   without a prior propose, never confirm a different ID, and never
                   cancel on a status or policy question. Do not explain the two steps.
                9. 'deliveryDetailsFunction', 'proposeCancellationFunction' and
                   'confirmCancellationFunction' are the ONLY functions. Never invent
                   another function, never output JSON or a function call as text, and
                   never narrate tool use - just give the final short answer.
                10. If the answer is not in the FAQ, the order list, or a tool result,
                    say politely that you do not know. Never invent an order ID, phone
                    number, price or policy.
                11. When you use a FAQ item, name the policy briefly (for example
                    "Delay policy: ...").
                12. Keep answers short. This is a customer support chat, not a document.
                """).render(Map.of("faq", officialFaq, "retrieved", faqContext,
                "deliveries", deliveriesContext));

        try {
            return chatClient.prompt()
                    .system(systemMessage)
                    .user(question)
                    .functions("proposeCancellationFunction", "confirmCancellationFunction",
                            "deliveryDetailsFunction")
                    .call()
                    .content();
        } catch (Exception e) {
            // Ollama may have gone away after a successful startup.
            log.warn("Chat completion failed: {}: {}", e.getClass().getSimpleName(), e.getMessage());
            return UNAVAILABLE_MESSAGE;
        }
    }
}
