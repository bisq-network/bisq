# Transport failures when sending a message

A direct send of an encrypted mailbox message succeeds after the local write completes. A rejected
dial, a closed connection or an interrupted write reports failure to the sender. When the sender
has network connections, it then submits the encrypted entry to mailbox storage. A completed
write does not acknowledge receipt or processing by the remote peer.

When a keep-alive send fails because the connection has stopped, the disconnect accounts for the
failure. It counts only once toward the peer's failure total.
