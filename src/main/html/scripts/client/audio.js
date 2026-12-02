/*
 * Copyright (c) 2026 Ivan Kniazkov
 */

// One context and at most one tone per retained page. Never queue blocked sounds.
let beepContext = null;
let beepTone = null;
let beepDisposed = false;
const beepGestures = ["pointerdown", "touchend", "click", "keydown"];

function beepPageActive() {
    return (
        !beepDisposed &&
        !clientDisposed &&
        !clientFailed &&
        (!pageContext || pageContext.isActive())
    );
}

function getBeepContext() {
    if (!beepContext || beepContext.state === "closed") {
        const Audio = window.AudioContext || window.webkitAudioContext;
        if (!Audio) return null;
        beepContext = new Audio();
    }
    return beepContext;
}

// Server replies arrive after the gesture. Unlock audio synchronously in its capture phase.
function unlockBeep(event) {
    if (!event.isTrusted || !beepPageActive()) return;
    try {
        const context = getBeepContext();
        if (context && context.state !== "running") {
            Promise.resolve(context.resume()).catch(() => {});
        }
    } catch {
        // Audio permission/device failure must not break normal input handling.
    }
}

for (const type of beepGestures) window.addEventListener(type, unlockBeep, true);

function stopBeepTone() {
    beepTone?.();
    beepTone = null;
}

function playBeep(data) {
    const { frequency, duration, volume } = data;
    if (
        !Number.isInteger(frequency) ||
        frequency < 20 ||
        frequency > 20000 ||
        !Number.isInteger(duration) ||
        duration < 10 ||
        duration > 5000 ||
        !Number.isFinite(volume) ||
        volume < 0 ||
        volume > 1
    )
        return false;
    if (!beepPageActive() || volume === 0) return true;
    let oscillator;
    let gain;
    const cleanup = () => {
        if (beepTone === cleanup) beepTone = null;
        if (oscillator) {
            oscillator.onended = null;
            try {
                oscillator.stop();
            } catch {
                /* Already stopped or never started. */
            }
            oscillator.disconnect();
        }
        gain?.disconnect();
    };
    try {
        const context = getBeepContext();
        if (!context || context.state !== "running") return true;
        stopBeepTone();
        oscillator = context.createOscillator();
        gain = context.createGain();
        oscillator.type = "sine";
        oscillator.frequency.setValueAtTime(frequency, context.currentTime);
        const start = context.currentTime;
        const end = start + duration / 1000;
        // Short attack/release ramps avoid clicks at the boundaries of the tone.
        gain.gain.setValueAtTime(0, start);
        gain.gain.linearRampToValueAtTime(volume, start + 0.005);
        gain.gain.setValueAtTime(volume, end - 0.005);
        gain.gain.linearRampToValueAtTime(0, end);
        oscillator.connect(gain);
        gain.connect(context.destination);
        oscillator.onended = cleanup;
        beepTone = cleanup;
        oscillator.start(start);
        oscillator.stop(end);
    } catch {
        cleanup();
    }
    return true;
}

function disposeBeep() {
    if (beepDisposed) return;
    beepDisposed = true;
    for (const type of beepGestures) window.removeEventListener(type, unlockBeep, true);
    stopBeepTone();
    try {
        if (beepContext && beepContext.state !== "closed") {
            Promise.resolve(beepContext.close()).catch(() => {});
        }
    } catch {
        // A failed audio device can also reject closing; the runtime is already detached.
    }
    beepContext = null;
}
