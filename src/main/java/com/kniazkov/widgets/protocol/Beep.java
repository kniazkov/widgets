/*
 * Copyright (c) 2026 Ivan Kniazkov
 */
package com.kniazkov.widgets.protocol;

import com.kniazkov.json.JsonObject;
import com.kniazkov.widgets.common.RMId;

/**
 * A one-time synthesized sound in the current browser page.
 */
public final class Beep extends Update {
    /**
     * Frequency in hertz.
     */
    private final int frequency;
    /**
     * Duration in milliseconds.
     */
    private final int duration;
    /**
     * Linear gain between zero and one.
     */
    private final double volume;

    /**
     * Creates a bounded sound command.
     * @param frequency frequency from 20 to 20000 Hz
     * @param duration duration from 10 to 5000 milliseconds
     * @param volume finite gain from 0 to 1; zero is silent
     * @throws IllegalArgumentException if any argument is outside its range
     */
    public Beep(final int frequency, final int duration, final double volume) {
        super(RMId.INVALID);
        if (frequency < 20 || frequency > 20000 || duration < 10 || duration > 5000
                || !Double.isFinite(volume) || volume < 0 || volume > 1) {
            throw new IllegalArgumentException("Invalid beep frequency, duration or volume");
        }
        this.frequency = frequency;
        this.duration = duration;
        this.volume = volume;
    }

    @Override
    public Update clone() {
        return new Beep(this.frequency, this.duration, this.volume);
    }

    @Override
    protected String getAction() {
        return "beep";
    }

    @Override
    protected void fillJsonObject(final JsonObject obj) {
        obj.addNumber("frequency", this.frequency);
        obj.addNumber("duration", this.duration);
        obj.addNumber("volume", this.volume);
    }
}
