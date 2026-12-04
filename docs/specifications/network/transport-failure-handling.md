# Transport failures when sending a message

A direct send of an encrypted mailbox message succeeds after the local write completes. A rejected
dial, a closed connection or an interrupted write reports failure to the sender. When the sender
has network connections, it then submits the encrypted entry to mailbox storage. A completed
write does not acknowledge receipt or processing by the remote peer.

When a response or keep-alive send fails on a stopped socket, its disconnect accounts for the
peer fault. Several failed writes on that socket still count as one disconnect.

An outbound connection to a persisted peer lowers the count of failed connection attempts of that
peer, so a session that opens and later closes leaves the count unchanged, whatever the close reason.

## Pending peer exchange

A disconnect ends a pending peer exchange when the socket carrying the request closes or the local
filter bans the requested address. Another socket at the same address can close independently. If
the send completes on a socket that has already closed, the node releases the request for retry.
