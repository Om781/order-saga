package io.github.om781.ordersaga.order.ordering;

/**
 * Where an order is in the saga. Every order starts PENDING; inventory's answer (milestone 3) moves it to CONFIRMED
 * or REJECTED, and nothing moves after that.
 */
public enum OrderStatus {
    PENDING,
    CONFIRMED,
    REJECTED
}
