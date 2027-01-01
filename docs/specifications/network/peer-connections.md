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

## Activation and legacy peers

Before **January 7, 2027 at 00:00 UTC**, an unsigned first address claim or a correctly signed claim
outside the four-hour window can carry ordinary messages at low trust. From activation, either
claim closes an inbound Tor connection. A connection admitted with such a claim before activation
closes at the next incoming message. Anonymous bootstrap can run before the first claim. Localhost
transport has no onion key and can continue to serve unsigned peers.

A fresh verified proof and a verified encrypted direct message qualify an inbound socket for direct
message priority within its direction. A signed inbound claim can supply the label for an ordinary
peer's advisory DAO state hash and identify a configured seed address worth dialing for state hashes.
A seed hash, block response, inventory response or maker disconnect requires an outbound connection
to the address. A network inventory request and public bootstrap requests can still be served on the
socket that carried them.

The release must give traders time to upgrade before the cutoff. Coordinate the minimum trading
version of the signed filter, and of a software security advisory for versions which do not apply the filter,
with rollout. A legacy trader may finish writing an envelope before the recipient rejects the
unsigned claim, leaving the sender without a write failure to trigger mailbox fallback.

## Connection limits

A node keeps room for peers it dials. Incoming connections may use the remaining capacity.
During housekeeping, only the number of open outbound connections can lead to the closing of an
outbound connection, including a connection to a seed node. Housekeeping applies the following
limits.

| Connection eligible for closure | Count that must exceed its limit | Limit |
| --- | --- | --- |
| Ordinary inbound peer | All open connections | Configured maximum |
| Inbound direct-message peer | All open connections | Ordinary outbound peer threshold |
| Ordinary outbound peer | Open outbound connections | Ordinary outbound peer threshold |
| Inbound initial data exchange | All open connections | Initial data exchange threshold |
| Outbound initial data exchange | Open outbound connections | Initial data exchange threshold |
| Outbound direct-message peer | Open outbound connections | Absolute maximum |

The node checks the rows in order. Within a row it closes the least recently active connection.
For an initial data exchange, it uses the time of the last initial data message. It checks the
limits again after the close. This lets seed nodes finish serving bootstrap requests while the
number of connections is within the initial data exchange threshold.

## Peer records

Among connection events, only those of a dial or an outbound connection change the recorded failure
count of the peer at an address or remove the address from reported or persisted peers. An inbound
connection opening, closing, or violating a rule cannot do so for the address it claims. A ban
imposed by the node's local filter still applies to the address in either direction. Peers also
leave the reported and persisted peers by age (see [reported peer dates](reported-peer-dates.md))
and when the lists exceed their size limits.

## Peer exchange

A node dials reported peers, persisted peers and seed nodes until it meets two minimums:

- Outbound minimum: a fifth of the configured maximum, rounded up. This is 3 for the default maximum
  of 12 and 4 for the maximum of 20 of seed nodes, and at most half of any maximum of 2 or more. It
  counts distinct remote addresses on open, confirmed outbound connections. Multiple sockets to one
  address count once.
- Connection minimum: 70% of the configured maximum, rounded. It counts all open, confirmed
  connections in either direction.

Inbound connections can fill the connection minimum, but not the outbound minimum. A peer that opens
many inbound connections therefore cannot stop the node from dialing peers it chose, although the
node then stops dialing once it has the outbound minimum.

For a configured maximum of 2 or more, the outbound minimum must not exceed half of it. Each
outbound connection is an inbound connection of its peer, so on average a node has as many inbound
as outbound connections. Housekeeping closes ordinary inbound connections above the configured
maximum, so on average at most half of the maximum can be outbound. With a higher outbound minimum
the nodes could not all meet it: each close of an inbound connection would remove an outbound
connection of another node, which would dial again, without end. The rule concerns the average over
the network, so a node with a maximum of 1 keeps an outbound minimum of 1: a minimum of 0 would let
a single inbound connection end its dialing. Bisq 2 decides to dial by the same two conditions, and
its outbound minimums for these two maximums are also 3 and 4.

A peer remains eligible for a dial until an outbound connection to its address exists.

## Addressed sends

A message addressed to a peer uses an open outbound connection to that address or dials it. An
inbound connection arriving during the dial cannot replace the outbound socket. Responses to data,
block and peer exchange requests use the socket carrying the request. Addressed replies, including
acknowledgements and offer availability responses, use an outbound connection to the recipient or
dial its address.

Only an active outbound connection supplies directly observed destination capabilities. Only outbound
peers can contribute third-party reports to the peer lists. Any node can advertise signed addresses
from open inbound sockets as hints to dial. This lets a seed with only inbound connections to
ordinary nodes introduce them to one another. After excluding the recipient, seed nodes, the local
node, duplicate addresses and peers already advertised from outbound observations, the sender chooses
up to its configured connection limit of hints at random when the remaining set exceeds that limit.
Both peer-exchange requests and responses carry hints. An older recipient can use hints in a
request. An updated node uses the reports it receives on connections it dialed.
Such a hint carries no capabilities and does not enter the sender's local live-peer cache. When the
node has no direct capability observation, existing reported or persisted capabilities remain routing
hints. A reported capability can differ from the one the destination would advertise.
