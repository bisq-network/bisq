# Offers with the same ID

## Scope

The maker chooses the ID of its offer, and the P2P storage keys offers by the hash of their payload,
so two offers can have the same ID. This specification covers how the offer book of the desktop
application lists such offers, and how a client of the API names the offer which it takes.

## Rules

### Offer book of the desktop application

- A new offer replaces a listed offer with the same ID only if both have the same owner key, as after
  the owner edited the offer.
- An offer with the ID of a listed offer of another owner is listed next to that offer.
- A removed offer takes out the listed offer with its ID and its payload hash.

### API

1. Every offer which the API returns carries its payload hash: the SHA-256 hash of the canonical
   encoding of the payload of the offer, as 64 lower-case hex digits. The payload holds every term of the
   offer, among them the ID, the keys and the address of the maker, the direction, the fixed price or the
   margin to the market price, the amount range, the currencies and the payment method, and for a Bisq v1
   offer the security deposits and the maker fee transaction. The payment account details of the maker
   are not part of it: the taker gets them with the trade.
2. A take names the offer by its ID and its payload hash, both from the listing of the offer which the
   client has chosen. The daemon takes only the offer with this ID and this payload hash. It looks the
   offer up once and uses that offer for the protocol of the take, for the default amount and for the
   trade. The rules of [`offer-book-admission.md`](offer-book-admission.md) and
   [`take-offer-preconditions.md`](take-offer-preconditions.md) apply to that offer.
3. The daemon refuses a take before it starts anything:
   - if the payload hash is not 64 hex digits, as an invalid argument. Upper-case digits are accepted;
   - if the node presents no offer with the ID and the payload hash, as not found. This includes an
     offer which was taken, removed or edited after the client got its listing.
4. The daemon refuses the take method of earlier clients, which names the offer by its ID only, with the
   status `FAILED_PRECONDITION`, before it looks up an offer. The text of the answer tells the client to
   upgrade. A request of the take by payload hash without a payload hash is refused by rule 3.
5. `getoffer`, `getbsqswapoffer` and, for an offer to take, `getoffercategory` with a payload hash answer
   for the offer with the ID and the payload hash, found as a take finds it. For an offer of the user
   they answer that the user cannot take their own offer, if the node holds the offer among the offers of
   the network. Without a payload hash they find the offer by its ID only. Such a request is refused with
   the status `FAILED_PRECONDITION` if more than one offer with the ID counts. An offer counts if the API
   presents it, see [`offer-book-admission.md`](offer-book-admission.md), or if it is an offer of the
   user. A `getoffer` without a payload hash for the ID of an open offer of the user answers with that
   offer, as rule 5 of [`offer-book-admission.md`](offer-book-admission.md) says. A `getoffercategory`
   for an offer of the user finds the open offer of the user with the ID, and it is refused as an invalid
   argument if it has a payload hash. While the node has no recent market price for an offer with a price
   relative to the market price, `getoffer` answers a request for it with the status `UNAVAILABLE` and
   the text with which a take is refused, see rule 3 of the offer and wallet rules in
   [`take-offer-preconditions.md`](take-offer-preconditions.md). The answer of `getoffercategory` does
   not need the price.
6. The payload hash fixes the terms of the offer, not those of the trade which the client chooses. The
   client chooses the amount within the amount range of the offer. A take without an amount is made for
   the amount of the offer. For an offer with a price relative to the market price the hash fixes the
   margin, and the trade uses the market price of the moment when the node asks the maker, see rule 8 of
   the maker fee transaction in [`take-offer-preconditions.md`](take-offer-preconditions.md).
7. A client accepts the answer to a `getoffer` or a `getbsqswapoffer` with a payload hash only if the
   answer carries that payload hash, whatever the case of its hex digits. A daemon of an earlier version
   does not know the payload hash of the request and answers with an offer with the ID, which can be
   another offer. The CLI makes this check for `getoffer`. The answer of `getoffercategory` carries no
   payload hash. `takeoffer` of the CLI uses it only to choose the options of the take: a daemon with the
   take by payload hash takes no other offer, see rule 2, and one without it answers the take as a method
   which it does not know, see the rationale of rule 4.

## Rationale

- Offer book: the storage accepts an offer, its refresh and its removal only from the owner of the key
  in the offer. Replacing every listed offer with the same ID let anyone take an offer of another maker
  out of the offer book of the nodes that received the copy later, by publishing an offer with the same
  ID (Woodser B6 in GHSA-vmx9-8xwh-hmcw).
- API rule 2: two makers can choose the same ID. A take by the ID could take another offer than the
  one whose terms the client has checked. A program which trades through the API has no user who
  compares the terms of the trade with those of the offer before the trade starts. The payload hash
  names the terms which the client has checked.
- API rule 2, one lookup: the protocol, the default amount and the trade come from the same offer.
- API rule 3: an edit changes the payload hash of the offer, so the client sees the new terms before it
  takes the offer.
- API rule 4: the take by payload hash is a method of its own, not a new field of the request of the old
  method. A daemon of an older version ignores a field which it does not know and would take the offer
  by its ID only. It answers a method which it does not know with `UNIMPLEMENTED`, so the client learns
  that the daemon cannot take by payload hash. The old method is refused and not kept beside the new
  one, because a take by the ID only is what rule 2 prevents.
- API rule 5: a request by the ID only answered with one of several offers with the ID, depending on the
  order of the offer book. The refusal tells the client that the ID does not name one offer. An offer
  which the API does not present is not part of the offer book, and it does not stand in the way of the
  one which the API presents. An offer of the user counts whether the API presents it or not, as a
  request for an offer to take tells the user that the offer is their own.
- API rule 5, no market price: the answer of `getoffer` shows the price of the offer, which the node
  does not know then. It gets the status and the text of a take, so the client can try again later.
- API rule 5, `getoffercategory`: `takeoffer` of the CLI parses other options for a BSQ swap offer than
  for a Bisq v1 offer, so it asks for the category of the offer before the take. With the payload hash
  the answer is for the offer which it takes. The answer needs no price, so without a market price the
  take gives its own answer. The lookup has its own limit of calls, so a client can check an offer with
  `getoffer` and take it right after. A payload hash names an offer to take: a request which asks for an
  offer of the user and has a payload hash is refused rather than answered without the hash.
- API rule 7: a daemon of an earlier version ignores the payload hash of a lookup for the reason which
  made the take a method of its own, see rule 4. A lookup starts nothing, so the lookups keep their
  methods. The client checks the answer of a lookup of the offer. The category needs no check, as it only
  chooses the options of a take by payload hash.
