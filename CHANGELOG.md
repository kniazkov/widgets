# Changelog

Versions follow the policy in [RELEASING.ru.md](docs/maintainers/RELEASING.ru.md).
A heading describes a release candidate; publication is confirmed only by its immutable tag
and published artifacts. Entries never imply an artifact is already on Maven Central.

## [0.2.4]

- Open the next compatible release candidate for the Imageboard prerequisites.
- No public API changes in this version bump. Continue using the published release
  until the candidate is published.

## [0.2.3]

- Add `RootWidget.beep()` and configurable browser-generated tones, with gesture-based audio
  activation, bounded playback, lifecycle cleanup and an AllWidgets button example.
- Validate tone parameters and cover blocked audio, protocol replay and resource cleanup.

### Compatibility

- Additive Java API; existing method signatures and protocol version numbers are unchanged.
- Audio may require a click, tap or key press. Blocked tones are discarded without interrupting UI.
- Upgrade Java and browser resources together, recompile consumers and reload existing tabs.

## [0.2.2]

- Fix database/UI lock inversions during property reads, model replacement and disposal.
- Subscription generations discard obsolete callbacks and clean up registrations that finish
  after replacement or close; model methods and view callbacks run outside the binding monitor.
- Serialize reentrant/concurrent view delivery and prevent a stale initial snapshot from
  overwriting a newer model notification.
- Allow listeners of single-threaded models to detach or rebind during notification without
  invalidating the listener iteration.
- Deterministic concurrency regressions reproduce the database callback cycle without Foundry19,
  and cover registration races, cleanup, style ownership and callback failures.
- Camera startup remains controlled by application buttons through the disabled property.

### Compatibility

- Public method signatures and database commit/notification ordering are unchanged.
- Sequential binding callbacks remain synchronous. Reentrant or concurrent notifications are
  queued while a view callback is running; already selected callbacks may finish after close,
  while obsolete pending updates are discarded. Models retain their own threading contracts.
- Recompile consumers and deploy Java/browser resources together.

## [0.2.1]

- Local camera QR scanner with explicit permission and application acknowledgement.
- Repeated-frame protection, inverted QR decoding and camera lifecycle cleanup.

## [0.2.0]

First versioned baseline after the historical `0.1` development artifact.

- Public HTML and per-page metadata (`PublicPage`).
- Explicit single-owner deployment, native WSS transport and bounded HTTP fallback.
- Forms, keyboard actions, accessibility, navigation, overlays, data tables and upload manager.
- Lifecycle, protocol limits, acknowledged events and sequenced updates.
- Java/browser build identity; version-pinned resource URLs and explicit stale-client refusal.
- Clean release artifact verification and an independently compiled Maven consumer.

### Compatibility and migration

- Java 21 required. HTTP envelope 1, ordered updates 2, bundle negotiation 1.
- **Breaking from 0.1:** browser clients without the exact loaded bundle identity cannot
  create a UI session. Deploy Java and browser resources together and reload open tabs.
- API changes accumulated under 0.1 are not claimed binary-compatible. Recompile the consumer
  and run its tests before upgrading. See the review checklist and individual contract docs.
- Runtime UI sessions are ephemeral. Rollback requires the old application artifact and a reload;
  business-data migrations and their rollback belong to the consumer application.

## [0.1]

Historical unversioned-development baseline. Different commits used the same Maven coordinate;
retain the exact source SHA and artifact when reproducing an installation.
