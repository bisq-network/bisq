# Notice decisions

## Scope

This specification defines what a user decides about the [signed notices](signed-notices.md) and
which entries of the notices their node follows.

## Rules

### Entries and answers

1. A notice consists of entries:
   - a software notice has one entry for each stop. A stop below a version is an entry only if the
     version of the node is lower than that version, and the same stop with another version is
     another entry,
   - a trade notice has one entry for each trader and one for each payment account which it names by a
     field that identifies the account or its holder, such as the account number, the e-mail address
     or the name of the holder. An account named by another field is no entry, so it has no effect,
   - a node notice has one entry for each node in its role, for example a mediator.
2. The user accepts or rejects each entry once. A newer notice which contains an answered entry again
   does not ask about it again, unless rule 4 ends the answer or the user withdraws their answers.
3. An answer counts only for an entry which the user has seen and which a current notice still
   contains. The accepted stop below a version of rule 4 is the one exception.
4. When a newer notice no longer contains an entry, the node drops the answer about it. If a later
   notice contains the entry again, the node asks again. A node which has not received the notice
   without the entry keeps its answer. The node also drops the rejection of a stop without a
   version, such as the one of BSQ swaps, when a newer software notice arrives, and asks again if
   that notice contains the stop. The desktop application also informs again about an automatic
   answer to it. An accepted stop goes on.
   - When a newer software notice names another version for a stop below a version, the node asks
     about the new entry. If the user has accepted the stop with the earlier version, and the node
     is still below that version, the stop goes on until the user has answered. The answer about the
     new version then replaces the earlier one. A stop which the user has rejected does not apply
     meanwhile.
5. Only accepted entries apply, by an answer of the user or by the arrival choice of rule 6. An
   entry which is rejected or not answered yet does not apply, except for the stop which goes on by
   rule 4.

### Choices made in advance

6. The arrival choice says what the node does with an entry which the user has not answered:
   - pause: the entry waits for an answer, and the trades which it concerns by rule 10 pause until
     the user has answered,
   - accept automatically: the entry applies,
   - reject automatically: the entry does not apply.

   Until the user has chosen, the node pauses. The node does not store an automatic answer. It
   follows from the choice, so another choice changes it at once. An answer which the user has given
   about an entry counts before the choice. An automatic rejection does not end a stop which goes on
   by rule 4.
7. With the option `--onNotice=pause|accept|reject`, the operator sets the arrival choice for the
   run. The option overrides the stored choice and does not change it.
8. The ban list choice says whether the node refuses trades with the traders, offers and payment
   accounts on the ban list of the release. Until the user has chosen, it does.
9. The node stores the choices and answers together with the notices, so that both are loaded before
   the node connects to other nodes.

### Which trades pause

10. An entry which waits for an answer pauses these trades of the node, as maker and as taker. New
    ones stop, see [`../offer/new-trade-stops.md`](../offer/new-trade-stops.md). Running ones are on
    hold, and running BSQ swaps fail, see [`../trade/trade-holds.md`](../trade/trade-holds.md):

    | Entry | Paused trades |
    | --- | --- |
    | Trading below a version, trader, payment account, API, DAO, DAO below a version, mediator, refund agent | all |
    | BSQ swaps | BSQ swaps |
    | Auto-confirmation | trades with XMR, for the buyer and the seller, while the user has turned the auto-confirmation of XMR on in the settings |
    | Seed node, Bitcoin node, price relay node | none |

    The pause of an entry about the auto-confirmation begins and ends also when the user turns the
    auto-confirmation on or off.

## Reasons

- Rule 1, versions: a stop which does not concern the version of the node would ask the user about
  nothing.
- Rule 1, accounts: the user must be able to rely on each entry concerning one account or its holder.
- Rule 2: the signers sign the same entries again before a notice leaves the P2P network.
- Rule 3: a newer notice can arrive while the user reads the older one.
- Rule 4: the signers can add an entry again for another reason. A stop without a version does not
  show that it is for another reason, and a node which was offline in between, or did not receive a
  notice, does not know that the stop had ended. So its rejection counts only for the notice about
  which the user was asked. An accepted stop goes on, as the protection must not end while a question
  waits.
- Rule 4, versions: the signers change the version of a stop when the release with the correction
  gets another number or a later release is needed. The user has agreed to stop until they have
  updated, so the stop must not end because the question about the new version waits. The new
  version is still a new entry, and the user may reject the longer stop.
- Rule 6: a user who is away cannot answer, while their node answers take requests on its own. A
  notice tells everyone that there is a risk. The user decides in advance whether their node pauses
  until they are back or follows or ignores the notice. The default lets no decision be made without
  the user.
- Rule 6, storage: a stored automatic answer would look like one which the user has given, and would
  stay when the user changes the choice.
- Rule 8: the default keeps the protection which the network filter gave so far. The user can reject
  it, but the support of the maintainers may then be reduced.
- Rule 10: a pause costs the user trades, so an entry pauses only the trades which its problem can
  harm. The mediator and the refund agent of a trade are selected at its start and decide about its
  funds.
- Rule 10, nodes: an accepted seed node or Bitcoin node is avoided only from the next start, so a
  pause until the answer would not avoid it.
- Rule 10, price relay nodes: a wrong price concerns every offer with a market-based price, so a
  pause would cost many trades. The accepted risk is that such an offer is taken at a wrong price
  while the entry waits. The maker accepts a price of the taker which differs by up to 1 percent
  from its own, so this harms a user whose own node got the wrong price. A trigger price of the
  offer limits it only if the price of the node itself passes the trigger.
