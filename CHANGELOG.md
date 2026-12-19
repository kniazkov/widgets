# Changelog

Versions follow the policy in [RELEASING.ru.md](docs/maintainers/RELEASING.ru.md).
A heading describes a release candidate; publication is confirmed only by its immutable tag
and published artifacts. Entries never imply an artifact is already on Maven Central.

## [0.2.6]

- Add opt-in [same-page links](docs/MARKDOWN.md#same-page-targets-for-real-links)
  that retain the active draft and select a mounted target without rebuilding the page.
- HTTP and ordered-update protocol versions are unchanged. The new declaration is
  supported by the matching browser bundle; upgrade Java and browser resources together.
  Consumers using the new API must remove that call before rolling back to 0.2.5.

## [0.2.5]

- Localize the notice for a FileLoader selection above the configured upload limit
  in English and Russian. Optional `onRejected` callbacks receive the reason and
  configured byte limit before later form actions; applications can clear stale selections.
- Existing FileLoader handlers, server limits and upload transport are unchanged.
  Consumers that want to react to rejected selections can opt in to
  [the new callback](docs/UPLOAD_MANAGER.md#fileloader-size-rejection).
- Use a matched Java package and browser bundle on all nodes. Roll back both together;
  consumers using the new callback must keep 0.2.5 or remove the callback before rollback.

## [0.2.4]

- Observe transaction-level snapshots of live database queries and bind an ordered
  result to a page with [LiveRecordPanel](docs/DATABASE.md#binding-an-ordered-result-to-a-panel).
  Visible records retain their widgets on reorder; each page has its own limit and binding.
- Apply selection edits to the current text draft, opt into
  [short-message Markdown](docs/MARKDOWN.md), and scroll to mounted widgets or
  follow new content only when the reader is already at the bottom (see [page tail](docs/PAGE_TAIL.md)).
- Enforce independent image upload limits and process animated GIFs with bounded decoding
  and a static fallback when the result cannot fit (see [image processing](docs/IMAGE_PROCESSING.md)).
- Expose the direct peer address in PageContext and optionally bind an open page
  to that address. Upgrade the Webserver dependency to 2.1.0.
- Add access-checked GET handlers for uploaded resources, and make the multipart
  limits and upload manager behavior explicit in the [upload guide](docs/UPLOAD_MANAGER.md).

### Compatibility

- New page options and Markdown behavior are opt-in. The default Markdown mode,
  unbound pages, and the HTTP and ordered-update protocol versions remain unchanged.
- Upgrade all Widgets modules together, recompile consumers, and reload open browser
  pages after switching the deployed build. Do not mix the Java and browser assets
  from different builds. To roll back, restore the previous complete build and reload.
- Until the tag and Maven artifacts are published, keep using the published version
  in projects that build from Maven Central.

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
