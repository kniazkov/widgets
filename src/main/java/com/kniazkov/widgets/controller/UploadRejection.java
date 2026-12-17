/*
 * Copyright (c) 2026 Ivan Kniazkov
 */
package com.kniazkov.widgets.controller;

/**
 * Notification that the browser rejected a file before creating an upload.
 *
 * @param reason reason reported by the file loader
 * @param limitBytes configured server maximum for one file, in bytes
 */
public record UploadRejection(Reason reason, int limitBytes) {
    /**
     * Supported reasons for local selection rejection.
     */
    public enum Reason {
        /**
         * The selected file exceeds the maximum size for one upload.
         */
        FILE_TOO_LARGE
    }
}
