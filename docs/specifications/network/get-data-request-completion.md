# Completion of a data request

## Scope

At startup, and again after standby or after it lost all connections, a node requests the data it
lacks from seed nodes, and from other peers if no seed node answers. This specification defines
which response completes such a pending request and what fails or ends it.

## Rules

1. A node sends a data request on an outbound connection to the requested node. The requested node
   answers on the same connection.
2. Only a response with the nonce of the request which arrives on an outbound connection to the
   requested address completes the request. The node applies the seed-node-only payloads only from
   such a response of a seed node (see [`initial-data-process-once.md`](initial-data-process-once.md)).
3. A response on another connection, for example an inbound connection whose peer claimed the
   requested address, and a response with another nonce are ignored and logged. They neither
   complete nor fail the request, which keeps waiting for the response of the requested node.
4. Only the timeout of the request or a failure to send it fails the request. The node then asks
   the next node.
5. When the outbound connection to the requested node closes, the request ends. The close of another
   connection with the requested address, such as an inbound connection whose peer claimed it, does
   not change the request.

## Rationale

The address of an inbound connection is the address which the peer states in its first message.
Nothing binds it to the peer, while an outbound connection has the address which the node dialed
before it reads anything. Before, a response on an inbound connection with the address of a
requested seed node failed the request, before its nonce was checked. Any peer which reached the
onion service of the node could claim the address of a seed node and so end a pending request to it:
the node marked the seed node as faulty, dropped the genuine response of the seed node, and asked
other nodes. Peers which are no seed nodes do not provide the witnesses older than one day, so an
account could show as new or as not signed until the next start. Ignoring such a response keeps the
seed-node-only payloads from other peers just as well. The close of any connection with the
requested address ended the request as well, without asking another node, so a peer could end a
pending request to any node by claiming its address on an inbound connection and closing it.

Bisq 2 binds a request to the connection which carries it: only a response with the ID of the
request on that connection completes it, a response with another ID is logged and ignored, and the
close of that connection ends the request. A
node of Bisq 1 does not know that connection when it sends the request, as the connection is created
asynchronously, so it takes the outbound connection to the requested address.

## Compatibility

No message changes. A node answers a data request on the connection of the request, so the
responses of honest nodes complete requests as before. A response of a peer which is no seed node
on an inbound connection, which no node sends, no longer completes a request either.

## Known gaps

When the outbound connection to the requested node closes before the response arrives, the request
ends without a failure, so the node does not ask the next node for it (unchanged). The node requests
data again after it lost all its connections or woke up from standby.
