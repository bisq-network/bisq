# Completion of a data request

## Scope

At startup, and again after standby or after it lost all connections, a node requests the data it
lacks from seed nodes, and from other peers if no seed node answers. This specification defines
which response completes such a pending request and what fails or ends it.

## Rules

1. A node sends a data request on an outbound connection to the requested node, the request
   connection. The requested node answers on the same connection. The node learns which connection
   carried the request when the send succeeded; a response or a close can arrive before that.
2. Only a response with the nonce of the request which arrives on an outbound connection to the
   requested address completes the request. The node applies the seed-node-only payloads only from
   such a response of a seed node (see [`initial-data-process-once.md`](initial-data-process-once.md)).
3. A response on a connection which is not outbound to the requested address, for example an inbound
   connection whose peer claimed that address, and a response with another nonce are ignored and logged. They neither
   complete nor fail the request, which keeps waiting for the response of the requested node.
4. Only the timeout of the request, a failure to send it, or a ban of the requested address (rule 7)
   fails the request. A send on a connection which is already closed is a failure to send it. The
   node then asks the next node.
5. When the request connection closes, the request ends. The close of another connection with the
   requested address does not change the request: an inbound connection whose peer claimed the
   address, or another outbound connection to the requested node, such as a stopped one which the
   node replaced by a new one, or one of two concurrent dials.
6. A close which arrives before the node knows the request connection does not end the request. If
   it was the request connection, the send fails by rule 4.
7. A ban of the requested address by the filter of the node is the exception to rules 5 and 6. A
   node closes a connection for a ban only when its own filter bans the address of the connection.
   The close of any connection with a banned address removes that address from the seed nodes and
   fails the pending request to it at once, also before the node knows the request connection, as a
   banned node does not answer. The node asks the next node once; the failed request neither
   completes with a later response nor fails again at its timeout or at the send success.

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

A node can hold more than one outbound connection to an address. The node drops a stopped
connection from its lookup and dials anew while the close of the stopped one is still queued, and
two concurrent sends to an address without a connection can each dial one. When the close of any
outbound connection to the requested address ended the request, such a close ended a request which
the requested node was still answering on another connection, and its response was lost.

Bisq 2 binds a request to the connection which carries it: only a response with the ID of the
request on that connection completes it, a response with another ID is logged and ignored, and the
close of that connection ends the request. A node of Bisq 1 creates the connection asynchronously
and learns it only when the send succeeded, which reaches it in a later task than the response can.
So the close is bound to the request connection, while a response is accepted on any outbound
connection to the requested address: every such connection reaches the requested node, so its
response with the nonce of the request is genuine.

Before, a ban ended the request without a failure, so the node asked no other node and the data
request could wait until the node lost all its connections. Failing it lets the node ask the next
node at once, in every order of the close and the success of the send.

A peer cannot fail or end a request by rule 7. It can claim an address, but it cannot ban one: the node
decides a ban by its own filter, and a close message of a peer which names a ban counts as a close
requested by the peer.

## Compatibility

No message changes. A node answers a data request on the connection of the request, so the
responses of honest nodes complete requests as before. A response of a peer which is no seed node
on an inbound connection, which no node sends, no longer completes a request either.

## Known gaps

When the request connection closes before the response arrives, the request ends without a failure,
so the node does not ask the next node for it (unchanged). The node requests data again after it
lost all its connections or woke up from standby.
