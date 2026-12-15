
## Server-side transport peer

In `Page.create`, `context.getRemoteAddress()` returns an
`Optional<InetAddress>` with the immediate peer of the HTTP request that
creates the page. A new interactive page, internal navigation, and a fresh
tab each use their own page-creation request. The address is not tied to
`browserId`, inherited from another tab, or automatically returned to
the browser. A manually constructed `PageContext` has no peer address.

For a direct connection the address belongs to the connecting machine.
Behind a reverse proxy it is normally the address of the last proxy, not
that of the visitor. Widgets does not consult `Forwarded`, `X-Forwarded-For`,
other address headers, or URL/form fields. Role and authentication policy
belong to the application; IP is not proof of identity.

For a private local diagnostic, derive a boolean on the server and do not put
the raw address in a widget, public document or client response:

```java
final boolean localPeer = context.getRemoteAddress()
    .map(java.net.InetAddress::isLoopbackAddress)
    .orElse(false);
```

See the loopback-only example at `http://localhost:18489`:

```bash
./run.sh com.kniazkov.widgets.example.PeerAddressExample
```

### Optional address binding

Set `new Options.Builder().setBindPageToRemoteAddress(true)` to bind each live
browser document, including its internal navigation and page channels, to the
direct IP of its first page request. By default this option is off. HTTP
synchronization, uploads, channel lifecycle actions and WebSocket subscriptions
check the physical connection address, not forwarding headers or ports. A
different or unavailable address cannot read or change the old channel. While
the original document remains live, reconnecting from its address can resume
the same update stream. A fresh document is evaluated with its new address.

HTTP and push must see the same direct client or proxy address. If both go
through one proxy address, the check does not distinguish visitors behind it.
The option is not a replacement for authentication or application permissions.
To turn it on in the example, use `PeerAddressExample 18489 true`.
