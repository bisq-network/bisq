# Identity of the dispute opener

## Scope

A trader opens a mediation or a refund request with a message to the agent that the contract names
for it. This specification defines which identity the opener has to show, and under which trader ID
the agent stores the dispute.

## Rules

- The opener signs the message with the signature key of the trader key ring of the dispute. That key
  ring is the key ring of the declared role, buyer or seller, in the contract of the dispute. The
  sender node address of the message is one of the two trader node addresses of the contract.
- The trader ID of the dispute is the hash code of its trader key ring, as the trader's node sets it
  for the disputes it opens. The agent refuses a dispute with another trader ID.
- A refused dispute is not stored, and the agent creates no dispute for the other trader from it.
- The agent acknowledges the refusal with an error only after it has checked the opener's signature,
  the contract and the opener's node address, and only if the dispute is addressed to it and carries
  a first chat message with the support type, trade ID, trader ID and sender node address of the
  opening. It acknowledges to that chat message. Otherwise it refuses the opening without a reply, so
  that the sender of an opening cannot route a reply of the agent to another address or message. The
  same conditions apply to a refused refund claim
  ([`refund-claimant-authentication.md`](refund-claimant-authentication.md)).

## Rationale

The agent keeps the disputes of a trade by trade ID and trader ID: the dispute of the opener, and the
dispute that it creates for the other trader under the trader ID of that trader's key ring
([`peer-opened-dispute.md`](peer-opened-dispute.md)). The opener sets the trader ID of its dispute.
With the trader ID of the other trader, the opener's dispute would take the place of the dispute of
the other trader. The agent would then create no dispute for that trader, would take a later
mediation of that trader for the opener's dispute and drop its chat messages, and would refuse its
own refund request, so that trader could not prove its refund claim
([`refund-claimant-authentication.md`](refund-claimant-authentication.md)). The trade ID and the key
ring and node address of the maker are in the published offer, so not only the trade peer could do
this.

The trader's node applies the same rule to the disputes that the agent creates for it.

## Compatibility

The trader's node sets the trader ID to the hash code of its key ring, so the dispute of an honest
opener passes. No message and no persisted data change. Disputes that an agent stored before this
rule are not checked again.

## Not covered

The trader ID is a 32-bit hash code of the key ring, not a cryptographic hash. An opener can create a
key ring with the hash code of the other trader's key ring and name it for its own role in the
contract that it sends, because the traders do not sign the key rings in the contract (see Not
covered in [`peer-opened-dispute.md`](peer-opened-dispute.md)). Its dispute then still takes the
place of the dispute of the other trader. Keeping the disputes by key ring instead of by trader ID
changes the dispute messages and needs a decision of the maintainers.
