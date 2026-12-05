# Spending of Bond Lockup Outputs

## Scope

This specification defines how the BSQ collateral locked by a bond lockup transaction may be spent, and how the DAO
state must treat a spend which does not follow the rule. It covers lockup, unlock, and confiscation as far as they
interact with spending, and the integrity requirements on parsed block data which the rule depends on. The governance
side of bonds (roles, reputation, confiscation proposals and voting) is out of scope.

## Background

A bond locks BSQ collateral so that the DAO can confiscate it while the bond is active. The lockup output is an
ordinary Bitcoin output controlled by the bond owner's key; Bitcoin itself does not restrict spending it. The lock
time is carried in the lockup transaction's OP_RETURN and is enforced only by the BSQ transaction parser as a DAO
consensus rule. The security of every bond therefore rests on the parser's spend rules, not on Bitcoin script.

## Rules

### Lockup

- A lockup transaction declares the lock time and lockup reason in its OP_RETURN. Its first output is the bond
  collateral (the lockup output).
- The parser-recognized `UNDEFINED` reason is retained for consensus compatibility. It receives the same generic
  lockup-spend protection but is not consumed as a bonded role or bonded reputation.
- A lockup output is not spendable by ordinary wallet coin selection.
- While the lockup output is unspent, an accepted confiscation proposal confiscates the bond.

### Unlock

- The only permitted spend of a lockup output is a formal unlock transaction: its first output carries exactly the
  value of the lockup output which it unlocks, and it has no OP_RETURN. It may carry additional inputs and outputs,
  as the wallet pays the miner fee from BTC inputs.
- From the activation height of the unlock input rule on (next section), the first input of a formal unlock
  transaction spends the lockup output which it unlocks.
- Below that height, any input can spend the lockup output, but a formal unlock transaction spends exactly one
  lockup output and burns no BSQ: the value of its first output is its whole BSQ input value.
- The unlock output is unspendable until the lock time (taken from the lockup transaction) has passed, counted from
  the unlock transaction's block.
- While the unlock output is unspent and the lock time has not passed, an accepted confiscation proposal still
  confiscates the bond.
- Spending an unlock output before its unlock height burns the spent value.

### Unlock input rule (from its own activation height)

- A transaction unlocks only the lockup output which its first input spends. A lockup output which another input
  spends is never unlocked, whatever the inputs before it carry. If the first input spends no lockup output which
  the transaction unlocks, the transaction is a spend under the next section.
- The other inputs of a formal unlock transaction may carry BSQ. The transaction stays a formal unlock transaction,
  and the BSQ of these inputs is burnt and recorded as the burnt BSQ of the transaction. This holds for every kind
  of BSQ input: an ordinary BSQ output, a further lockup output, and an unlock output before its unlock height.
- No output other than the first one is BSQ, so the BSQ of the other inputs cannot reach an output.
- A further lockup output is burnt, not unlocked. Its bond ends as by any other spend which is not its unlock, and
  the unlock output of the transaction belongs to the bond of the first input only. A confiscation attempt for a
  bond which was burnt this way must be a no-op and must not be recorded: the collateral is destroyed already and
  counts as burnt BSQ, so it must not count as confiscated BSQ as well, and the bond must not be reported as
  confiscated.
- The rule does not depend on the value of a lockup output. A lockup output without value is unlocked by the first
  input as any other, and among the other inputs it ends its bond as any other burnt lockup output.
- A confiscated lockup output carries no BSQ, and the parser does not record a spend of it. As first input it does
  not make a transaction an unlock transaction, and as another input it is not burnt.
- The other conditions of a formal unlock transaction are unchanged. A first output of another value than the
  lockup output, or an OP_RETURN, make the transaction a spend under the next section.
- The wallet must not sign an unlock transaction whose first input does not spend the lockup output, or whose first
  output does not carry its value. Either would burn the bond.
- Below the activation height, the wallet must not sign an unlock transaction whose other inputs spend an output
  which its DAO state holds as BSQ, as that BSQ would burn the bond. This check cannot see BSQ which its DAO state
  does not hold yet. From the activation height on that BSQ is burnt alone, and the wallet signs. The BTC inputs
  which the wallet adds exclude both kinds of output, see
  [`btc-inputs-of-bsq-transactions.md`](btc-inputs-of-bsq-transactions.md).

### Any other spend of a lockup output (from the hard fork 3 activation height)

- A transaction which spends a lockup output and is not a formal unlock transaction is invalid: all its BSQ input
  value is burnt and none of its outputs are BSQ.
- One rule covers every non-unlock shape, including: splitting the value over several outputs, a first output of
  another value than the lockup output, declaring a new lockup from the old collateral without unlocking, a spend
  in the same block as the lockup, and a spend whose values happen to match the unlock pattern while its OP_RETURN
  declares something else.
- From the activation height of the unlock input rule on, it also covers a transaction which has the shape of an
  unlock transaction but does not spend the lockup output with its first input. Below that height, it covers every
  further BSQ input and every further lockup output among the inputs instead.
- A spend of a zero valued lockup output must still be recorded as an invalid transaction, even though it carries no
  BSQ input value; the lockup output must not silently disappear from the UTXO set without a recorded end of the
  bond.
- The burnt BSQ recorded for an invalid transaction includes the full destroyed BSQ input value, including inputs
  which spent unlock outputs before their unlock height.
- A confiscation attempt which arrives after such a burn must be a no-op, not an error. The collateral is already
  destroyed, which is economically equivalent for the owner.

### Before the activation height

- Historical behaviour is preserved so that reparsing old blocks reproduces the persisted DAO state: below the
  activation height a non-unlock spend of a lockup output is parsed as an ordinary BSQ transfer, a zero valued
  lockup spend is not recorded, and the burnt BSQ of an invalid transaction omits prematurely spent unlock inputs.
- No non-unlock lockup spend exists in mainnet history up to the DAO state snapshot at chain height 976481. The
  bundled block history contains 196 lockups: 104 remain unspent and all 92 spent lockups were spent by formal unlock
  transactions. The interval after the previous audit, heights 971801 through 976481, contains one new `REPUTATION`
  lockup and three unlock transactions, each of which spends a `REPUTATION` lockup. Heights 963121 through 963349 immediately before mainnet activation contain one lockup, two unlock
  transactions and no other lockup spend.

## Block data integrity

The parser applies height gated consensus rules — including the activation check of this rule — to the block height
carried by the transaction itself, and it addresses the UTXO set by the transaction id and block height carried by
each output. Parsed block data must therefore be internally consistent:

- Every transaction in a block must carry the containing block's height and hash.
- Every output must carry its containing transaction's id and its containing block's height.

A block which violates this is rejected as a whole before any DAO state is mutated. The rejection is unconditional
(not height gated): every honest source of block data stamps these fields from the containing block and transaction,
so no historical block is affected. Without this, data from an untrusted block source could claim a pre-activation
height to evade height gated rules, or register an output under a foreign UTXO key and thereby replace a lockup
output entry with an ordinary spendable one.

## Invariant

From the activation height on, bond collateral can leave the locked state only through a formal unlock — which
applies the lock time and keeps the bond confiscatable until the lock time has passed — or by being burnt. Locked
collateral can never re-enter the spendable BSQ supply without the lock time having run.

## Rationale

Confiscation needs a full DAO cycle and names its target in plaintext from the proposal phase on, while a transaction
spending the lockup output confirms in one block. If a non-unlock spend recovered the collateral as ordinary BSQ, a
bond owner who did not cooperate always won the race against confiscation and did not even need to wait for a
proposal to appear; the honest exit was delayed by the lock time while the dishonest one was not. That inverts the
incentive the bond exists to create. Burning the collateral instead means a hand-built escape spend costs the owner
exactly what confiscation would.

An unlock transaction whose other inputs carry BSQ is not such an escape. The collateral itself stays locked: the
first output must carry the lockup value and no other output is BSQ, so no BSQ leaves the lock earlier and none is
created. The bond therefore must not depend on what the other inputs carry. Their BSQ is burnt, as all BSQ is which a
transaction does not assign to an output.

The lockup output has a fixed input position for two reasons. A lockup output among the later inputs of another BSQ
transaction must not turn that transaction into an unlock transaction of that lockup output. And an unlock
transaction can spend several lockup outputs under the rule, so the position must determine which bond it unlocks.
The link between a lockup output and its unlock transaction is then one comparison with the recorded input index.
Every unlock transaction in the bundled mainnet history spends the lockup output with its first input, as the wallet
builds it that way.

## Activation and Compatibility

- The rule is a DAO consensus change (hard fork 3) and activates at a fixed block height per network, following the
  same scheme as earlier DAO hard forks. Nodes which have not upgraded diverge in DAO state hash from the activation
  height on if such a transaction occurs.
- The activation heights must be set from the release schedule to lie safely after the release which ships the rule.
- The unlock input rule is a separate DAO consensus change with its own activation height per network. The height
  must not be below the hard fork 3 activation height, as the rule relies on the invalidity of a lockup spend which
  is no formal unlock transaction.
- The rule changes the DAO state for every transaction at or above its activation height whose first output one
  rule set handles as unlock output and the other does not. A node which has not upgraded diverges in DAO state hash
  from the first such transaction on. For two shapes the result of the transaction differs:
  - An unlock transaction whose other inputs carry BSQ or spend a further lockup output: invalid without the rule,
    which burns the bond. With the rule the bond is unlocked. The node which has not upgraded treats as burnt what
    the upgraded nodes treat as locked BSQ.
  - A transaction with the shape of an unlock transaction which does not spend the lockup output with its first
    input: an unlock transaction without the rule. With the rule it is invalid, which burns the bond. The node which
    has not upgraded treats as locked BSQ what the upgraded nodes treat as burnt. The wallet does not build this
    shape, and whoever builds it loses the bond on the upgraded nodes.

  In the other cases both rule sets make the transaction invalid and burn the same BSQ, for example if it also has
  an OP_RETURN. Only the data which the parser records for the first output differs, and with it the DAO state hash.
- For this rule the seed nodes are updated before the release, see the release checklist. The activation height
  must lie above the height at which the last seed node runs the rule, as a node does not parse the blocks below its
  last DAO state snapshot again after an update.
