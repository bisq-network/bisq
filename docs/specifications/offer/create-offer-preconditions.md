# Create offer preconditions

## Scope

What the node of a maker requires before it creates an offer, in the desktop application and in the API,
for Bisq v1 offers and for BSQ swap offers. A clone of an offer is a new offer and follows the same rules.

A node refuses to create an offer for more reasons than the ones of this document, for example because
the amount is above the trade limit of the payment method, see
[`../../trade-limits.md`](../../trade-limits.md), because it knows no mediator or no refund agent, or because
new trades are stopped, see [`new-trade-stops.md`](new-trade-stops.md).

## Rules

1. A node creates an offer only while its DAO state is ready and in sync: the initial parsing of the DAO
   blocks is complete, no checkpoint has failed, no seed node has reported a conflicting DAO state hash, and
   the chain of DAO state hashes of the node has no gap. This is the same condition as for taking an offer, see
   [`take-offer-preconditions.md`](take-offer-preconditions.md).
2. The node checks rule 1 before it creates the maker fee transaction and before it publishes the offer. A
   refused offer costs no fee and leaves nothing behind.
3. The desktop application checks rule 1 also when the user opens the screen to create, to duplicate or to
   clone an offer, and tells the user to wait until the DAO state is synchronized.
4. The API answers a request which fails rule 1 with the status `UNAVAILABLE` and names the condition, as the
   client can try again later.

## Reasons

- The maker fee, the minimum maker fee and the maximum trade amount are parameters of the DAO. A node reads
  them at the block height of its own DAO state. A node which has not parsed the latest blocks reads values
  of an earlier time: the fee which it pays can be too low, so that takers refuse the offer, and the amount
  can be above the limit of the other nodes, so that they do not show the offer.
- The node of the maker refuses to start a trade while its DAO state is not in sync. An offer which nobody
  can take has no use.

## Not covered

- An offer which exists already stays active and is published again at the start of the application, before
  the DAO state is in sync. Its fee is paid, and removing it would cost the maker the fee.
- Editing an offer and activating a deactivated offer do not need a DAO state in sync: both keep the maker
  fee transaction of the offer. See [`offer-edit-and-removal.md`](offer-edit-and-removal.md).
