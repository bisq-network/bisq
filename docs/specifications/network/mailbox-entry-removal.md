# Removal of a mailbox entry by its receiver

## Scope

This specification covers how the receiver of a mailbox entry removes the entry from the network
once it got it, and what a node completes when it adds a protected storage entry before other parts
of the node can act on the entry.

## Rules

1. Once the mailbox service of the receiver is initialized and the node is bootstrapped, the
   receiver removes each mailbox entry for it from the network as soon as it decrypted the entry, also
   an entry that reaches it while it runs: as a broadcast of the add, or in a data response, for
   example after standby or after it lost all connections.
2. The removal is signed by the receiver and carries the sequence number that the receiver recorded
   for the entry plus one. It must be higher than the sequence number of the add.
3. A node completes the add of a protected storage entry before it notifies the listeners of its
   storage: it stores the entry, records its sequence number, requests the persistence, queues the
   broadcast of the add if it relays the add, and stores a persistable payload. A listener which
   changes the entry, as the receiver of a mailbox entry does with its removal, works on the recorded
   add: the removal gets a sequence number above the add, and its broadcast follows that of the add.
4. A node which holds the add accepts the removal, removes the entry and relays the removal. A node
   which holds neither ends with the entry removed in either order in which it processes the add and
   the removal: the removal replaces an add which came first, and after a removal which came first the
   recorded sequence number refuses the add with the lower one.

## Rationale

The listeners of the storage were notified after the entry was stored but before its sequence
number was recorded and the add was relayed. The receiver removes its entry inside that
notification, so its removal got the sequence number of the add. Every node which held the add
rejected the removal, as its sequence number did not increase, and did not relay it. These nodes
kept the entry, with the ciphertext, the onion address of the sender and the keys of both, in their
storage and in their data responses until its time to live ended, up to 15 days for trade messages.
The receiver then relayed the add of the entry which it had removed. It refused later copies of the
entry as removed, so it never sent a removal with a higher sequence number. Entries which the
receiver gets with the data at startup were not affected, as it handles them after their add was
completed.

Bisq 2 stores an add request with its sequence number and persists it before it notifies listeners.
Its mailbox removals carry the highest sequence number, so they always replace the add. A removal of
Bisq 1 carries the next sequence number, so the add must be recorded before a listener can remove
the entry.

## Compatibility

No message and no persisted data change. Nodes of earlier versions which hold the add accept the
removal of a receiver of this version. A receiver of an earlier version still sends a removal with
the sequence number of the add for an entry which it gets while it runs.

## Not covered

- The receiver relays the add of an entry which it removes right after, as before. The add is queued
  before the removal, so it costs one message but no stored entry.
- A node notifies the listeners of a removal before it broadcasts the removal. The listeners of a
  removal in this version do not add or remove storage entries.
