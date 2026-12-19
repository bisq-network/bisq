# BTC Fee Receiver Routing Spec

Date: 2026-12-15

## Status

This spec describes who receives trade fees in BTC when the release lists receivers besides the Burning Men. It extends
the Burning Man BTC-fee receiver selection described in `docs/burningman/Burningman-specification.md`.

Up to v1.10.13 the signed network `Filter` provided these receivers. Its holders could redirect the trade fees of all
users at any time. The list is now part of the source code, so each change of it is public and needs a release.

## Scope

This routing applies only to normal BTC trade fees. It is not used for delayed payout transaction receiver selection,
which remains deterministic and trade-protocol-sensitive.

The relevant implementation classes are:

- `bisq.core.dao.burningman.BtcFeeReceiverList`
- `bisq.core.dao.burningman.BtcFeeReceiverService`
- `bisq.core.provider.mempool.MempoolService`

## Receiver List

Each network has its own resource, for mainnet `core/src/main/resources/btcfeereceivers/btc_mainnet.btcfeereceivers`. It
has two entries, both comma-separated lists:

- `receivers`: who receives trade fees, with the share of each. Without an entry the Burning Men receive all trade fees.
- `formerReceivers`: plain addresses which received trade fees before. They get no fees any more, but remain known to the
  check of fee transactions. An offer can stay open for months, and its fee transaction stays valid.

When a receiver is removed from `receivers`, add its address without the fraction to `formerReceivers`.

Each address of both lists must be valid for the network and spelled as block explorers report it, thus Bech32 addresses
in lower case: the check of fee transactions compares strings.

## Entry Format

Each entry of `receivers` can contain one or more receiver specifications.

Supported forms:

- weighted receiver: `address#fraction`
- multiple weighted receivers in one entry: `address1#0.2;address2#0.3`
- plain address: `address`

Entries are split on semicolons after the list has been read. Empty semicolon segments are ignored.

Weighted and plain entries must not be mixed. A list containing both `address#fraction` and `address` entries is invalid.

## Weighted Fractions

Weighted fractions are decimal probabilities.

Requirements:

- `0.0001 <= fraction <= 1`, in steps of `0.0001`
- total weighted fraction sum must be `<= 1.0`
- address part must not be empty
- fraction part must be a decimal value

The lower bound comes from the existing 10,000-point receiver-selection ceiling. One selection point is 0.01%, so a
fraction below `0.0001` would round down to zero probability and is rejected. A finer fraction such as `0.12345` is
rejected as well, not rounded.

## Selection Algorithm

Selection uses `10_000` total weight points.

For weighted receivers:

```text
receiverWeight = fraction * 10000
remainingBurningManWeight = 10000 - sum(receiverWeights)
```

The listed receivers are added first with their explicit weights. The remaining weight is then delegated to
Burning Man receiver selection. The Burning Man remainder uses the latest enforceable local Burning Man address list:
candidates whose receiver address is outside the list are skipped, and the address list's legacy Burning Man address gets
the fallback weight for filtered, rounded, capped, or missing Burning Man receiver share.

For the Burning Man remainder:

```text
candidateWeight = floor(cappedBurnAmountShare * remainingBurningManWeight)
```

If active Burning Man candidates do not fill the whole remainder because of address-list filtering, rounding, caps, or
missing receiver addresses, the gap is assigned to the legacy Burning Man address. If there are no active Burning Man
candidates after filtering, the whole remainder is assigned to the legacy Burning Man address.

The final receiver is selected with the existing weighted random selector over the combined weights of the listed
receivers and the Burning Men.

## Example

Value of `receivers`:

```text
address1#0.2;address2#0.3
```

Allocated weights:

- `address1`: `2_000` points, 20% total probability
- `address2`: `3_000` points, 30% total probability
- Burning Man receivers: `5_000` points, 50% total probability

If a Burning Man has a `10%` capped burn amount share, that candidate receives:

```text
floor(0.10 * 5000) = 500
```

That is 5% total receiver probability.

## Plain Address Mode

If all entries are plain addresses with no `#`:

- all listed addresses participate with equal relative weight;
- Burning Man receivers are not used for that selection;
- the listed receivers therefore cover 100% of the selection probability.

Example:

```text
address1,address2
```

This gives `address1` and `address2` equal probability.

## Failure Handling

An invalid list is an error of the release. The application does not start with it, and a test checks the list of mainnet.

## Mempool Validation

For both maker and taker BTC fee transactions, the first output must pay a known BTC fee receiver. This requirement
applies regardless of the claimed offer-creation height, the transaction's confirmation height, or whether the
transaction is confirmed. In particular, heights below 599,999 do not exempt unknown recipients from validation:
an offer's advertised height is controlled by its maker and must not authorize an arbitrary fee destination.

BTC fee transaction mempool validation accepts the addresses of `receivers` and `formerReceivers`, every donation address
of the DAO, every Burning Man who has burned BSQ, and the legacy address of the latest current-network Burning Man address
list.

Historical transactions to known receivers remain eligible. Height-based fee-rate selection and fee-amount tolerances
are separate from receiver authorization.

## Compatibility

Nodes up to v1.10.13 read the receivers from the filter field `btc_fee_receiver_addresses` (number 20), in the same format.
Later versions ignore it. The filter window has no input for the field. A filter published with it carries the receivers
of the release, so that earlier versions pay and accept the same receivers as later ones.

Each version accepts only its own receivers in the check of fee transactions. Until such a filter is published, or the
update is enforced for trading, the list of the release must therefore name the same receivers as the filter: otherwise
nodes of earlier and later versions refuse the offers of each other which paid a receiver that only one of them knows.
For the same reason, the versions before a later release which adds a receiver refuse the offers which paid it, until
that update is enforced for trading.
