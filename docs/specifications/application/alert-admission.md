# Alert admission

## Scope

This specification defines which alert messages a BISQ 1 node accepts from the P2P network, both
when an alert is received and when the alerts received during the bootstrap are processed at
startup, which signatures and which date a node adds when developers publish an alert, and which of
the accepted alerts a node shows and for how long.

## Rules

1. A node accepts an alert only if its alert signature verifies with the alert key the node trusts.
   The alert signature covers all fields of the alert except itself: the message, the version, both
   update flags, the message signature, the publisher's key and the extra data.
2. When developers publish an alert, the node signs the message with the alert key (the message
   signature) and then signs the alert as defined below (the alert signature). The alert signature
   is stored in the extra data of the alert under the key `alertSignature`.
3. An alert that announces a software update or a pre-release carries a version. A node accepts
   such an alert only if the version has the format `major.minor.patch` with decimal digits only,
   for example `1.10.10`. Otherwise the node ignores the alert. An alert without an update or
   pre-release announcement needs no version.
4. The window in which developers create an alert refuses an update or pre-release alert with such
   an invalid version.
5. When developers publish an alert, the node first puts its current time into the extra data of
   the alert under the key `alertDate`, as milliseconds since 1970-01-01 00:00 UTC in decimal
   digits, and then adds both signatures. So the alert signature covers this signed date.
6. The signed date consists of 1 to 19 ASCII digits `0` to `9` and has a value at most
   `9223372036854775807`. Leading zeros count toward the 19-digit limit. A node accepts the alert
   from 2 hours before the signed date through 90 days after it, including both endpoints, measured
   with the node's clock. The node ignores alerts with other dates.
7. Of the accepted alerts, a node shows the one with the newest signed date. Of several alerts with
   the same signed date, it shows the one whose signed statement (see the signed format below) is
   last in unsigned byte order. A newly accepted alert replaces the shown alert only if it comes
   later in this order. The creation date of the storage entry and the order in which alerts arrive
   do not decide which alert is shown.
8. A node shows an alert only within its signed lifetime. When the signed lifetime of the shown
   alert ends, or the shown alert is removed from the P2P network, the node shows the accepted alert
   with the newest signed date whose signed lifetime has not ended, or no alert. When several
   alerts leave the store together, the node chooses among the alerts left after the removal.
9. Developers cannot withdraw an alert for good before the end of its signed lifetime. A newer alert
   takes precedence over it while a node holds the newer alert and its signed lifetime has not
   ended; if the newer alert is removed, the older one is shown again by rule 8. When an alert is
   removed from the P2P network, nodes which receive the removal stop showing it, but a peer can add
   the signed alert again, and a node then shows it again if it is still the newest accepted alert
   within its signed lifetime.

## Signed format, version 1

The alert signature is a Bitcoin signed message, made with the alert key, over the lowercase
hexadecimal encoding of the following canonical statement:

| Field | Type | Value |
| --- | --- | --- |
| 1 | String | `bisq-alert-v1` |
| 2 | String | Message |
| 3 | String | Version |
| 4 | Boolean | Update flag |
| 5 | Boolean | Pre-release flag |
| 6 | String | Message signature |
| 7 | Bytes | Publisher's public key, as in the alert |
| 8 | Map of strings to strings | Extra data without the `alertSignature` entry |

Fields use canonical protobuf-style tags in ascending field order: booleans use varints, strings use
UTF-8, and strings, bytes and map entries are length-delimited. Fields of the statement with an
empty string, a false boolean, empty bytes or an empty map are omitted. Each map entry always
contains the key at field 1 and the value at field 2, also if the value is empty, and the entries
are sorted by key in Java `String` order (UTF-16 code units). Fixed vectors are kept in the test
resources (`alert-signature-v1-all-fields.txt`, `alert-signature-v1-empty-fields.txt`). Changing
the signed bytes requires a new domain, not a redefinition of version 1. The signed date of rule 5
is an entry of field 8, so it does not change the format.

## Reasons

- Rule 1: every field of an alert decides what a node shows, for example whether the alert
  announces an update and of which version. All of them come from the holder of the alert key.
  The publisher's key is covered, so only the publishing node can sign an entry for the alert, which
  is needed to publish or remove it in the P2P network.
- Rule 2: the message signature is still added, so that nodes which do not check the alert
  signature accept the alert. The domain in field 1 separates the alert signature from the message
  signature, which is made with the same key. The alert signature is kept in the extra data, so the
  message format does not change.
- Rule 3: a node compares the version of an update alert with its own version when it shows the
  alert, also at startup. A version in another format cannot be compared. Checking the
  format when the alert is accepted keeps such an alert away from the comparison, so the node never
  has to handle it later.
- Rule 4: the format is also checked where an alert is created, so that no node receives an alert
  with an invalid version.
- Rules 5 and 7: which alert is the newest also decides what a node shows, so it must come from the
  holder of the alert key as well. The creation date of a storage entry is not signed: the peer that
  delivers the entry sets it, and the receiving node only lowers a date in the future to its own
  time. When nodes chose the alert by this date, a peer that had recorded an alert could send it
  again with a new date after the developers had replaced or removed it, and nodes showed it instead
  of the newest alert. Filters are ordered by their signed creation date for the same reason. The
  alert signature already covers the extra data, so the date needs neither a new domain nor a
  protobuf change. Only the holder of the alert key can sign two alerts with the same date; their
  signed statements order them in the same way on every node.
- Rule 6: the 2 hours allow for a difference between the clock of the publishing node and the
  clock of the receiving node, as for filters. Without a bound, an alert dated far ahead by a wrong
  clock would stay the newest alert and hide every later one. The 90 days are the lifetime of an
  alert in the P2P network, which the network counts from the creation date of the storage entry.
  Counted from the signed date, a peer cannot extend them by sending the alert again with a new
  entry date. The numeric limit is the largest millisecond timestamp representable as a signed
  64-bit integer.
- Rule 8: a peer can send an alert again shortly before the end of its signed lifetime with a new
  entry date. The P2P network then keeps it for another 90 days, so a check only when the alert
  arrives would let a running node show it for up to 90 more days. When the shown alert is removed,
  an older accepted alert can also have reached the end of its signed lifetime.
- Rule 9: the P2P network remembers the removal of an entry only as the sequence number of the
  removal, and drops this record 10 days after the removal; a node that never received the removal
  does not have it. The network must accept an add with the sequence number of an entry that it no
  longer holds, as nodes rebuild such data from their peers at every start. So it accepts a signed
  alert again that a peer recorded. A node does not derive a withdrawal from an alert leaving its
  P2P store either: the store also drops an alert when a copy with a back-dated entry date expires,
  which a peer can cause, so such a record would let a peer withdraw the newest alert. A newer alert
  takes precedence over an older one only while a node holds it (rules 7 and 8).

## Compatibility

No protobuf change. The alert signature and the signed date are sent and persisted in the existing
extra data of the alert, which every released version keeps when it relays or persists an alert.
Nodes of earlier versions accept alerts published with this version as before. Nodes with this
version ignore alerts without an alert signature, including alerts published with earlier versions,
and alerts without a valid signed date, which only builds of this version before rule 5 published.
Developers therefore publish alerts with this version or later, and publish an alert which is still
needed again.

The rules apply when a node shows alerts, not when it stores or relays them. Nodes still store and
relay an alert which fails them, so nodes of earlier versions still receive it. These nodes check
only the message signature: any peer can still show them the message of a published alert with
other fields, for example as an update alert, and an update alert with an invalid version still
fails their startup. They also ignore the signed date and still choose the alert by the creation
date of the storage entry, so a peer can still show them a replaced or expired alert again.

A developer alert persisted by an earlier version carries no alert signature. The alert sender can
still remove it from the same data directory, because the removal is signed with the publisher's
key. Removing all alerts reaches only this developer alert and the alerts which the node accepted,
so other alerts published with earlier versions are removed with an earlier version.

## Known gaps

- The rules do not decide when a node drops an alert from its P2P store. A peer that delivers the
  first copy of an alert to a node can back-date the entry, so that the store drops the alert soon
  after, as it counts the expiry from the creation date of the entry. The node then shows an older
  accepted alert within its signed lifetime, or none, until it stores another copy, for example from
  the data of its next start. Signing the creation date of storage entries would close this for all
  data, but needs a change of the whole network (`storage-entry-replay-redate`).
- A removal from the P2P network does not withdraw an alert for good (rule 9). Developers have no
  signed way to end an alert before the end of its signed lifetime; a newer alert only takes
  precedence while nodes hold it. It would need a new kind of alert (`alert-signed-withdrawal`).
- The signed date comes from the clock of the publishing node. If this clock is more than 2 hours
  ahead, nodes ignore the alert when it arrives; if it is behind, the signed lifetime ends early.

## Not covered

How a node displays an accepted alert, for example as a popup or as the update link in the footer,
and when a user can hide it.
