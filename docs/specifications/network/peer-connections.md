# Peer connections

## Inbound onion address proof

When a node dials a Tor peer, it signs its first message that states its own sender address. It
places the proof in field 64 of the outer network envelope, outside the message union. The receiver
checks the proof before recording the sender address or dispatching the message. It records whether
the first claim carried a fresh, valid signature. The signature establishes possession of the onion
key. The network path used by the dialer remains unknown. A different address, a misplaced or
repeated proof, or a malformed or incorrectly signed proof closes the socket. Subsequent messages on
that socket need no proof. An ordinary reply on the dialed connection already comes from the service
the dialer reached. Closing an inbound socket for a sender verification failure leaves peer records
for its claimed address unchanged.

A message that does not state an address can arrive first. In particular the preliminary data
request remains anonymous. The proof is private to the transport endpoints and is removed before the
receiver passes the message to application handlers or storage. An older decoder can read the
ordinary message and skip the proof field.

The dialer signs the UTF-8 bytes of these six fields, in order, separated by a single ASCII vertical
bar, without whitespace or a trailing separator.

1. The literal `bisq1-onion-address-proof-v1`.
2. The P2P message version for this Bitcoin network, in decimal.
3. The sender's full address, including its decimal port.
4. The receiver's full address, including its decimal port.
5. The time in Unix epoch milliseconds, in decimal.
6. A fresh random 16-byte nonce in standard padded Base64.

The dialer signs with the key of its onion service as the node keeps it
([`onion-service-identity.md`](onion-service-identity.md)): the 64-byte expanded Ed25519 secret key,
whose first half is the secret scalar and whose second half is the nonce prefix of RFC 8032. Signing
must not require the 32-byte seed. Nodes created by netlayer never had it, a node that generates a
key keeps only the expanded key, and the seed cannot be derived from it. Signing must not require a
new key either, because a new key changes the onion address. This rules out Ed25519 signers that
accept only a seed, such as the one Bisq 2 uses: Bisq 2 stores the seed of its onion key and derives
the expanded key for Tor. Ed25519 signatures are deterministic, so any signer that takes the expanded
key must produce the same signature bytes for the same key and message.

The proof carries the signed timestamp, raw nonce and 64-byte Ed25519 signature. The verifier
requires a canonical lowercase v3 onion sender address, a valid checksum and Ed25519 public key, and
a port in the range 1 through 65535. For a fresh proof the signed time must be within four hours of
receipt in either direction, including the endpoints. This gives peers the same clock tolerance as
deposit negotiation.

A receiver remembers the last 65,536 nonces from correctly signed proofs across all sockets,
including proofs outside the time window. It rejects duplicates while a nonce is retained. Admission
and eviction are atomic. When full, the cache replaces its oldest entry. A restart clears the cache.
The proof is a bearer credential for its named recipient. Protection against another party
presenting the same proof on first use, after eviction or after a receiver restart depends on Tor
delivering the proof confidentially to that recipient. Bisq 2 also binds the signer, recipient and
timestamp. Bisq 1 adds the network, protocol label and nonce because it carries the proof on an
application envelope.

Unsigned claims and correctly signed claims outside the clock tolerance can still carry ordinary
messages. The receiver records both as unverified. A later proof cannot upgrade that socket.
