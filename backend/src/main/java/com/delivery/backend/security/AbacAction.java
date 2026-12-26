package com.delivery.backend.security;

/**
 * Actions an authenticated subject may attempt on a delivery resource.
 * Kept as an enum so a typo in a SpEL policy expression fails closed (the
 * policy returns false for an unknown action) instead of matching loosely.
 */
public enum AbacAction {
    READ,
    UPDATE_STATUS,
    UPDATE_LOCATION,
    CANCEL,
    PAY,
    RATE,
    DELETE,
    ASSIGN,
    READ_TRAJECTORY,
    WRITE_REVIEW
}
