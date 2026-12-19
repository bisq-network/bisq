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
   - a trade notice has one entry for each trader and one for each payment account,
   - a node notice has one entry for each node in its role, for example a mediator.
2. The user accepts or rejects each entry once. A newer notice which contains an answered entry again
   does not ask about it again, unless rule 4 has ended the answer.
3. An answer counts only for an entry which the user has seen and which a current notice still
   contains. The accepted stop below a version of rule 4 is the one exception.
4. When a newer notice no longer contains an entry, the node drops the answer about it. If a later
   notice contains the entry again, the node asks again. A node which has not received the notice
   without the entry keeps its answer. The node also drops the rejection of a stop
   without a version, such as the one of BSQ swaps, when a newer software notice arrives, and asks
   again if that notice contains the stop. An accepted stop goes on.
   - When a newer software notice names another version for a stop below a version, the node asks
     about the new entry. If the user has accepted the stop with the earlier version, and the node
     is still below that version, the stop goes on until the user has answered. The answer about the
     new version then replaces the earlier one. A stop which the user has rejected does not apply
     meanwhile.
5. Only accepted entries apply. An entry which the user has rejected or not answered yet does not
   apply, except for the stop which goes on by rule 4.

### Choices made in advance

6. The away choice says what the node does while an entry waits for an answer: it pauses new trades
   until the user has answered, or it carries on. Until the user has chosen, it pauses. What a pause
   stops is defined in [`../offer/new-trade-stops.md`](../offer/new-trade-stops.md).
7. With the option `--pauseUntilNoticeAnswered`, the operator sets the away choice for the run. The
   option overrides the stored choice and does not change it.
8. The ban list choice says whether the node refuses trades with the traders, offers and payment
   accounts on the ban list of the release. Until the user has chosen, it does.
9. The halt choice says whether the node halts its open trades with a trader who is banned. Until the
   user has chosen, it does. Which trades it concerns is defined in
   [`notice-effects.md`](notice-effects.md).
10. The node stores the choices and answers together with the notices, so that both are loaded before
    the node connects to other nodes.

## Reasons

- Rule 1, versions: a stop which does not concern the version of the node would ask the user about
  nothing.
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
  notice tells everyone that there is a risk. The user decides in advance whether this costs them
  trades or exposes them to the risk. Pausing is the default, as security comes first.
- Rules 8 and 9: the defaults keep the protection which the network filter gave so far. The user can
  reject it, but the support of the maintainers may then be reduced.
