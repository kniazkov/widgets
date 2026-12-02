# Browser beep

Available in the development sources; not part of the published 0.2.2 release.

Send a one-time sound command from any server-side handler that has the page root:

```java
button.onClick(event -> root.beep());

// Frequency in Hz, duration in milliseconds, linear volume from 0 to 1:
root.beep(1200, 250, 0.3);
```

`beep()` uses 880 Hz, 120 ms and volume 0.15. The browser synthesizes a sine tone with
short fade-in/fade-out ramps; no sound files or external services are needed.
Frequency must be 20–20000 Hz, duration 10–5000 ms, and volume finite and within 0–1.
Invalid arguments throw `IllegalArgumentException`; zero volume is silent.

Browsers can block audio until a real click, tap or key press. Widgets prepares audio during
that interaction, so a later server response can play the tone. Blocked commands are discarded,
not replayed on the next click. Browser/site permissions, device volume and mute still apply.
See the browser's [autoplay policy](https://developer.chrome.com/blog/autoplay/#web_audio).

Only the active retained page plays commands. A new beep replaces the previous tone;
the client does not queue overlapping sounds. Replayed protocol updates do not repeat a beep.
Unsupported or failed audio does not interrupt UI updates. Page disposal or a fatal client
error stops the tone, removes gesture listeners and closes the audio context.

Try the **Beep** button in the **Button** section of `AllWidgets`.
Deploy Java and browser resources together as usual.
