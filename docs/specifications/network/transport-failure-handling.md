# Transport failures when sending a message

A direct send of an encrypted mailbox message succeeds after the local write completes. A rejected
dial, a closed connection or an interrupted write reports failure to the sender. When the sender
has network connections, it then submits the encrypted entry to mailbox storage. A completed
write does not acknowledge receipt or processing by the remote peer.

## Peer faults

A socket that closes before or during a write counts one peer fault, through its disconnect. A send
that fails on such a socket reports that socket to the sender and adds no fault of its own, whether
it carried a request, a response or a keep-alive. Several failed writes on that socket still count
as one disconnect. Only a send that fails without a socket, such as a failed or rejected dial,
counts a fault against the requested address.

An outbound connection to a persisted peer lowers the count of failed connection attempts of that
peer, so a session that opens and later closes leaves the count unchanged, whatever the close reason.

Known gaps:

- A second shutdown of a socket that has already stopped reports its disconnect again, which
  counts a second fault.
- The initial data, DAO block, DAO state hash and governance republish requests count a send that
  fails on a closed socket as a request fault in addition to the disconnect.
- For the initial data, DAO block and Burning Man accounting block requests, both the request
  handler and the service that started the request count each request fault, such as a timeout.
- An inbound connection learns the address of its peer only after it opened, so it does not lower
  the count, while its disconnect raises it.

## Pending peer exchange

A disconnect ends a pending peer exchange when the socket carrying the request closes or the local
filter bans the requested address. Another socket at the same address can close independently. If
the send completes on a socket that has already closed, or fails because its socket closed, the
node releases the request for retry.
