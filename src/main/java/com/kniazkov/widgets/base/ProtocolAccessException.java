/*
 * Copyright (c) 2026 Ivan Kniazkov
 */
package com.kniazkov.widgets.base;

/**
 * A transport rejection with no submitted values in the exception or HTTP response.
 */
final class ProtocolAccessException extends RuntimeException {
    /**
     * Serialization identifier.
     */
    private static final long serialVersionUID = 1L;
    /**
     * Whether a fresh document bootstrap is required.
     */
    private final boolean sessionExpired;
    /**
     * Whether authenticated credentials were presented from a different transport peer.
     */
    private final boolean peerMismatch;

    /**
     * @param sessionExpired whether the browser's transport session has ended
     */
    ProtocolAccessException(final boolean sessionExpired) {
        this(sessionExpired, false);
    }

    /**
     * @param sessionExpired whether the browser's transport session has ended
     * @param peerMismatch whether retry from the original address may succeed
     */
    private ProtocolAccessException(final boolean sessionExpired, final boolean peerMismatch) {
        super("Widgets protocol access denied");
        this.sessionExpired = sessionExpired;
        this.peerMismatch = peerMismatch;
    }

    /**
     * @return rejection that leaves the already verified channel available on its original peer
     */
    static ProtocolAccessException wrongPeer() {
        return new ProtocolAccessException(false, true);
    }

    /**
     * @return protocol response field, without identifying or disclosing either address
     */
    String responseKey() {
        return this.sessionExpired ? "sessionExpired"
            : this.peerMismatch ? "peerMismatch" : "accessDenied";
    }
}
