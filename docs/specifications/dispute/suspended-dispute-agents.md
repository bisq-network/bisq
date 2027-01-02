# Suspended dispute agents

## Scope

What the node of a trader does with the mediator or the refund agent of an open Bisq v1 trade while
this agent is banned. How a ban affects the selection of agents for new trades is defined in
[`../application/security-advisory-effects.md`](../application/security-advisory-effects.md). The
application calls the refund agent the arbitrator.

## Rules

### Suspension

1. The agents of a trade are those which its contract names. An agent is suspended for a trade while
   a source of rule 1 of
   [`../application/security-advisory-effects.md`](../application/security-advisory-effects.md) bans
   the address which the trade has for it. A node is never suspended for itself: the node of a banned
   agent goes on with its own cases.
2. A ban means that the agent must not be trusted anymore, for example because somebody else may
   have its key or its computer. An agent which only retires is not banned. It stops accepting new
   trades by removing its registration, and finishes its open cases.
3. The suspension concerns the agent and not the trade. The trade is not on hold by
   [`../trade/trade-holds.md`](../trade/trade-holds.md): the traders can complete it as usual.

### What a suspension stops

| Action | Mediator suspended | Refund agent suspended |
| --- | --- | --- |
| Opening a case with the agent, which sends it the contract and the account data | Refused | Refused |
| Chat messages to the agent | Refused | Refused |
| Messages of the agent: cases of the peer, chat messages and results | Wait | Wait |
| Accepting the result of the mediation | Refused, unless the user has accepted it before | Goes on |
| Publishing the delayed payout transaction | Goes on after the lock time | Refused |
| Payment, its confirmation and the payout | Go on | Go on |

4. The node refuses these actions before it stores or sends anything, and tells the user the reason.
5. A message waits only if it is signed with the key which the trade has for the suspended agent. The
   usual checks decide about every other message, and refuse a message of somebody else.
6. The node stores a waiting message on disk and removes it from the mailbox. It does not acknowledge
   it, and it tells the user that a message waits. It keeps at most 50 messages for each trade and
   kind of agent, and drops later ones. It stores a message which arrives again only once.
7. Once the suspension has ended, the node processes the messages in the order of their arrival with
   all usual checks, and acknowledges them then. It drops a case which the peer has opened if the
   payout of the trade is published meanwhile.

### Arbitration without a mediation

8. While the mediator is suspended, the user can open an arbitration without a mediation result once
   the lock time of the delayed payout transaction is over. This also applies if a mediation has
   started before. Until then, the application names the block from which it is possible.
9. If the refund agent is suspended as well, the user can open no case. The bitcoin stay in the
   deposit until the traders complete the trade or the ban ends.

### What the user sees

10. An open trade shows which of its agents are suspended and what the user can still do. The node
    stops showing it when the payout is published.
11. If the user withdraws the answer to the security advisory which bans the agent, the arrival
    choice decides about the ban again, see rule 16 of
    [`../application/security-advisory-decisions.md`](../application/security-advisory-decisions.md).
    The suspension ends if this choice does not accept the ban and no other source bans the agent.
    A ban on the ban list of the release has no answer which could be withdrawn.

## Rationale

- Rule 2: a ban can only protect open trades if it means the same for everybody. If it were also used
  for retired agents, it would lock bitcoin without a reason.
- Rule 3: the payout of a completed trade needs only the signatures of both traders. A hold would
  take the one way out which needs no agent.
- Opening a case: it gives the agent the contract and the payment accounts of both traders, which
  cannot be taken back.
- Accepting a result: the agent alone proposes the amounts. Whoever controls it can favor one trader,
  and the first result is final, see [`mediation-payout-finality.md`](mediation-payout-finality.md).
  After the user has signed, the peer can publish the payout, so a refusal would stop nothing.
- Publishing the delayed payout transaction: it pays the bitcoin of both traders to the Burning Men,
  and only the refund agent reimburses them. Nothing brings it back if the agent does not pay. While
  the refund agent is suspended, the bitcoin is safer in the deposit, where both traders can still
  pay it out.
- Rule 5: anybody can send a message about a trade. Only the key tells who has sent it.
- Rules 6 and 7: the ban can be withdrawn, and the agent does not send its messages again. A message
  in the mailbox expires after 15 days or less, and a direct message is in no mailbox. The limit
  keeps a suspended agent from filling the disk.
- Rule 7, completed trade: a case of the peer moves a closed trade back to the open trades, see
  [`peer-opened-dispute.md`](peer-opened-dispute.md).
- Rule 8: the arbitration usually follows a mediation, as a mediation is faster and costs less. With
  a suspended mediator it is the only way to a payout against a peer who does not answer.

## Compatibility

No network message changes. The node stores the waiting messages in a file of its own, which earlier
versions do not read. The nodes of the peer and of the refund agent accept an arbitration without a
mediation, also with release 1.10.13: the refund agent checks the claim by
[`refund-claimant-authentication.md`](refund-claimant-authentication.md), and neither asks for a
mediation result.

The peer decides about the ban itself. If it does not follow the ban, it can still open a mediation,
whose messages wait at the node of the user. It can also publish the delayed payout transaction
itself after the lock time.

## Not covered

- Who reimburses the traders of a banned refund agent. The contract names one refund agent, and a
  case for another one is refused, see [`contract-dispute-agents.md`](contract-dispute-agents.md).
  The maintainers have to decide it before they ban a refund agent with open trades.
- The reimbursement after a delayed payout transaction which was published before the ban.
