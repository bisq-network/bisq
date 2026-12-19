# Signed notices

## Scope

A notice is a message with which the maintainers tell users about a risk and propose how their node
avoids it. This specification defines the types of notices, who signs them, which notices a node
accepts and holds, and how a notice is published.

## Rules

### Types

1. There are three types of notices. Each one names only things to avoid:

   | Type | Content |
   | --- | --- |
   | Software | The version below which trading stops, the version below which the DAO stops, and whether the DAO, BSQ swaps, the API and the auto-confirmation of XMR trades stop |
   | Trade | Traders, by the address of their node, and payment accounts, by the hash of their data, which are banned from trading |
   | Node | Mediators, refund agents, seed nodes, Bitcoin nodes and price relay nodes to avoid |

   A notice cannot add a node, set a fee, name a receiver of a payment or turn off a check. It
   contains no text of the signers: the node describes each type with its own text.
2. Every notice contains the date on which it was created for signing and the Bitcoin network for
   which it was signed.
3. A notice of a type replaces the previous notice of that type entirely. A trade or node notice
   therefore lists every entry which was added after the ban list of the latest release, not only
   the newest one. An entry which a newer notice lacks no longer applies by notice.

### Signers

4. The release contains a separate list of public keys for each type of notice. A list can contain
   several keys, and a key can be in several lists. For now, each of the three lists contains the PGP
   keys with which the releases are signed. The maintainers can add or replace the keys of one type
   without a change for the others.

   These lists count on every network, so that the signers can practise on a test network.
5. On the other networks, the developer key can sign every type of notice if the node runs with
   `--useDevPrivilegeKeys`. Mainnet never accepts the developer key, also not with this option.
6. A notice is valid if one key of the list for its type has signed it. The type is read from the
   signed bytes. The list of the release alone decides: a node does not consider the expiry date or
   a revocation of a PGP key, and a subkey counts only if the list names it.

### Admission

7. A node accepts a notice from the P2P network only if all of the following hold:
   - it is valid by rule 6,
   - it is signed for the Bitcoin network of the node,
   - its date is not more than 2 hours ahead of the clock of the node and not older than 180 days,
   - its values are well-formed: versions have the format `major.minor.patch`; traders, mediators,
     refund agents, seed nodes and Bitcoin nodes are addresses in the form `host:port` in
     lowercase; price relay nodes are written without protocol, slashes and `.onion`, as the node
     compares them; a payment account is named by the ID of its payment method, which consists of 1
     to 100 of the characters A to Z, 0 to 9 and underscore, by the method which returns one of its
     fields and by the hash of the data of that field, in lowercase, as the node keeps the answers
     by the text of an entry, and never by the data; and no list has more than 2000 entries,
   - it is newer than the notice of the same type which the node holds. Of two notices with the same
     date, the one whose bytes are last in unsigned order is the newer one.
8. The node holds the newest notice of each type until a newer one replaces it, also after a restart.
   Neither the removal of a notice from the P2P network nor its expiry there ends it. The signers
   lift a notice with a newer notice of the same type without entries. Of the notices which the node
   holds in its P2P data at the start, or receives in one response to a request for data, it takes
   only the newest valid notice of each type, so that the decisions about entries do not see a
   notice which is replaced at once. It does not matter which of the signers has signed a notice.
9. At the start, the node checks the persisted notices again except for their age. It drops a notice
   if the release no longer lists a key for its type which has signed it.
10. A later version can add fields to a notice. An earlier version verifies and relays such a
    notice and uses the fields which it knows. It ignores a notice of a type which it does not know.
    A later version never removes a field of a notice. A field which it no longer uses stays
    declared. A later version also cannot raise the limit of entries of a list or widen the formats
    of rule 7, as an earlier version refuses a notice with one value outside them. It cannot raise
    the limits of the size of a notice and of its signature either: an earlier version cannot read a
    message which carries a larger one, also not a response to its request for data.

### Publication

11. Any node can publish a notice, as only the signature counts. It refuses a notice which other
    nodes would not accept by rule 7. When it publishes a notice, it removes its own older notices of
    the same type from the P2P network.
12. A notice leaves the P2P network 180 days after it was published. Nodes which start after that do
    not receive it. Before a notice is 180 days old, the signers sign its content again with a new
    date and publish it. This also holds for a notice without entries which has lifted another one,
    as a node which has not received it keeps the lifted notice (rule 8).
13. The signers keep an entry in the trade and node notices until the release whose ban list
    contains it is required for trading.

## Signed format, version 1

The signer signs the text `bisq-notice-v1:` followed by the lowercase hexadecimal SHA-256 hash of the
notice bytes:

- A PGP key signs the text as a binary document in a detached signature, as `gpg --detach-sign` does.
  The notice carries this one signature packet without armor. The signature must use SHA-256, SHA-384
  or SHA-512.
- A Bitcoin key signs the text as a Bitcoin signed message. The notice carries the 65 bytes of the
  signature.

The signed notice does not name its key. A node finds it by verifying the signature with the keys of
the list for the type. The notice is transferred, persisted and verified as the signed bytes, and no
node encodes it again. A notice has at most 150 KB and its signature at most 10,000 bytes.

## Reasons

- Rule 1: the users decide whether their node follows a notice, so a notice contains only what a user
  can judge and what protects them. Values which both traders need to be the same, such as fees and
  fee receivers, come from the DAO or from the release. Without text of the signers, a notice cannot
  carry instructions which a user cannot check.
- Rule 3: a node which missed a notice while it was offline still gets every entry from the newest
  one.
- Rules 4 and 6: the powers of the network filter were in one key. With separate lists, other people
  can take care of each type, and a lost or stolen key affects only the types whose lists contain
  it. One signature keeps the response fast, and several keys per type keep it possible while a
  signer is away.
- Rule 4, key in several lists: the type is in the signed bytes (rule 6), so a signature counts only
  for the type for which it was made.
- Rule 4, PGP keys: users trust these keys already when they install a release, and their owners keep
  the private keys outside of Bisq.
- Rule 5: the private developer key is in the source code.
- Rule 6, expiry: a node knows only the expiry date from the time of its release, and it has no way
  to learn about a revocation. A key which must no longer sign leaves the list with a release.
- Rule 7, addresses: they are compared as text. An entry with another spelling would have no effect,
  and the signers would not notice it.
- Rule 7, payment method: the ID of every payment method has this form, and it is compared as text,
  so an ID in another form would match no account.
- Rule 7, date: the 2 hours allow for a difference between the clocks. 180 days are the lifetime of a
  notice in the P2P network.
- Rule 8: a peer can remove an entry from the data of a node or withhold it. If that ended a notice,
  a peer could end the protection. A user who was away for longer than the lifetime is still protected.
- Rule 9: signers leave with a release. The age is not checked because of rule 8.
- Rule 10: otherwise a new field would make a whole notice unreadable for the versions which need it
  most. The known fields are still protective, as every field only names something to avoid.
- Rule 13: an earlier version does not have the ban list of the later release. Once the later release
  is required for trading, the earlier version no longer trades.
- The signed bytes are kept as they are, so that a later version can add fields without a change of
  the signed format, and an earlier version can still verify and relay the notice. A later version
  adds fields to the notice, not to the signed notice or to the storage entry around it, as an earlier
  version would drop such a field and could no longer relay the entry. A version which no longer
  declared a field would take it for a field of a later version.

## Compatibility

Notices are a new type of entry in the P2P network. Nodes send them only to nodes which announce the
capability for it (`SIGNED_NOTICE`), so earlier versions do not receive them. The network filter is
still published for these versions.

## Known gaps

- As long as the lists contain the same keys, a lost or stolen key affects every type of notice. It
  stays valid until a release removes it from all three lists.
- Nodes store and relay a notice which they do not accept, as they do with alerts and filters. The
  P2P network limits the size of an entry. Like alerts and filters, the entries of notices have the
  priority HIGH, which the size limit of a response to a request for data does not count, see the
  known gaps of
  [`../network/get-data-response-size-limit.md`](../network/get-data-response-size-limit.md).
- A peer that is the only source of a node can withhold a notice. The node then keeps the older one.
- A node does not tell its user that a notice contains fields which it does not know.
- The entry of a notice in the P2P network carries the public key of the node which published it, as
  the entries of alerts and of the network filter do. The offers of that node carry the same key. A
  signer who publishes with the node they trade with therefore shows which offers are theirs.
