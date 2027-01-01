# Take offer preconditions

## Scope

What the node of a taker checks before it starts to take an offer, in the desktop application and in the
API, for Bisq v1 offers and for BSQ swap offers. "Before it starts" means: before the node asks the maker
whether the offer is available, and before it creates a trade or a transaction.

Which offers a node presents is covered by [`offer-book-admission.md`](offer-book-admission.md). The
answers of the maker are covered by [`take-offer-refusals.md`](take-offer-refusals.md).

A node refuses a take for more reasons than the ones of this document:

- The security deposits of the offer are out of bounds, see
  [`security-deposit-bounds.md`](security-deposit-bounds.md).
- The trade transaction fee is outside of what makers accept, see
  [`../trade/taker-trade-tx-fee.md`](../trade/taker-trade-tx-fee.md).
- The payment account of an API request does not exist or does not match the offer, see rule 27 of
  [`../payment/custom-payment-method.md`](../payment/custom-payment-method.md).
- The offer is an offer of the user.
- The user cannot take the offer, for example because the maker uses another version of the trade
  protocol, because the user ignores the maker or because the trade limits of the two do not fit.
- The wallet of an API node is not available or is locked.
- The `takeoffer` call of an API request is above the rate limit of the API, see
  [`../api/call-rate-limits.md`](../api/call-rate-limits.md).

## Principle

The desktop application and the API refuse the same takes by the rules of this document. The desktop
application tells the user the reason in the take offer screen or in a popup. The API answers every take
request whose client waits for the answer: with the trade or with an error. The error of a refusal by a
rule of this document names the reason. A refused take starts nothing: the wallet reserves no address for
it, no trade is created and the maker is not asked. Three refusals come after the maker was asked, when
it has answered: the second check of rule 1 and the checks of rules 6 and 7 of the offer and the wallet.

The API looks the offer up before it checks anything else, by the ID and the payload hash of the
request, see [`offer-book-offer-id.md`](offer-book-offer-id.md). It answers a request for an offer which
the node does not present with "not found", also while the node is not ready and for that reason does not
know the offer yet.

## Readiness of the node

1. A node takes an offer only while all of the following hold:
   - It is connected to the Bisq network: it has received the initial data of the network and it has at
     least one peer.
   - The block height of the BTC wallet differs by at most 3 blocks from the block height of its Bitcoin
     peers.
   - The DAO state is ready and in sync: the initial parsing of the DAO blocks is complete, no checkpoint
     has failed, no seed node has reported a conflicting DAO state hash, and the chain of DAO state hashes
     of the node has no gap. See
     [`../dao/dao-state-resync-warning.md`](../dao/dao-state-resync-warning.md).
   - For a Bisq v1 offer: the node knows at least one mediator and at least one refund agent. An older
     maker may omit the mediator from its answer, in which case the taker selects one locally. A BSQ
     swap has no dispute, so the taker needs no mediator even when the maker answers without one.
2. The API answers a take which fails rule 1 with the status `UNAVAILABLE` and names the condition, as the
   client can try again later.

## Trade amount

1. The trade amount is the amount which the taker confirmed in the desktop application, or passed to the
   API. The desktop application adjusts the amount which the user types and shows the result before the
   user confirms: it limits the amount to the trade limit of the payment account and it rounds the
   amount, for example to 4 decimal places. A node does not change the amount after that. The API does
   not adjust an amount: it takes the offer for the amount of the request, or it refuses. An API request
   without an amount means the full amount of the offer.
2. A node refuses to take a Bisq v1 offer if the minimum amount or the amount of the offer is not positive, or
   the minimum amount is above the amount of the offer. It refuses the take if the trade amount
   - is not positive;
   - is below the minimum amount or above the amount of the offer;
   - is above the maximum trade amount of 0.5 BTC. An offer of an early version can have a higher amount;
   - is above the trade limit of the payment account of the taker for the offer;
   - leaves a remainder of the offer amount which is above zero and below the dust limit, see
     [`../trade/deposit-maker-change.md`](../trade/deposit-maker-change.md);
   - results in a trade volume of zero, see
     [`../trade/altcoin-volume-precision.md`](../trade/altcoin-volume-precision.md).
3. A node refuses to take a BSQ swap offer if
   - the minimum amount or the amount of the offer is not positive, or the minimum amount is above the amount
     of the offer;
   - the trade amount is not positive, is below the dust limit, is below the minimum amount or above the amount
     of the offer, or is above the trade limit of BSQ swaps;
   - the price of the offer is not positive, or the trade amount at that price does not give a positive BSQ
     trade amount;
   - the BSQ payout of the seller or the BTC payout of the buyer is below the dust limit. If the taker is
     the buyer, its payout is the one with the BSQ inputs which its wallet selects. If the taker is the
     seller, the payout of the maker depends on the inputs of the maker: the taker estimates it with the
     smallest transaction of a buyer, one BSQ input without change. The traders check their own payouts in
     the swap again, see [`../trade/bsq-swap-payout-dust.md`](../trade/bsq-swap-payout-dust.md).
4. The desktop application does not let the user confirm such an amount, or for a BSQ swap it refuses the
   take with a warning. The API refuses the request as an invalid argument.

## Offer and wallet

1. A node refuses to take an offer which it has used in a trade before, in whatever state that trade is.
   It checks this before it asks the maker, and again when the maker has answered that the offer is
   available, before it creates the trade. The second check also refuses the take if another take has
   created a trade for the offer since this take has started, also if that trade is a BSQ swap which has
   not completed. A node stores the trade of a BSQ swap only when the swap has completed. Both checks
   count a BSQ swap of the offer which has not failed from the moment when the node creates it, until the
   node restarts.
2. A node refuses to take an offer while the BTC wallet or the BSQ wallet holds more than 20 unconfirmed
   transactions. Transactions with a lock time are not counted.
3. A node refuses to take a Bisq v1 offer with a price relative to the market price while it has no recent
   market price for the currency of the offer.
4. A node refuses to take an offer while the wallet does not hold the funds for the take. For a Bisq v1
   offer these are the BTC for the security deposit, for the mining fees, for the trade fee if it is paid
   in BTC, and for the trade amount if the taker sells BTC. A trade fee in BSQ is credited against the
   mining fees, up to the mining fee of the fee transaction, as the BSQ which that transaction burns pays
   for its mining fee, up to the amount of the fee, see
   [`../trade/bsq-trade-fee-tx.md`](../trade/bsq-trade-fee-tx.md).
   For a BSQ swap the wallet must be able to select the inputs for the requested amount and fees. The
   seller's mining fee depends on the number and type of BTC inputs. If selection reports a shortfall,
   the take is refused even when the balance covers the estimated fee. The desktop application lets the
   user take the offer only when the funds are there. For a Bisq v1 offer a node counts the BTC which the
   fee transaction of the take can spend:
   - when the user pays from the wallet, which an API take always does: the available balance of the BTC
     wallet. The funds of the address which the wallet holds reserved for the offer do not count;
   - when the user of the desktop application pays to the address which the take offer screen shows:
     the balance of that address;
   - with a trade fee in BSQ, in both cases without the outputs which may carry BSQ, as the fee
     transaction does not spend them, see
     [`../dao/btc-inputs-of-bsq-transactions.md`](../dao/btc-inputs-of-bsq-transactions.md).
5. The API answers rule 1 with the status `FAILED_PRECONDITION`. It answers rules 2 to 4 with the status
   `UNAVAILABLE`, as the client can try again later. The node reports the second check of rule 1, the
   check of rule 6 and the check of rule 7 as a text, to the desktop application and to the API alike: the
   API answers with the status `UNKNOWN` and the text which the desktop application shows, in lower case.
6. When the maker has answered that a Bisq v1 offer is available, the node refuses the take if it does not
   accept the mediator or the refund agent which the maker has selected for the trade. The user can take
   the offer again, as the maker selects both anew for each take.
7. When the maker has answered that the offer is available, the node refuses the take if it does not start
   new trades of this kind any more, see [`new-trade-stops.md`](new-trade-stops.md). The user can take the
   offer again after the stop.

## Trade fee of the taker

1. The taker of a Bisq v1 offer pays the trade fee in BTC or BSQ. Once the API has checked node readiness,
   rules 1 to 3 of the offer and wallet, and the payment account, it selects the fee currency for the
   request. An explicit currency becomes the user's preference even if a later check refuses the take.
   A request that omits the currency uses the preference at that moment. The command line client sends
   BTC by default. The take keeps its selected currency while the maker fee transaction is checked.
   Completing an earlier request preserves any preference the user has selected since.
2. If the taker selects BSQ for the fee, the available BSQ balance must cover both the fee and at least
   5.46 BSQ of change, the minimum BSQ output. The node refuses the take if the balance is lower.
3. The node does not pay the fee in BTC instead. The desktop application tells the user to get more BSQ or
   to choose BTC. The API answers with the status `UNAVAILABLE`.

## Maker fee transaction

1. On mainnet a node checks the maker fee transaction of a Bisq v1 offer before it takes the offer. The
   offer names the transaction and the currency of the fee. The node asks a block explorer for the
   transaction, through Tor. For a fee in BTC it compares the fee which the transaction pays with the fee
   for the amount of the offer, and it checks the receiver of the fee. For a fee in BSQ it reads the fee
   from the DAO state of the node. The fee which the node expects is specified in
   [`../trade/trade-fee-rate.md`](../trade/trade-fee-rate.md).
2. A node refuses to take the offer if the check does not pass. This includes that no block explorer
   delivers the transaction, and that the node cannot evaluate the answer of the block explorer.
3. A node takes the offer without the check if the node runs with `--bypassMempoolValidation`, if the
   node has not parsed the DAO blocks yet, or if 5 lookups are on their way already. The filter cannot
   turn the check off.
4. The desktop application starts the check when the take offer screen opens. The user cannot continue
   before the check has answered. If the check does not pass, a popup names the result and the screen
   closes.
5. The API makes the check after all other checks of this document have passed. If the check does not
   pass, the API answers the request with the status `UNKNOWN` and the name of the result of the check.
   The API lower-cases the text of this answer, so the name reads for example `nack_btc_tx_not_found`. If
   the check passes, the API starts the take as rule 8 says.
6. The API starts no take for a request which its client has ended during the check: the client has
   cancelled the request, the deadline of the request has passed, or the connection was closed. After the
   check a take goes on without the client.
7. A BSQ swap offer has no maker fee transaction, so there is no such check.
8. When the check has passed and the client still waits, the API verifies the take again, as a request
   which arrives at that moment:
   - It checks the offer of the request again as the lookup of a request checks an offer: whether the
     offer book still holds the offer, whether the API presents it, see rule 5 of
     [`offer-book-admission.md`](offer-book-admission.md), whether it is an offer of the user and whether
     the user can take it. It does not look the offer up again: the take is for the offer which the request
     has found and whose maker fee transaction the node has checked. An offer which the offer book holds
     under the same ID with other content, for example after the maker has edited the offer, is another
     offer, and the API answers that the offer is not found.
   - It checks the payment account and all other preconditions again, using the current wallet balances
     and the fee currency selected by the request.
   - It reads the price of the offer and calculates the fees and the funds of the take in the step in
     which it asks the maker, so that the maker is asked for the price of the trade.

   A take which fails then gets the answer which a request gets which arrives at that moment, with the
   same status, and it starts nothing.

## Reasons

- Trade amount, rule 1: a trade for another amount than the taker asked for is a trade which the taker did
  not order. The API reduced an amount above the trade limit of the payment account. It then calculated
  the fees and the funds for the reduced amount, but created the trade for the amount of the request. For
  a BSQ swap it reduced an amount above the limit of BSQ swaps and created the trade for the reduced
  amount.
- Trade amount, rule 2: the maker checks the range of the offer, the maximum trade amount and the dust
  remainder when it gets the take offer request, and drops a request which fails without a reply. It
  checks the volume in the first task of its trade protocol and answers a failure with a negative
  acknowledgement, which the node of the taker only logs. In both cases the taker would see a timeout of
  the trade and no reason.
- Trade amount, rule 3: no external price feed gives a price for BSQ, so the price of a BSQ swap offer is not
  checked against a market price. Without these checks the API started a swap for an amount which gives no
  valid payout, and the swap failed in the trade protocol after the taker had asked the maker. An amount
  which is not positive also gave the funds check no amount to check.
- Readiness of the node: the desktop application checks the conditions when the user takes an offer from
  the offer book, and all but the block height again in the take offer screen. The API checked only a
  state which a node sets once after its start and never resets: that it has received the initial data of
  the network, has downloaded the Bitcoin blocks and has enough Bitcoin peers. It did not check the DAO
  state, the mediator and the refund agent before it asked the maker. Without a DAO state in sync the
  trade failed after the node had created it, as the trade protocol checks the DAO state in its first
  tasks. A Bisq v1 trade needs a mediator and a refund agent for its contract. A node which has lost its
  peers, or which is behind the Bitcoin network, does not see the current state of the offers, of its
  funds and of the transactions of the trade.
- Offer and wallet: the desktop application checks rule 2 when the take offer screen opens, and the user
  cannot take the offer while the check fails. It checks rule 3 when the screen opens and rule 1 when the
  user takes the offer. The API did not check rule 2. For a Bisq v1 offer it answered rule 1 with an error
  without a reason, after the wallet had reserved an address, and rule 3 with "unexpected error on server".
- Offer and wallet, rule 1, second check: two takes of one offer can wait for the answer of the maker at
  the same time, for example two API requests. Both have passed the first check. The node created a trade
  for each answer. The second trade had the ID of the first one and reset its trade protocol. The list of
  the trades of a node does not show a BSQ swap before it has completed, so the second check does not
  rely on that list alone.
- Offer and wallet, rule 1, BSQ swap: the first check did not see a BSQ swap which had not completed. A
  take which started while the swap of an earlier take of the offer was on its way asked the maker. A
  maker which has accepted the request of the earlier swap holds the offer reserved for a limited time
  and answers that the offer is taken while it does. If the maker answered that the offer was available
  while the earlier swap was still on its way, the node created a second trade, which ended the trade
  protocol of the earlier swap.
- Offer and wallet, rule 4: the API reserved an address of the wallet for the take of a Bisq v1 offer, only
  to read the balance of that address, and then checked the funds. A take which it refused for its funds,
  or which the maker refused, kept the address reserved until the next start. The trade protocol reserves
  the addresses of a trade when the trade starts. The API also added the balance of that address to the
  available balance. The fee transaction of an API take spends from the available addresses only, so the
  check could pass for a take which the wallet could not pay.
- Offer and wallet, rule 4, funds of the address of the offer: the desktop application counted the
  available balance and the balance of the address which it shows for the offer together, when the user
  paid from the wallet. A user who had sent a part of the funds to that address and paid the rest from
  the wallet passed the check, and the fee transaction then failed for lack of funds. The create offer
  screen counted the same way and counts as the take offer screen now.
- Offer and wallet, rule 4, credit of a trade fee in BSQ: the desktop application had the limit of the
  credit. The API credited the whole trade fee, so that it required less BTC than the desktop application
  for a take with a trade fee in BSQ above the mining fee of the fee transaction. Both now apply the
  limit, which is the more careful of the two requirements.
- Offer and wallet, rule 4, outputs which may carry BSQ: the API counted them for a take with a trade
  fee in BSQ. A take which needed them passed the check, the maker was asked and the trade was created.
  The fee transaction of the trade then failed for lack of BTC which it may spend, the trade stayed
  with an error, and the node could not take the offer again.
- Offer and wallet, rule 6: each user decides which bans of a security advisory apply, so the two nodes can ban other
  mediators and refund agents, and the maker does not know which ones the taker accepts. The first step
  of the trade checks the selected ones. It failed after the node had created the trade, which stayed with
  an error, and by rule 1 the node could not take the offer again.
- An answer to every request: the API did not answer the take of a BSQ swap offer which the node had used
  in a trade before. The client waited until its own timeout.
- Trade fee of the taker: the fee in BTC is another amount than the fee in BSQ, and the user chose BSQ. The
  API paid the fee in BTC without a notice if the BSQ wallet could not pay it.
- Maker fee transaction: the maker fee transaction also holds the funds which the maker reserves for the
  trade, and a regular Bisq client pays the deposit of the maker from it. If the transaction does not
  exist or never confirms, the deposit transaction of the trade does not confirm either, and the taker has
  paid the trade fee for a trade which fails. The API did not make the check. A program which takes offers
  through the API has no user who notices that such takes repeat. The status of a failed check is
  `UNKNOWN`, the status of every refusal which the API reports as a text, like a refusal of the maker.
- Maker fee transaction, rule 6: the check can take minutes. A client which has ended its request in that
  time does not expect a trade any more and can have taken another offer. The user of the desktop
  application who leaves the take offer screen during the check takes no offer either.
- Maker fee transaction, rule 8: without it the checks of a request are as old as the check of the maker
  fee transaction takes, and the API started the take with the price, the fees and the funds of the
  arrival of the request.
  - The request to the maker carries the price of the offer of the moment when it is sent, and the maker
    answers for that price. For an offer with a price relative to the market price the trade then had
    another price than the one for which the maker had answered, if the market price had moved. A maker
    accepts such a trade only if its price is within the tolerance of the maker, and the trade then has
    the earlier price. Otherwise the maker drops the trade request without a reply.
  - A wallet which was locked in between did not stop the take.
  - A filter which had arrived in between was first applied by the trade protocol, when the maker was
    asked and the trade existed.
  - The take of an offer which the node had used in a trade in between was answered with "unexpected
    error on server".
  - The node asked the maker for an offer which the maker had removed or edited in between, so for an
    offer which the maker no longer offered. The client had not seen the terms of an edited offer.

  The desktop application checks the filter and rule 1 of the offer and the wallet when the user
  confirms the take.

## Known gaps

- The desktop application checks the DAO state by the condition for the resync warning, which does not
  cover the time before the initial parsing is complete and a failed checkpoint. A trade which the user
  starts then fails when the trade protocol checks the DAO state.
- The desktop application does not check for a mediator and a refund agent when the currency of the offer
  is BSQ, also for a Bisq v1 offer.
- The desktop application creates the trade with the price which the take offer screen shows, the price
  of the offer at the moment when the screen opened. It asks the maker with the price of the moment when
  the user takes the offer. For an offer with a price relative to the market price the two differ if the
  market price has moved while the screen was open. The maker accepts the trade if its price is within
  the tolerance of the maker. Otherwise it drops the trade request, and the trade ends with a timeout
  and without a reason. Two changes of the take of the desktop application close the gap, and it is not
  decided which one is made. The node asks the maker with the price of the trade, so that a maker which
  does not accept that price answers with the reason. Or the node creates the trade with the price of
  the moment when the user takes the offer, as the API does, which is not the price which the screen
  has shown.
- A BSQ swap which neither completes nor fails keeps its offer refused by rule 1 of the offer and the
  wallet until the node restarts. It is not defined when such a swap has ended.
- Rule 1 of the offer and the wallet does not hold for a BSQ swap which has failed. A node keeps no
  trade of such a swap, and its offer can be taken again. Whether the node has to refuse that take or
  the rule has to except it is not decided.
- The check of the maker fee transaction depends on block explorers which are not part of Bisq. While none
  of them delivers the transaction, the check does not pass, and a node refuses to take a Bisq v1 offer on
  mainnet unless rule 3 of the maker fee transaction applies. The refusal can take minutes, as the node
  asks one block explorer after the other. The block explorer learns which transaction the node asks for,
  but not who asks, as the request goes through Tor.
- The check of the maker fee transaction is no proof that the maker has paid the fee. It relies on data
  which the maker provides and on the answer of a block explorer. It guards against a maker fee
  transaction which was lost, not against an offer which is built to pass the check. The API uses the
  check of the desktop application as it is.
