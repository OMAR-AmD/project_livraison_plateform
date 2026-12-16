package com.delivery.backend.modules.ai;

/**
 * Admin decision on a flagged trajectory, stored as a feedback label.
 *
 * <p>{@link #CONFIRMED} and {@link #DISMISSED} are the two labels a future
 * training export can use (anomaly confirmed vs false alarm). {@link #ESCALATED}
 * means the run needs a closer look and is deliberately not a training label.
 */
public enum ReviewDecision {
    CONFIRMED,
    DISMISSED,
    ESCALATED
}
