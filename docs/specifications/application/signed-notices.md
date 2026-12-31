# Signed notices

## Scope

A notice is a message with which the maintainers tell users about a risk and propose how their node
avoids it. This specification defines the types of notices, who signs them, which notices a node
accepts and holds, and how a notice is published.

The application, its log and the command line client call a notice a Security Advisory. The
application and the client call the ban list of the release
([`notice-decisions.md`](notice-decisions.md), rule 8) the exclusion list. The specifications, the
option `--onNotice`, the commands of the client and the signed text keep the word notice.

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

4. The release contains a separate list of PGP public keys for each type of notice. Only PGP keys
   sign notices, and only RSA and Ed25519 keys of version 4, as GnuPG creates them. A list names
   the key which signs: a primary key or a subkey which its owner has made for signing, or which
   states no use. A list can contain several keys, and a key can be in several lists. For now, each
   of the three lists contains the PGP keys with which the releases are signed. The maintainers can
   add or replace the keys of one type without a change for the others.

   These lists count on every network, so that the signers can practise on a test network.
5. On the networks without real bitcoin, which are testnet and regtest, also those of the DAO, a
   PGP key for developers can sign every type of notice if the node runs with
   `--useDevPrivilegeKeys=true`. Its secret key is published with the source code. Mainnet and the
   DAO beta network, which use real bitcoin, never accept this key, also not with this option.
6. A notice is valid if one key of the list for its type has signed it. The type is read from the
   signed bytes. The list of the release alone decides: a node does not consider the expiry date or
   a revocation of a PGP key, and a subkey counts only if the list names it.

### Admission

7. A node accepts a notice from the P2P network only if all of the following hold:
   - its bytes are exactly the encoding of its values in a schema version which the node knows
     (rule 10),
   - it is valid by rule 6, and its signature has the only encoding which counts (see the signed
     format),
   - it is signed for the Bitcoin network of the node,
   - its date is not more than 2 hours ahead of the clock of the node and not older than 180 days,
   - its values are well-formed (schema version 1 limits): versions have the format
     `major.minor.patch` with 1 to 3 ASCII digits per component; traders, mediators, refund agents,
     seed nodes and Bitcoin nodes are addresses in the form `host:port` in lowercase where `host`
     consists of 1 to 100 of `[a-z0-9.-]` and `port` is an integer from 1 to 65535 without leading
     zeros; price relay nodes consist of 1 to 100 of `[a-z0-9.:-]` written without protocol,
     slashes and `.onion`, as the node compares them; a payment account is named by the ID of its
     payment method, which consists of 1 to 100 of the characters A to Z, 0 to 9 and underscore, by
     the getter method matching `get[A-Z][A-Za-z0-9]{0,60}` which returns one of its fields, and by
     the hash of the data of that field, in lowercase, as the node keeps the answers by the text of
     an entry, and never by the data; and no list has more than 2000 entries,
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
10. Every notice names its schema version, which defines its fields and their encoding (see the
    signed format). The only schema version is 1. A later version which adds a field, also a type
    of notice, adds a schema version. It keeps accepting the notices of the earlier schema versions
    and never changes one of them. It creates each notice in the earliest schema version which holds
    all of its values within the formats and limits of rule 7 of that schema version. An earlier
    version refuses a notice of a schema version which it does not know, but stores and relays it
    unchanged. A later schema version can define other formats and limits of rule 7 for its own
    notices. No version can raise the limits of the size of a notice and of its signature: an earlier
    version cannot read a message which carries a larger one, also not a response to its request for
    data.

### Publication

11. Any node can publish a notice, as only the signature counts. It refuses a notice which other
    nodes would not accept by rule 7. When it publishes a notice, it removes its own older notices of
    the same type from the P2P network, except for those of an earlier schema version than the new
    one.
12. A notice leaves the P2P network 180 days after it was published. Nodes which start after that do
    not receive it. Before a notice is 180 days old, the signers sign its content again with a new
    date and publish it. This also holds for a notice without entries which has lifted another one,
    as a node which has not received it keeps the lifted notice (rule 8).
13. The signers keep an entry in the trade and node notices until the release whose ban list
    contains it is required for trading.
14. A new notice has a later date than the notice of its type which the node of its signer holds,
    also if the clock of the signer of that notice was ahead.
15. A signer creates a notice in a window of the desktop application. The window starts with the
    entries of the current notice of the chosen type. Before the signer signs, it names every entry
    which other nodes would refuse, and every payment account whose payment method or method name
    the version does not know or whose field does not identify an account. It says when the notice
    has too many entries, and it shows which entries the new notice adds and removes. It does not
    publish a notice which other nodes would refuse, nor such a payment account if the signer adds
    it. It publishes a payment account only as the hash of its data. The signer chooses one of the
    keys for the type. The window shows the command which signs the notice with that key, and the
    signer enters the resulting signature. The window names the key which has created the signature,
    and it publishes the notice only if the list for the type contains that key and if the signature
    is for exactly this notice. It never asks for a private key.

    The signing window fits within the minimum desktop window and scrolls for longer forms.
    Key labels show the last eight characters of the fingerprint in two groups of four. Each copy
    button copies the full fingerprint of the key beside it. The signing command uses the full
    fingerprint of the selected key, even when a different key signed the current notice.
16. The node of the signer refuses to publish a notice if the current notice of its type has
    changed since the signer started from it. The window then shows the changes against the new
    current notice. The window asks the signer to confirm if the node holds no notice of the type, or
    if it has not applied the data which other nodes send it at its start.
    The node also refuses to publish while none of its peers knows notices at that moment, as it
    sends a notice once and only to such peers. It does not learn whether a peer has received the
    notice. If the publication fails for this or another reason, for example because the node is not
    connected yet, the signer can repeat it without a new signature.
17. A notice with a field of a later schema version does not reach the earlier versions (rule 10).
    Before the signers use such a field, they usually require the release which adds it for trading
    and for the DAO, with a software notice which the earlier versions can read. If the earlier
    versions need a notice of the same type next to the one with the field, the signers publish it
    with a version which does not know the field. It needs an earlier date than the one with the
    field, and they publish it only after that one has spread. A node which can read both then keeps
    the one with the field (rule 7).

## Signed format

The signer signs the text `bisq-notice-v`, followed by the schema version of the notice, a colon
and the lowercase hexadecimal SHA-256 hash of the canonical encoding of the notice in that schema
version. For schema version 1 the text starts with `bisq-notice-v1:`.

The canonical encoding of schema version 1 is the protobuf encoding of the message
`SecurityAdvisory` by the rules of
[the canonical encoding](../../canonical-encoding/protobuf-compatible-deterministic-preimage.md):
the declared fields in the order of their numbers, without a scalar field which has its default
value or an empty text, with the content also when it is empty, and with every entry of a list in its
order. The notice is transferred and persisted as these bytes. A node reads the values from the
bytes, encodes them again and verifies the signature over the result. It accepts the notice only if
the result is the bytes which it has received.

The PGP key signs the text as a binary document in a detached signature, as `gpg --detach-sign` does.
The signature must use SHA-256, SHA-384 or SHA-512. The notice carries this one signature packet
without armor and in only one encoding, the one which GnuPG writes:

- The header has the old packet format and the shortest length, and the packet has version 4.
- The ID of the key is the only subpacket which the signature does not cover.
- The two bytes before the numbers of the signature are the first two bytes of the signed hash.
- The numbers have no leading zeros and their exact count of bits, and nothing follows them. The
  number of an RSA signature is smaller than the modulus of the key. The two numbers of an Ed25519
  signature have at most 256 bits each, and the second one is in the range which RFC 8032 requires.

A node reads the signature, writes it again in this encoding and accepts the notice only if the
result is the bytes which it has received. The PGP program of a signer can use another encoding. The
window of the signer writes the signature in this one.

The signed notice has no field for its key. A node finds it by verifying the signature with the keys
of the list for the type. A notice has at most 150 KiB and its signature at most 10,000 bytes.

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
  the private keys outside of Bisq. With PGP keys only, Bisq never gets a private key, and nodes
  verify one kind of signature.
- Rule 4, kinds of keys: with some other kinds, such as ECDSA, anyone can make a second valid
  signature from the signature of the key.
- Rule 4, key which signs: GnuPG does not sign a document with a key which is not made for
  signing, such as a primary key which only certifies its subkeys. With such a key in a list its
  owner could sign no notice of the type before the next release. The application refuses the
  list, so the tests of a release find it.
- Rule 5: anyone can sign with the developer key, as its secret key is in the source code, so no
  network with real bitcoin accepts it.
- Rule 6, expiry: a node knows only the expiry date from the time of its release, and it has no way
  to learn about a revocation. A key which must no longer sign leaves the list with a release.
- Rule 7, addresses: they are compared as text. An entry with another spelling would have no effect,
  and the signers would not notice it.
- Rule 7, payment method: the ID of every payment method has this form, and it is compared as text,
  so an ID in another form would match no account. The window of the signers writes an account as
  one line with a separator between the ID, the method and the data, so it could not write an ID
  which contains the separator or a line break.
- Rule 7, date: the 2 hours allow for a difference between the clocks. 180 days are the lifetime of a
  notice in the P2P network.
- Rule 8: a peer can remove an entry from the data of a node or withhold it. If that ended a notice,
  a peer could end the protection. A user who was away for longer than the lifetime is still protected.
- Rule 9: signers leave with a release. The age is not checked because of rule 8.
- Rules 7 and 10, encoding: the signature covers exactly the values which the node uses, so other
  bytes with the same values would carry a valid signature as well. Protobuf reads other bytes as
  the same values, for example with the fields in another order, with a field twice or with a field
  which the node does not know. A node which accepted them would hold values which neither it nor
  the window of a signer shows, and one notice would have several IDs. The node therefore accepts
  only the canonical encoding.
- Rule 10, schema version: an earlier version cannot check the fields which a later schema version
  adds, and it would drop them when it encodes the notice again. A notice of a later schema version
  therefore ends nothing on an earlier version, which keeps the notice that it holds. A later version
  needs the schema version to read the notices of the earlier ones. Most notices of a later release
  use nothing which its schema version adds, and a software notice must reach the versions which it
  stops. A notice is therefore created in the earliest schema version which holds it. The newest
  notice replaces the held one whatever its schema version, so that the signers of every version
  can lift a notice, also one which was signed with a stolen key: a notice without entries needs no
  later schema version.
- Rule 11: the nodes of an earlier version cannot read a notice of a later schema version. If such a
  node starts without a notice, it still needs the one of the earlier schema version, for example
  the one which requires a later release.
- Rule 13: an earlier version does not have the ban list of the later release. Once the later release
  is required for trading, the earlier version no longer trades.
- Rule 14: nodes ignore a notice which is not newer than the one they hold (rule 7).
- Rule 15: a notice replaces the previous one entirely (rule 3), so an entry which the signer leaves
  out ends a protection. One entry which nodes refuse makes them refuse the whole notice. An account
  with an unknown payment method or method name matches no account, and one which its field does not
  identify is no entry ([`notice-decisions.md`](notice-decisions.md), rule 1). Nodes still accept
  both, as a later version can know the payment method or the field. A signer of an earlier version
  can therefore keep such an account of the current notice, while an added one is more likely a
  typing error.
- Signed format, key: a node must verify the signature with the listed keys anyway. A key which the
  notice named would only be another value which can be wrong.
- Signed format, encoding of the signature: OpenPGP allows several encodings of one signature, and
  anyone can write a signature in another one. If a node accepted them, it could hold a copy of a
  notice with other bytes than its signer has published. With one encoding and the kinds of keys of
  rule 4, only the signer can create another signature of a notice.
- Rule 16: a notice which another signer published meanwhile would otherwise end without the signer
  seeing it. A node which holds no notice of the type may have missed one, for example if no seed
  node answered. A node which has not applied the data of its start holds only the notices of its
  earlier runs, and another notice can have replaced one of them since.
- Rule 17: an earlier version which neither trades nor uses the DAO is not at risk there if it
  misses a notice. A node which can read both notices follows the newest one. With a later date, the
  notice for the earlier versions would therefore end the entries which only the one with the field
  contains. If it arrives first, it ends those of the former notice with the field until the new one
  arrives. In both cases the node drops the answers about these entries and asks again once they
  return ([`notice-decisions.md`](notice-decisions.md), rule 4). A node which knows the field
  refuses to publish a notice which is older than the one it holds (rule 11), while a node which
  does not know the field has not taken that one.
- Signed format, bytes: the notice travels as its bytes, so that an earlier version can store and
  relay a notice of a later schema version unchanged. The key of the entry in the P2P network covers
  these bytes, so a copy with other bytes is another entry and cannot take the place of the
  original. A later version adds fields to the notice, not to the signed notice or to the storage
  entry around it, as an earlier version would drop such a field and could no longer relay the entry.
  A field which a later schema version no longer uses stays declared, as the earlier schema versions
  still use its number.

## Compatibility

Notices are a new type of entry in the P2P network. Nodes send them only to nodes which announce the
capability for it (`SIGNED_SECURITY_ADVISORY`), so earlier versions do not receive them. The network
filter is still published for these versions. A node which starts gets the stored notices from the
seed nodes, and a seed node of an earlier version has none, so the seed nodes need a version with
notices before the first notice is published. The node of the signer needs at least one peer with
such a version when it publishes (rule 16).

## Known gaps

- As long as the lists contain the same keys, a lost or stolen key affects every type of notice. It
  stays valid until a release removes it from all three lists.
- The text which a PGP key signs contains only the hash of the notice. The signer relies on the
  window for which entries the hash stands.
- A node notice can name every node of a kind, as the network filter can. The window lists the
  addresses, but it does not say that no other node of the kind is left. Without a Bitcoin node of
  the release, the wallet connects to the public Bitcoin network from the next start on. Without a
  seed node of the release, the node requests no data when it starts, from the next start on. The
  user ends this by withdrawing the answer and restarting. A limit belongs to the selection of the
  nodes, where it counts for every source of a ban. The maintainers have not decided about one.
- Nodes store and relay a notice which they do not accept, as they do with alerts and filters. The
  P2P network limits the size of an entry. Like alerts and filters, the entries of notices have the
  priority HIGH, which the size limit of a response to a request for data does not count, see the
  known gaps of
  [`../network/get-data-response-size-limit.md`](../network/get-data-response-size-limit.md).
- A node refuses a notice whose date is more than 2 hours ahead of its clock (rule 7) and does not
  check it again when that time has come. It accepts the notice at its next start after that, or a
  newer one. A signer whose clock is ahead therefore reaches the nodes late. Until that date is at
  most 2 hours ahead, the node of that signer can publish no notice of that type which others
  accept (rule 14). A notice which another signer publishes meanwhile has the earlier date, so each
  node replaces it with the refused notice at its next start after that. The guide for signers asks
  to check the notice on a second node and says what to do then.
- A node keeps the notice which it holds until it receives a newer one (rule 8). A node which was
  offline while the notice which lifted it was in the P2P network keeps the lifted notice, and its
  accepted entries apply. The signers therefore keep also a notice without entries published (rule
  12). An age limit for a held notice would end this, but also the protection of rule 8. The
  maintainers have not decided about one.
- After rule 9 has dropped a stored notice, the node accepts the newest notice of the remaining
  signers which it receives. That can be an older one which is still in the P2P network, or which
  any node publishes again while it is not older than 180 days (rule 11). Before a release removes a
  key, the signers therefore publish every current notice of that key again with another key, see
  the guide for signers.
- A peer that is the only source of a node can withhold a notice. The node then keeps the older one.
- An earlier version cannot check a field of a later schema version, so its nodes miss the notices
  with such a field and keep the last notice of the type which they can read (rule 8). The software
  notice which requires the later release (rule 17) does not stop every such node. One whose user
  has rejected the stops still trades and uses the DAO, as does one which started after that notice
  had left the P2P network (rule 12). Until a user has answered, the trades pause, but the DAO goes
  on. A node which no longer trades still connects to a Bitcoin node which only a missed notice
  names.
- Of two notices of a type which it can read, a node follows the one with the later date, also if
  only the other one has a field of a later schema version. A signer who gives the notice for the
  earlier versions the later date by mistake therefore ends the entries which only the one with the
  field contains (rule 17), and the window does not warn about it. The guide for signers asks to
  check this afterwards. The maintainers have not decided whether the nodes of the release which
  adds the first such field keep a notice of a later schema version whatever the dates are. This
  would also change rule 10, as a notice which lifts such a field has the earlier schema version.
- A node does not tell its user that it has received a notice of a schema version which it does not
  know.
- The entry of a notice in the P2P network carries the public key of the node which published it, as
  the entries of alerts and of the network filter do. The offers of that node carry the same key. A
  signer who publishes with the node they trade with therefore shows which offers are theirs. The
  guide for signers asks for a separate data directory
  ([`../../filter-and-deny-list.md`](../../filter-and-deny-list.md)).
- The node of a signer which has not received the newest notice of a type, or whose version does
  not know its schema version, starts from an older one. Rule 16 cannot detect this, as the node
  does not hold the newer notice. It only asks the signer to confirm while the node has not applied
  the data of its start. The window shows the date of the current notice. The guide for signers
  asks to sign with the latest release, and says how to publish a notice for the earlier versions
  with an earlier one (rule 17). The maintainers have not decided whether the window warns about a
  notice of a later schema version.
