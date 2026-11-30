# Database-backed widget bindings

Fixed in the 0.2.2 release candidate. The regression tests use Widgets alone;
Foundry19 is not required to reproduce the defect.

## Failure mechanism

A UI thread reading a property held the widget monitor while `Property.cast(binding)`
read the model. A database-backed model synchronously waited for `widgets-database`.
That dispatcher was already publishing a live-query callback which detached the same
widget and needed its monitor. Neither thread could progress.

`Binding.setModel`, `setStyleModel` and `close` had a second instance of the same
problem: they called model subscription methods while holding the binding monitor.
Removing only the property read did not fix replacement or cleanup.

## Contracts

- A typed widget binding lookup does not read its model to validate its type again.
  Public `Property.cast` still validates models/bindings supplied by callers.
- Binding state transitions use short monitor sections. Model reads, subscription
  operations, private cascade cleanup and view callbacks run outside that monitor.
- Every replacement owns a distinct listener generation. Older notifications are
  discarded, including a listener snapshot captured before unsubscription.
- A subscription that finishes after replacement or close cleans itself up. Close
  does not wait for another thread to finish registering the listener.
- Callbacks are delivered sequentially. A reentrant or concurrent notification is
  queued while a callback is active; its producer does not wait for that callback.
  An already selected callback may complete after replacement/close. Pending stale
  callbacks are discarded. Ordinary sequential delivery remains synchronous.
- A notification received during the initial snapshot read supersedes that snapshot.
- Only private style cascades are closed. Caller-supplied models remain usable.
- Single-threaded models snapshot their listener collection during notification so
  a listener can safely detach/rebind. A newly added listener starts with the next
  notification. This does not make those models thread-safe.
- Database commits, callback thread identity, final batch visibility and restrictions
  on mutation from commit callbacks are unchanged. No new notification executor is added.

## Regression coverage

`DatabaseBindingConcurrencyTest` forces a live-query callback to overlap a blocked
property read, replacement, binding close or widget retirement (10 repetitions each).
Workers are daemonized and waits are bounded so a regression fails rather than hanging CI.

`BindingConcurrencyTest` covers subscription/close and subscription/replacement races,
stale reads, reentrant registration callbacks, old queued notifications, sequential view
delivery, callback failures, failed subscription cleanup, ownership and idempotence.
It also exercises 2,000 competing replacements and 10,000 reentrant notifications.

`ListenerMutationTest` verifies real `StringModel` listener removal, binding replacement
and addition during notification. Existing database tests continue to enforce atomic
batch visibility and synchronous commit notification semantics.

For diagnosis, restoring only the 0.2.1 Widget fails the database test on `read`;
restoring only its Binding fails it on `rebind`. Both repairs are necessary.
