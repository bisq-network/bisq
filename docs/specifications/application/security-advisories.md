# Security Advisories

## Scope

A security advisory is a message with which the maintainers tell users about a risk and propose how
their node avoids it. This specification defines the types of security advisories, who signs them,
which security advisories a node accepts and holds, and how a security advisory is published.

The option `--onNotice`, the commands and options of the command line client (`getnotices`,
`answernotice`, `withdrawnoticeanswers`, `--notice-type`, `--notice-id`), and the signed text
(`bisq-notice-v`) keep the word `notice`. The application and the client call the ban list of the
release ([`security-advisory-decisions.md`](security-advisory-decisions.md), rule 8) the exclusion
list.

## Rules

### Types

1. There are three types of security advisories. Each one names only things to avoid:

   | Type | Content |
   | --- | --- |
   | Software | The version below which trading stops, the version below which the DAO stops, and whether trading, the DAO, BSQ swaps, the API and the auto-confirmation of XMR trades stop on all versions |
   | Trade | Traders, by the address of their node, and payment accounts, by the hash of their data, which are banned from trading |
   | Node | Mediators, refund agents, seed nodes, Bitcoin nodes and price relay nodes to avoid |

   A security advisory cannot add a node, set a fee, name a receiver of a payment or turn off a
   check. It contains no text of the signers: the node describes each type with its own text.
2. Every security advisory contains the date on which it was created for signing and the Bitcoin
   network for which it was signed.
3. A security advisory of a type replaces the previous security advisory of that type entirely. A
   trade or node security advisory therefore lists every entry which was added after the ban list of
   the latest release, not only the newest one. An entry which a newer security advisory lacks no
   longer applies by security advisory.

### Signers

4. The release contains a separate list of PGP public keys for each type of security advisory. Only
   PGP keys sign security advisories, and only RSA and Ed25519 keys of version 4, as GnuPG creates
   them. A list names the key which signs: a primary key or a subkey which its owner has made for
   signing, or which states no use. A list can contain several keys, and a key can be in several
   lists. For now, each of the three lists contains the PGP keys with which the releases are signed.
   The maintainers can add or replace the keys of one type without a change for the others.

   These lists count on every network, so that the signers can practise on a test network.
5. On the networks without real bitcoin, which are testnet and regtest, also those of the DAO, a
   PGP key for developers can sign every type of security advisory if the node runs with
   `--useDevPrivilegeKeys=true`. Its secret key is published with the source code. Mainnet and the
   DAO beta network, which use real bitcoin, never accept this key, also not with this option.
6. A security advisory is valid if one key of the list for its type has signed it. The type is read
   from the signed bytes. The list of the release alone decides: a node does not consider the expiry
   date or a revocation of a PGP key, and a subkey counts only if the list names it.

### Admission

7. A node accepts a security advisory from the P2P network only if all of the following hold:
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
   - it is newer than the security advisory of the same type which the node holds. Of two security
     advisories with the same date, the one whose bytes are last in unsigned order is the newer one.
8. The node holds the newest security advisory of each type until a newer one replaces it, also
   after a restart. Neither the removal of a security advisory from the P2P network nor its expiry
   there ends it. The signers lift a security advisory with a newer security advisory of the same
   type without entries. Of the security advisories which the node holds in its P2P data at the
   start, or receives in one response to a request for data, it takes only the newest valid security
   advisory of each type, so that the decisions about entries do not see a security advisory which
   is replaced at once. It does not matter which of the signers has signed a security advisory.
9. At the start, the node checks the persisted security advisories again except for their age. It
   drops a security advisory if the release no longer lists a key for its type which has signed it.
10. Every security advisory names its schema version, which defines its fields and their encoding
    (see the signed format). The only schema version is 1. A later version which adds a field, also
    a type of security advisory, adds a schema version. It keeps accepting the security advisories of
    the earlier schema versions and never changes one of them. It creates each security advisory in
    the earliest schema version which holds all of its values within the formats and limits of rule
    7 of that schema version. An earlier version refuses a security advisory of a schema version
    which it does not know, but stores and relays it unchanged. A later schema version can define
    other formats and limits of rule 7 for its own security advisories. No version can raise the
    limits of the size of a security advisory and of its signature: an earlier version cannot read a
    message which carries a larger one, also not a response to its request for data.

### Publication

11. Any node can publish a security advisory, as only the signature counts. It refuses a security
    advisory which other nodes would not accept by rule 7. When it publishes a security advisory, it
    removes its own older security advisories of the same type which the same key has signed from
    the P2P network, except for those of an earlier schema version than the new one. Its own
    security advisories are those which it has published with the same data directory: the P2P
    network lets only the node which has added an entry remove it, whichever key has signed the
    security advisory.
12. A security advisory leaves the P2P network 180 days after it was published. Nodes which start
    after that do not receive it. Before a security advisory is 180 days old, the signers sign its
    content again with a new date and publish it. This also holds for a security advisory without
    entries which has lifted another one, as a node which has not received it keeps the lifted
    security advisory (rule 8).
13. The signers keep an entry in the trade and node security advisories until the release whose ban
    list contains it is required for trading.
14. A new security advisory has a later date than the security advisory of its type which the node
    of its signer holds, also if the clock of the signer of that security advisory was ahead.
15. A signer creates a security advisory in a window of the desktop application. The window starts
    with the entries of the current security advisory of the chosen type. Before the signer signs,
    it names every entry which other nodes would refuse, and every payment account whose payment
    method or method name the version does not know or whose field does not identify an account. It
    says when the security advisory has too many entries, and it shows which entries the new
    security advisory adds and removes. It does not publish a security advisory which other nodes
    would refuse, nor such a payment account if the signer adds it. It publishes a payment account
    only as the hash of its data. The signer chooses one of the keys for the type. The window
    selects the key which the signer has chosen last, if the list for the type contains it. It shows
    the command which signs the security advisory with that key, and the signer enters the resulting
    signature. The window says whether the chosen key has signed the current security advisory. It
    names the key which has created the signature, and it publishes the security advisory only if the
    list for the type contains that key and if the signature is for exactly this security advisory.
    It never asks for a private key.

    The signing window fits within the minimum desktop window. It gets as high as its form needs, up
    to the height of the main window, and scrolls only for longer forms. It names a key by its whole
    fingerprint in groups of four characters. Where a sentence names the key which has signed, the
    fingerprint has a line of its own. Each copy button copies the
    fingerprint of the key beside it without the spaces. The signing command uses the fingerprint
    of the selected key, even when a different key signed the current security advisory. If a
    publication removes older security advisories (rule 11), the window says for how many the node
    has sent the removal.
16. The node of the signer refuses to publish a security advisory if the current security advisory
    of its type has changed since the signer started from it. The window then shows the changes
    against the new current security advisory. The window asks the signer to confirm if the node
    holds no security advisory of the type, or if it has not applied the data which other nodes send
    it at its start.
    The node also refuses to publish while none of its peers knows security advisories at that
    moment, as it sends a security advisory once and only to such peers. It does not learn whether a
    peer has received the security advisory. If the publication fails for this or another reason,
    for example because the node is not connected yet, the signer can repeat it without a new
    signature.
17. A security advisory with a field of a later schema version does not reach the earlier versions
    (rule 10). Before the signers use such a field, they usually require the release which adds it
    for trading and for the DAO, with a software security advisory which the earlier versions can
    read. If the earlier versions need a security advisory of the same type next to the one with the
    field, the signers publish it with a version which does not know the field. It needs an earlier
    date than the one with the field, and they publish it only after that one has spread. A node
    which can read both then keeps the one with the field (rule 7).
18. The publication of rule 11 leaves an older security advisory of the node in the P2P network if
    another key has signed it, if another node has published the newer one, or if the older one
    reaches the node only afterwards. For the chosen type, the window of rule 15 therefore lists the
    security advisories which the node has published itself, which its P2P data still contain and
    which are older than the security advisory that it holds. Each one has a line with its date and
    the key which has signed it. The window lists them only while the P2P data of the node also
    contain the held security advisory. As in rule 11, it leaves out those of an earlier schema
    version than the held one. It lists neither the held security advisory nor one of a type of
    which the node holds none. If it holds one and there is nothing to list, the window says so, and
    that a publication removes the older ones of the same key.

    The signer can remove the listed security advisories together. If a key other than that of the
    held security advisory has signed one of them, the window says that the versions which do not
    list the key of the held one still use it. The node refuses the removal if the held security
    advisory or the list has changed since the window has shown them, and the window then shows the
    new ones. A security advisory which the signer creates from then on starts from the held one
    that the window shows (rule 16). The node also refuses the removal while it is not connected and
    while none of its peers knows security advisories. Otherwise it drops the entries from its P2P
    data and sends the removal once to the peers which know security advisories. It does not learn
    whether a peer has received it. The removal of rule 11 works the same way. A security advisory
    which was published with another data directory can be removed only with that one.
19. If the chosen key has signed the current security advisory and that one has a field set, the window
    offers to remove it, whichever node has published it. This includes a stop below a version which
    the node of the signer has reached, as it still concerns other nodes. The signer then does not edit the entries:
    the window hides them, shows which entries end, and lets the signer sign and publish a security
    advisory of the type without entries. Rules 11 to 16 apply to it. Until it is published, the
    signer can go back to the entries as they were. The window also goes back if the current
    security advisory is no longer one which it offers to remove. If the current security advisory
    has no entries, the window says that none of the type applies, and when the last one was
    removed.

## Signed format

The signer signs the text `bisq-notice-v`, followed by the schema version of the security advisory,
a colon and the lowercase hexadecimal SHA-256 hash of the canonical encoding of the security
advisory in that schema version. For schema version 1 the text starts with `bisq-notice-v1:`.

The canonical encoding of schema version 1 is the protobuf encoding of the message
`SecurityAdvisory` by the rules of
[the canonical encoding](../../canonical-encoding/protobuf-compatible-deterministic-preimage.md):
the declared fields in the order of their numbers, without a scalar field which has its default
value or an empty text, with the content also when it is empty, and with every entry of a list in its
order. The security advisory is transferred and persisted as these bytes. A node reads the values
from the bytes, encodes them again and verifies the signature over the result. It accepts the
security advisory only if the result is the bytes which it has received.

The PGP key signs the text as a binary document in a detached signature, as `gpg --detach-sign` does.
The signature must use SHA-256, SHA-384 or SHA-512. The security advisory carries this one signature
packet without armor and in only one encoding, the one which GnuPG writes:

- The header has the old packet format and the shortest length, and the packet has version 4.
- The ID of the key is the only subpacket which the signature does not cover.
- The two bytes before the numbers of the signature are the first two bytes of the signed hash.
- The numbers have no leading zeros and their exact count of bits, and nothing follows them. The
  number of an RSA signature is smaller than the modulus of the key. The two numbers of an Ed25519
  signature have at most 256 bits each, and the second one is in the range which RFC 8032 requires.

A node reads the signature, writes it again in this encoding and accepts the security advisory only if
the result is the bytes which it has received. The PGP program of a signer can use another encoding.
The window of the signer writes the signature in this one.

The signed security advisory has no field for its key. A node finds it by verifying the signature
with the keys of the list for the type. A security advisory has at most 150 KiB and its signature at
most 10,000 bytes.

## Reasons

- Rule 1: the users decide whether their node follows a security advisory, so a security advisory
  contains only what a user can judge and what protects them. Values which both traders need to be
  the same, such as fees and fee receivers, come from the DAO or from the release. Without text of
  the signers, a security advisory cannot carry instructions which a user cannot check.
- Rule 1, trading on all versions: in an emergency there is no version yet which solves the problem.
  Without this stop the signers would have to require a version which does not exist, and the
  application would ask its users for an update which they cannot make.
- Rule 3: a node which missed a security advisory while it was offline still gets every entry from
  the newest one.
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
  owner could sign no security advisory of the type before the next release. The application refuses
  the list, so the tests of a release find it.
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
  security advisory in the P2P network.
- Rule 8: a peer can remove an entry from the data of a node or withhold it. If that ended a
  security advisory, a peer could end the protection. A user who was away for longer than the
  lifetime is still protected.
- Rule 9: signers leave with a release. The age is not checked because of rule 8.
- Rules 7 and 10, encoding: the signature covers exactly the values which the node uses, so other
  bytes with the same values would carry a valid signature as well. Protobuf reads other bytes as
  the same values, for example with the fields in another order, with a field twice or with a field
  which the node does not know. A node which accepted them would hold values which neither it nor
  the window of a signer shows, and one security advisory would have several IDs. The node therefore
  accepts only the canonical encoding.
- Rule 10, schema version: an earlier version cannot check the fields which a later schema version
  adds, and it would drop them when it encodes the security advisory again. A security advisory of a
  later schema version therefore ends nothing on an earlier version, which keeps the security
  advisory that it holds. A later version needs the schema version to read the security advisories
  of the earlier ones. Most security advisories of a later release use nothing which its schema
  version adds, and a software security advisory must reach the versions which it stops. A security
  advisory is therefore created in the earliest schema version which holds it. The newest security
  advisory replaces the held one whatever its schema version, so that the signers of every version
  can lift a security advisory, also one which was signed with a stolen key: a security advisory
  without entries needs no later schema version.
- Rule 11: the nodes of an earlier version cannot read a security advisory of a later schema
  version. If such a node starts without a security advisory, it still needs the one of the earlier
  schema version, for example the one which requires a later release.
- Rule 11, own security advisories: the entry in the P2P network belongs to the key of the node
  which has added it. The key which has signed the security advisory is no part of that, and its
  private key stays outside of Bisq (rule 4).
- Rule 11, same key: every release has its own lists of keys (rule 4). A version which does not
  list the key of the new security advisory refuses it and follows the newest one of a key which it
  lists. A version which accepts an older security advisory of the same key also accepts the new
  one. The node does not know the lists of the other releases, so its publication removes only
  the older ones of the same key. The signer can remove the others by rule 18.
- Rule 13: an earlier version does not have the ban list of the later release. Once the later release
  is required for trading, the earlier version no longer trades.
- Rule 14: nodes ignore a security advisory which is not newer than the one they hold (rule 7).
- Rule 15: a security advisory replaces the previous one entirely (rule 3), so an entry which the
  signer leaves out ends a protection. One entry which nodes refuse makes them refuse the whole
  security advisory. An account with an unknown payment method or method name matches no account,
  and one which its field does not identify is no entry
  ([`security-advisory-decisions.md`](security-advisory-decisions.md), rule 1). Nodes still accept
  both, as a later version can know the payment method or the field. A signer of an earlier version
  can therefore keep such an account of the current security advisory, while an added one is more
  likely a typing error.
- Rule 15, fingerprint: see rule 13 of
  [`security-advisory-decisions.md`](security-advisory-decisions.md).
- Signed format, key: a node must verify the signature with the listed keys anyway. A key which the
  security advisory named would only be another value which can be wrong.
- Signed format, encoding of the signature: OpenPGP allows several encodings of one signature, and
  anyone can write a signature in another one. If a node accepted them, it could hold a copy of a
  security advisory with other bytes than its signer has published. With one encoding and the kinds
  of keys of rule 4, only the signer can create another signature of a security advisory.
- Rule 16: a security advisory which another signer published meanwhile would otherwise end without
  the signer seeing it. A node which holds no security advisory of the type may have missed one, for
  example if no seed node answered. A node which has not applied the data of its start holds only
  the security advisories of its earlier runs, and another security advisory can have replaced one
  of them since.
- Rule 17: an earlier version which neither trades nor uses the DAO is not at risk there if it
  misses a security advisory. A node which can read both security advisories follows the newest one.
  With a later date, the security advisory for the earlier versions would therefore end the entries
  which only the one with the field contains. If it arrives first, it ends those of the former
  security advisory with the field until the new one arrives. In both cases the node drops the
  answers about these entries and asks again once they return
  ([`security-advisory-decisions.md`](security-advisory-decisions.md), rule 4). A node which knows
  the field refuses to publish a security advisory which is older than the one it holds (rule 11),
  while a node which does not know the field has not taken that one.
- Rule 18: a removal ends no security advisory (rule 8), so it cannot withdraw one, and a node
  which starts later needs the newest security advisory of each type. The window therefore offers
  only the replaced ones, and only while a starting node can still get the one which has replaced
  them. A version which does not list the key of the held security advisory refuses that one and
  follows the newest one of a key which it lists, so the signer has to know which keys have signed
  the listed ones. The list above the button is what the signer agrees to, so the node refuses the
  whole removal if the list has changed. An accepted removal can still leave entries, and the
  window then says so. A node forgets an entry which it removes, so it could not repeat a removal
  which has reached no peer.
- Rule 19: to remove the entry from the P2P network would withdraw nothing (rule 8), and a node which
  is offline at that time would never learn about it. The signature shows that a signer wants to end
  the security advisory, and the security advisory without entries stays in the P2P network for the
  nodes which start later. Bisq does not know which private keys a signer has, so the chosen key
  decides whether the current security advisory is theirs. Another signer can still publish a
  security advisory without the entries (rule 15).
- Signed format, bytes: the security advisory travels as its bytes, so that an earlier version can
  store and relay a security advisory of a later schema version unchanged. The key of the entry in
  the P2P network covers these bytes, so a copy with other bytes is another entry and cannot take
  the place of the original. A later version adds fields to the security advisory, not to the signed
  security advisory or to the storage entry around it, as an earlier version would drop such a field
  and could no longer relay the entry. A field which a later schema version no longer uses stays
  declared, as the earlier schema versions still use its number.

## Compatibility

Security advisories are a new type of entry in the P2P network. Nodes send them only to nodes which
announce the capability for it (`SIGNED_SECURITY_ADVISORY`), so earlier versions do not receive
them. The network filter is still published for these versions. A node which starts gets the stored
security advisories from the seed nodes, and a seed node of an earlier version has none, so the seed
nodes need a version with security advisories before the first security advisory is published. The
node of the signer needs at least one peer with such a version when it publishes (rule 16).

## Known gaps

- As long as the lists contain the same keys, a lost or stolen key affects every type of security
  advisory. It stays valid until a release removes it from all three lists.
- The text which a PGP key signs contains only the hash of the security advisory. The signer relies
  on the window for which entries the hash stands.
- A node security advisory can name every node of a kind, as the network filter can. The window
  lists the addresses, but it does not say that no other node of the kind is left. Without a Bitcoin
  node of the release, the wallet connects to the public Bitcoin network from the next start on.
  Without a seed node of the release, the node requests no data when it starts, from the next start
  on. The user ends this by withdrawing the answer and restarting. A limit belongs to the selection
  of the nodes, where it counts for every source of a ban. The maintainers have not decided about
  one.
- Nodes store and relay a security advisory which they do not accept, as they do with alerts and
  filters. The P2P network limits the size of an entry. Like alerts and filters, the entries of
  security advisories have the priority HIGH, which the size limit of a response to a request for
  data does not count, see the known gaps of
  [`../network/get-data-response-size-limit.md`](../network/get-data-response-size-limit.md).
- A node refuses a security advisory whose date is more than 2 hours ahead of its clock (rule 7) and
  does not check it again when that time has come. It accepts the security advisory at its next
  start after that, or a newer one. A signer whose clock is ahead therefore reaches the nodes late.
  Until that date is at most 2 hours ahead, the node of that signer can publish no security advisory
  of that type which others accept (rule 14). A security advisory which another signer publishes
  meanwhile has the earlier date, so each node replaces it with the refused security advisory at its
  next start after that. The guide for signers asks to check the security advisory on a second node
  and says what to do then.
- A node keeps the security advisory which it holds until it receives a newer one (rule 8). A node
  which was offline while the security advisory which lifted it was in the P2P network keeps the
  lifted security advisory, and its accepted entries apply. The signers therefore keep also a
  security advisory without entries published (rule 12). An age limit for a held security advisory
  would end this, but also the protection of rule 8. The maintainers have not decided about one.
- After rule 9 has dropped a stored security advisory, the node accepts the newest security advisory
  of the remaining signers which it receives. That can be an older one which is still in the P2P
  network, or which any node publishes again while it is not older than 180 days (rule 11). Before a
  release removes a key, the signers therefore publish every current security advisory of that key
  again with another key, see the guide for signers.
- A peer that is the only source of a node can withhold a security advisory. The node then keeps the
  older one.
- A signer cannot remove a security advisory which was published with a data directory that they no
  longer have (rules 11 and 18). It stays in the P2P network for its 180 days.
- An earlier version cannot check a field of a later schema version, so its nodes miss the security
  advisories with such a field and keep the last security advisory of the type which they can read
  (rule 8). The software security advisory which requires the later release (rule 17) does not stop
  every such node. One whose user has rejected the stops still trades and uses the DAO, as does one
  which started after that security advisory had left the P2P network (rule 12). Until a user has
  answered, the trades pause, but the DAO goes on. A node which no longer trades still connects to a
  Bitcoin node which only a missed security advisory names.
- Of two security advisories of a type which it can read, a node follows the one with the later
  date, also if only the other one has a field of a later schema version. A signer who gives the
  security advisory for the earlier versions the later date by mistake therefore ends the entries
  which only the one with the field contains (rule 17), and the window does not warn about it. The
  guide for signers asks to check this afterwards. The maintainers have not decided whether the
  nodes of the release which adds the first such field keep a security advisory of a later schema
  version whatever the dates are. This would also change rule 10, as a security advisory which lifts
  such a field has the earlier schema version.
- A node does not tell its user that it has received a security advisory of a schema version which it
  does not know.
- The entry of a security advisory in the P2P network carries the public key of the node which
  published it, as the entries of alerts and of the network filter do. The offers of that node carry
  the same key. A signer who publishes with the node they trade with therefore shows which offers
  are theirs. The guide for signers asks for a separate data directory
  ([`../../filter-and-deny-list.md`](../../filter-and-deny-list.md)).
- The node of a signer which has not received the newest security advisory of a type, or whose
  version does not know its schema version, starts from an older one. Rule 16 cannot detect this, as
  the node does not hold the newer security advisory. It only asks the signer to confirm while the
  node has not applied the data of its start. The window shows the date of the current security
  advisory. The guide for signers asks to sign with the latest release, and says how to publish a
  security advisory for the earlier versions with an earlier one (rule 17). The maintainers have not
  decided whether the window warns about a security advisory of a later schema version.
