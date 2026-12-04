# BTC inputs of BSQ transactions

## Scope

Most transactions which spend BSQ of the user also need BTC: for the miner fee, for the BTC value of
the requested BSQ of a compensation or reimbursement request, or for the reserved funds of an offer
whose trade fee is paid in BSQ. The BSQ wallet prepares the BSQ inputs and outputs, and the BTC wallet
adds BTC inputs and signs them. This specification defines which outputs of the BTC wallet such a
transaction may spend as BTC inputs.

It applies to every transaction with BSQ inputs which the BTC wallet completes: BSQ transfers,
proposal transactions including compensation and reimbursement requests, asset listing fee and proof
of burn transactions, blind vote and vote reveal transactions, lockup and unlock transactions, and
trade fee transactions which pay the fee in BSQ.

BTC which the user sends from the BSQ wallet must not spend BSQ of the user either. Part of these
rules applies to it, see [BTC sent from the BSQ wallet](#btc-sent-from-the-bsq-wallet).

Outside this scope are BSQ swaps, whose seller inputs are specified in
[`../trade/bsq-swap-seller-inputs.md`](../trade/bsq-swap-seller-inputs.md), and transactions of the BTC
wallet without BSQ inputs.

## Why the BTC inputs matter for the DAO

The DAO parser classifies every input of a transaction by the DAO state. An input which spends an
output that the DAO state holds as unspent BSQ is a BSQ input, whichever wallet holds that output and
whoever has sent it there. Anyone can send BSQ to an address of the user's BTC wallet.

A BTC input which spends such an output changes how the DAO parses the user's transaction. Spending a
lockup output, or an unlock output before its lock time has passed, makes many transaction types
invalid for the DAO, and all BSQ inputs of an invalid transaction are burnt, also the user's own BSQ.
Additional BSQ changes the BSQ fee which the DAO derives from the transaction. A transaction whose fee
must match a DAO parameter, such as a proposal or a blind vote, can then become irregular and has no
effect in the DAO.

## Rules

A transaction with BSQ inputs may spend an output of the BTC wallet as a BTC input only if the DAO
state shows that the output carries no BSQ and cannot get any:

- The transaction which created the output is confirmed in the best chain of the BTC wallet. Outputs
  of unconfirmed transactions are excluded, also the change of the user's own unconfirmed
  transactions. The DAO state learns a transaction only when it parses its block, so the outputs of
  an unconfirmed transaction can become BSQ when it is confirmed.
- The DAO state has parsed the block in which the BTC wallet sees that transaction. The block hash
  must match, not only the height: at a reorganisation of the chain the DAO state can hold another
  block at that height for a while. If the wallet has recorded the transaction in several blocks,
  it uses the output once the DAO has parsed the wallet's current tip and can identify the active branch.
- Outputs of transactions in blocks before the DAO genesis block carry no BSQ. They need no parsed
  block.
- The DAO state does not hold the output as unspent BSQ. This covers every kind of BSQ output, for
  example BSQ change, stake, lockup and unlock outputs. An output the DAO records as spent BSQ is
  also excluded. The BTC wallet can see it as available again after a reorganisation.
- The output is not the issuance candidate of a compensation or reimbursement request which the
  voting has not rejected yet. The DAO state holds such an output as BSQ only after the voting has
  accepted the request, which can happen before a transaction that spends it is confirmed. To use a
  rejected candidate, the wallet and DAO must agree on the wallet's current tip after the request's
  cycle. The DAO must record the rejection, or the wallet must be able to rule out any vote for the
  request. This also holds when the cycle had no vote reveals. If the node lacks the result and
  cannot account for every vote reveal in the cycle's vote reveal phase, the candidate stays excluded.
- If the DAO state does not match the bundled checkpoints (see
  [`dao-state-checkpoints.md`](dao-state-checkpoints.md)), the DAO state cannot show that an output
  carries no BSQ, and every output is excluded.

An output of a BSQ transaction which the DAO classifies as a BTC output, for example the BTC change of
an earlier BSQ transaction, carries no BSQ. Once its block is parsed it may be spent.

The BTC wallet applies the rules when it selects the BTC inputs, and again before it signs them. Before
signing, it refuses the transaction if a BTC input spends an excluded output, or an output which the
BTC wallet does not know, however the input was added.

When estimating a maker or taker transaction fee from wallet inputs, the wallet applies the same
selection rule as the transaction that will pay the trade fee.

If the BTC wallet has not enough BTC besides the excluded outputs, the user has missing funds. The
desktop and API messages identify the BTC shortfall. Recently received BTC becomes eligible after
confirmation and DAO processing.

The wallet check of unlock transactions in [`bond-lockup-spend.md`](bond-lockup-spend.md) stays. It
covers all other inputs of an unlock transaction, also inputs which the BTC wallet did not select.

## BTC sent from the BSQ wallet

The BSQ wallet can send BTC which it holds, for example BTC which was sent to a BSQ address, or the
issuance candidate of a compensation or reimbursement request which the voting has not accepted. If
such a transaction spends an output which the DAO state holds as BSQ, the DAO assigns that BSQ to the
receiver's output or burns it. The BSQ wallet holds the user's BSQ, and it sees received BSQ and the
BSQ change of the user's own transactions as confirmed before the DAO state has parsed their block.

The BSQ wallet therefore sends an output as BTC only if the DAO state can classify it:

- The transaction which created the output is confirmed in the best chain of the wallet, and the DAO
  state has parsed its block, under the same conditions as in the rules above. Outputs of transactions
  in blocks before the DAO genesis block need no parsed block.
- The DAO state does not hold the output, or the output is the issuance candidate of a request whose
  cycle has ended without an issuance.
- If the DAO state does not match the bundled checkpoints, every output is excluded.

The available BTC balance of the BSQ wallet and the coin control of the send count the same outputs.

For an issuance candidate, the BSQ wallet does not require a known voting result as the rules above
do. A node which cannot account for every vote reveal of the request's cycle would otherwise keep the
candidate in the BSQ wallet for good, and sending that BTC is what this transfer is for. The DAO state
applies the voting result before the request's cycle ends.

The BTC wallet adds the BTC for the miner fee under the ordinary BTC funding rules, as for other
transactions without BSQ inputs of the user, and the transfer reports its own shortfall.

## Consequences for the user

- BTC which the user has received recently, and the BTC change of the user's own previous
  transaction, can be used for a transaction with BSQ inputs once its transaction is confirmed and the
  DAO state has parsed its block. Several BSQ transactions in a row need several confirmed BTC outputs,
  or a confirmation between them.
- Creating or taking an offer with the trade fee paid in BSQ funds the reserved funds of the trade with
  the BTC inputs of the fee transaction. It therefore needs confirmed BTC as well, also when the user
  sends the funds from an external wallet to the funding address of the offer. The offer screens show
  the offer as funded only when such BTC covers the funds. Received BTC which is not usable yet still
  counts in the shown balance, so the screens do not ask for it again.
- Excluded outputs stay in the BTC wallet and in its balance. Transactions without BSQ inputs, for
  example a withdrawal, may spend them, as they spend no BSQ of the user.
- BTC which the BSQ wallet receives can be sent from the BSQ wallet once its transaction is confirmed
  and the DAO state has parsed its block. Until then the available BTC balance of the BSQ wallet does
  not count it.

## Compatibility

The rules change only which outputs the user's own wallet selects and signs. DAO consensus, messages
and persisted data do not change. A client of an older version still selects such outputs.

## Not covered

- BSQ swaps: the seller excludes only outputs which its DAO state holds as BSQ. An output of an
  unconfirmed transaction or of a block which the DAO state has not parsed is not excluded there (see
  [`../trade/bsq-swap-seller-inputs.md`](../trade/bsq-swap-seller-inputs.md)).
