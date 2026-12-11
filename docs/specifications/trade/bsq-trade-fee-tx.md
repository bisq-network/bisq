# Trade fee transaction with a fee in BSQ

## Scope

The transaction with which the maker of a Bisq v1 offer pays the maker fee, and the taker the taker fee,
when the fee is paid in BSQ: its outputs and the BSQ and BTC it needs. The funds which a node requires
before it takes an offer are specified in
[`../offer/take-offer-preconditions.md`](../offer/take-offer-preconditions.md), rule 4 of "Offer and
wallet". A BSQ swap has no trade fee transaction.

## Rules

1. The inputs of the transaction are BSQ outputs of the wallet, followed by BTC outputs of the wallet.
2. Output 0 is a BSQ change output. It holds at least 5.46 BSQ, the smallest amount which a BSQ output
   can hold. The BSQ inputs less this output are the fee, which the DAO burns.
3. Output 1 holds the funds which the node reserves for the trade. The deposit transaction spends them
   from this output.
4. An output 2 holds the BTC change, if there is any.
5. The mining fee of the transaction is the mining fee which the node has chosen for it. The burned BSQ
   pay for it up to the amount of the fee. A fee above the mining fee also pays for a part of the
   reserved funds: the BTC inputs are the reserved funds plus the mining fee less the fee, plus the BTC
   change.
6. A node builds the transaction only from BSQ of at least the fee plus 5.46 BSQ. A node pays a trade
   fee in BSQ only if its available BSQ are at least that amount.

## Reasons

- Rule 2: the funds which a taker requires for a trade credit the fee against the mining fees, up to the
  mining fee of the trade fee transaction, see rule 4 of "Offer and wallet" in
  [`../offer/take-offer-preconditions.md`](../offer/take-offer-preconditions.md). The create offer
  screen of the desktop application gives the maker the same credit. The credit holds only if the burned
  BSQ pay for the mining fee as in rule 5. A node built the transaction without a BSQ change output when
  its BSQ inputs were exactly the fee, for example when the coin selection took first a BSQ output of
  exactly the fee. It then added an output of the BSQ inputs plus 1 satoshi as output 0, so that the
  reserved funds stayed in output 1 and the DAO burned all BSQ inputs. That output took BTC worth the fee
  plus 1 satoshi, so the transaction needed up to the mining fee plus 1 satoshi more BTC than the node
  required. A taker whose funds passed the check failed to create the fee transaction after it had
  created the trade. A maker who had funded the amount which the create offer screen showed failed to
  create the offer.
- Rule 6: with BSQ of only the fee the node cannot build the BSQ change output. A node already chose BSQ
  for a trade fee only with this amount of BSQ.

## Compatibility

A trade fee transaction which an earlier version built without a BSQ change output holds the reserved
funds in output 1 as well, so the deposit transaction of a trade spends them in the same way. The DAO
treats both forms as the payment of a trade fee.
