# Signed notices

## Scope

A notice is a message with which the maintainers tell users about a risk and propose how their node
avoids it. This specification defines the types of notices, who signs them, their validation rules
and their signed format.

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
   sign notices. A list can contain several keys, and a key can be in several lists. For now, each
   of the three lists contains the PGP keys with which the releases are signed. The maintainers can
   add or replace the keys of one type without a change for the others.

   These lists count on every network, so that the signers can practise on a test network.
5. On the networks without real bitcoin, which are testnet and regtest, also those of the DAO, a
   PGP key for developers can sign every type of notice if the node runs with
   `--useDevPrivilegeKeys`. Its secret key is published with the source code. Mainnet and the DAO
   beta network, which use real bitcoin, never accept this key, also not with this option.
6. A notice is valid if one key of the list for its type has signed it. The type is read from the
   signed bytes. The list of the release alone decides: a node does not consider the expiry date or
   a revocation of a PGP key, and a subkey counts only if the list names it.

### Validation and schema version

7. A notice is valid only if all of the following hold:
   - its bytes are exactly the encoding of its values in a schema version which the node knows
     (rule 8),
   - it is valid by rule 6,
   - it is signed for the Bitcoin network of the node,
   - its values are well-formed: versions have the format `major.minor.patch`; traders, mediators,
     refund agents, seed nodes and Bitcoin nodes are addresses in the form `host:port` in
     lowercase; price relay nodes are written without protocol, slashes and `.onion`, as the node
     compares them; a payment account is named by the ID of its payment method, which consists of 1
     to 100 of the characters A to Z, 0 to 9 and underscore, by the method which returns one of its
     fields and by the hash of the data of that field, in lowercase, as the node keeps the answers
     by the text of an entry, and never by the data; and no list has more than 2000 entries.
8. Every notice names its schema version, which defines its fields and their encoding (see the
   signed format). The only schema version is 1. A later version which adds a field, also a type
   of notice, adds a schema version. It keeps accepting the notices of the earlier schema versions
   and never changes one of them. It creates each notice in the earliest schema version which holds
   all of its values within the formats and limits of rule 7 of that schema version. An earlier
   version refuses a notice of a schema version which it does not know. A later schema version can
   define other formats and limits of rule 7 for its own notices. No version can raise the limits
   of the size of a notice and of its signature.

## Signed format

The signer signs the text `bisq-notice-v`, followed by the schema version of the notice, a colon
and the lowercase hexadecimal SHA-256 hash of the canonical encoding of the notice in that schema
version. For schema version 1 the text starts with `bisq-notice-v1:`.

The canonical encoding of schema version 1 is the protobuf encoding of the message `Notice` by the
rules of [the canonical encoding](../../canonical-encoding/protobuf-compatible-deterministic-preimage.md):
the declared fields in the order of their numbers, without a scalar field which has its default
value or an empty text, with the content also when it is empty, and with every entry of a list in its
order. The notice is transferred and persisted as these bytes. A node reads the values from the
bytes, encodes them again and verifies the signature over the result. It accepts the notice only if
the result is the bytes which it has received.

The PGP key signs the text as a binary document in a detached signature, as `gpg --detach-sign` does.
The notice carries this one signature packet without armor. The signature must use SHA-256, SHA-384
or SHA-512.

The signed notice does not name its key. A node finds it by verifying the signature with the keys of
the list for the type. A notice has at most 150 KiB and its signature at most 10,000 bytes.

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
- Rule 5: anyone can sign with the developer key, as its secret key is in the source code, so no
  network with real bitcoin accepts it.
- Rule 6, expiry: a node knows only the expiry date from the time of its release, and it has no way
  to learn about a revocation. A key which must no longer sign leaves the list with a release.
- Rule 7, addresses: they are compared as text. An entry with another spelling would have no effect,
  and the signers would not notice it.
- Rule 7, payment method: the ID of every payment method has this form, and it is compared as text,
  so an ID in another form would match no account.
- Rules 7 and 8, encoding: the signature covers exactly the values which the node uses, so other
  bytes with the same values would carry a valid signature as well. Protobuf reads other bytes as
  the same values, for example with the fields in another order, with a field twice or with a field
  which the node does not know. A node which accepted them would hold values which neither it nor
  the window of a signer shows, and one notice would have several IDs. The node therefore accepts
  only the canonical encoding.
- Rule 8, schema version: an earlier version cannot check the fields which a later schema version
  adds, and it would drop them when it encodes the notice again. A later version needs the schema
  version to read the notices of the earlier ones. Most notices of a later release use nothing which
  its schema version adds, and a software notice must reach the versions which it stops. A notice is
  therefore created in the earliest schema version which holds it.
- Signed format, key: a node must verify the signature with the listed keys anyway. A key which the
  notice named would only be another value which can be wrong.
- Signed format, bytes: a later version adds fields to the notice, not to the signed notice around
  it. A field which a later schema version no longer uses stays declared, as the earlier schema
  versions still use its number.

## Known gaps

- As long as the lists contain the same keys, a lost or stolen key affects every type of notice. It
  stays valid until a release removes it from all three lists.
- OpenPGP allows several encodings of one signature, and a node accepts many of them. Anyone can
  therefore create a copy of a notice with other bytes of the signature. The maintainers have not
  decided whether nodes accept only one encoding of a signature.
- A notice which needs a later schema version does not reach the earlier versions, as they cannot
  check the fields which it adds. The maintainers have not decided how a later release can add a
  field to software notices which the signers can use.
