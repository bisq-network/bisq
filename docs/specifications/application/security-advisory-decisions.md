# Security Advisory decisions

## Scope

This specification defines what a user decides about the [security advisories](security-advisories.md) and
which entries of the security advisories their node follows.

## Rules

### Entries and answers

1. A security advisory consists of entries:
   - a software security advisory has one entry for each stop. A stop below a version is an entry only if the
     version of the node is lower than that version, and the same stop with another version is
     another entry,
   - a trade security advisory has one entry for each trader and one for each payment account which it names by a
     field that identifies the account or its holder, such as the account number, the e-mail address
     or the name of the holder. An account named by another field is no entry, so it has no effect,
   - a node security advisory has one entry for each node in its role, for example a mediator.
2. The user accepts or rejects each entry once. A newer security advisory which contains an answered entry again
   does not ask about it again, unless rule 4 or 16 has ended the answer.
3. An answer counts only for an entry which the user has seen and which a current security advisory still
   contains. The accepted stop which goes on by rule 4 is the one exception.
4. When a newer security advisory no longer contains an entry, the node drops the answer about it. If a later
   security advisory contains the entry again, the node asks again. A node which has not received the security advisory
   without the entry keeps its answer. The node also drops the rejection of a stop without a
   version, such as the one of BSQ swaps, when a newer software security advisory arrives, and asks again if
   that security advisory contains the stop. The desktop application also informs again about an automatic
   answer to it. An accepted stop goes on.
   - Trading and the DAO can each be stopped below a version or on all versions. When a newer
     software security advisory names another version for such a stop, or changes it from one to the
     other, the node asks about the new entry. If the user has accepted the earlier stop, and the
     node has not reached its version, the stop goes on until the user has answered. The answer
     about the new stop then replaces the earlier one. A stop which the user has rejected does not
     apply meanwhile.
5. Only accepted entries apply, by an answer of the user or by the arrival choice of rule 6. An
   entry which is rejected or not answered yet does not apply, except for the stop which goes on by
   rule 4.

### Choices made in advance

6. The arrival choice says what the node does with an entry which the user has not answered:
   - pause: the entry waits for an answer, and the trades which it concerns by rule 18 pause until
     the user has answered. What a pause stops is defined in
     [`../offer/new-trade-stops.md`](../offer/new-trade-stops.md),
   - accept automatically: the entry applies,
   - reject automatically: the entry does not apply.

   Until the user has chosen, the node pauses. The node does not store an automatic answer. It
   follows from the choice, so another choice changes it at once. An answer which the user has given
   about an entry counts before the choice. An automatic rejection does not end a stop which goes on
   by rule 4.
7. With the option `--onNotice=pause|accept|reject`, the operator sets the arrival choice for the
   run. The option overrides the stored choice and does not change it. The daemon does not start
   without the option, and the error names it and its values. Seed nodes and other nodes which do
   not trade need no choice.
8. The ban list choice says whether the node refuses trades with the traders, offers and payment
   accounts on the ban list of the release. Until the user has chosen, it does.
9. The ban list and the accepted entries of a trade security advisory also halt open trades with a trader who is
   banned, see rule 7 of [`security-advisory-effects.md`](security-advisory-effects.md). The windows which ask for the ban
   list choice and about a trade security advisory say so.
10. The node stores the choices and answers together with the security advisories, so that both are loaded before
    the node connects to other nodes.

### Asking the user

11. The desktop application asks every user for the arrival choice and the ban list choice in one
    window at its first start. It does not ask for the arrival choice if the option of rule 7 is
    set.
12. No answer is preselected for a choice or a security advisory which the user has not answered yet, and the
    user can save only when every question in the window is answered. The user cannot postpone the
    choices, but the window offers to shut down the application instead. Then the defaults of
    rules 6 and 8 apply and the next start asks again.
13. The desktop application shows the newest security advisory, by its date, which has pending entries, in one
    window at a time. The window has a fixed text for the type of the security advisory, names the date of the
    security advisory and the public key which has signed it, and lists the addresses of a node security advisory. It says
    which trades the question pauses. Of a stop which goes on by rule 4 it says that the stop stays
    in force until the answer and that a rejection ends it. The user accepts or rejects all pending
    entries of the security advisory together. The next older security advisory follows when the user has answered or
    postponed the newest one. If a newer security advisory arrives or replaces the security advisory while its window is
    open, the window closes without an answer, and the newest security advisory is shown. A postponed security advisory
    comes back after a restart, when the security advisory has a new entry, when one of its entries waits again
    after it was answered or withdrawn, or when the user opens the choices in Settings/General.

    An entry with an automatic answer waits for none. The desktop application informs about it once,
    after the questions, in a window which says that the application follows the security advisory or does not
    follow it because of the arrival choice, and which asks nothing. If the signers withdraw an
    entry and later add it again, the application informs the user again, even if the first window
    was still open when the entry returned.

    The desktop window names the key which has signed by its whole fingerprint, in groups of four
    characters on a line of its own. Its copy button copies the fingerprint without the spaces.

    The window of a node security advisory, also the one which only informs about an accepted security advisory, says that
    a restart is needed for a seed node or Bitcoin node which it names. So does the log of rule 17.
14. The window of a trade security advisory says only that accounts of traders were banned for trade violations,
    usually a chargeback or a scam attempt. It names neither the traders nor their accounts.
15. A rejection, and the arrival choice to reject automatically, show that the support of the
    maintainers may be reduced. The application promises no refund. The arrival choice to accept
    automatically says that a ban can halt an open trade until an arbitrator has decided.
16. The user can change the choices of rules 6 and 8 at any time in Settings/General. There they can
    also withdraw their answers. The arrival choice then decides about every entry of the current
    security advisories as if it had just arrived. Node bans which the config file contained at the start can
    stay longer, see rule 9 of [security-advisory-effects.md](security-advisory-effects.md).

    Settings/General also opens a window with the active security advisories, the newest one first.
    These are the held ones of which at least one field is set, also a stop below a version which the
    node has reached. The window says that such a stop does not affect this version. It shows what
    each one recommends, whether the node follows its entries or waits for an answer, its date and
    the key which has signed it. It names no traders or accounts (rule 14). If there is none, the
    window says so. It also says if the node has not yet applied the data which other nodes send at
    the start.
17. A node without the desktop application logs the entries which wait for an answer, those of a
    trade security advisory only as their number per kind. With them it logs which trades they pause and which
    stops go on by rule 4. It also logs the entries with an automatic answer and this answer. Its
    operator gets the security advisories with waiting entries, the newest one first, and the choices with the
    API, answers all waiting entries of a security advisory together, sets the ban list choice of rule 8 and
    withdraws the answers as in rule 16. The API also says which trades the waiting entries pause
    and which of them is a stop that goes on by rule 4. The log and the API name the date of each
    security advisory and the public key which has signed it. An answer names the security advisory by an ID which the
    node derives from its content and its waiting entries, and the node refuses it if the security advisory has
    been replaced or other entries wait since, or if it does not say whether the entries are
    accepted. As in rule 14, the API names no traders or accounts of a trade security advisory. The command
    line client `bisq-cli` has a command for each of these functions. It sends an answer or a ban
    list choice only if the operator has written `true` or `false`.

### Which trades pause

18. An entry which waits for an answer pauses these trades of the node, as maker and as taker. New
    ones stop, see [`../offer/new-trade-stops.md`](../offer/new-trade-stops.md). Running ones are on
    hold, and running BSQ swaps fail, see [`../trade/trade-holds.md`](../trade/trade-holds.md):

    | Entry | Paused trades |
    | --- | --- |
    | Trading on all versions, trading below a version, trader, payment account, API, DAO, DAO below a version, mediator, refund agent | all |
    | BSQ swaps | BSQ swaps |
    | Auto-confirmation | trades with XMR, for the buyer and the seller, while XMR auto-confirmation is enabled in Settings/Trading |
    | Seed node, Bitcoin node, price relay node | none |

    The pause of an entry about the auto-confirmation begins and ends also when the user turns the
    auto-confirmation on or off.

## Reasons

- Rule 1, versions: a stop which does not concern the version of the node would ask the user about
  nothing.
- Rule 1, accounts: the window shows no details of the entries (rule 14), so the user must be able to
  rely on each entry concerning one account or its holder.
- Rule 2: the signers sign the same entries again before a security advisory leaves the P2P network.
- Rule 3: a newer security advisory can arrive while the user reads the older one.
- Rule 4: the signers can add an entry again for another reason. A stop without a version does not
  show that it is for another reason, and a node which was offline in between, or did not receive a
  security advisory, does not know that the stop had ended. So its rejection counts only for the security advisory about
  which the user was asked. An accepted stop goes on, as the protection must not end while a question
  waits.
- Rule 4, versions: the signers change the version of a stop when the release with the correction
  gets another number or a later release is needed. They change a stop on all versions to one below a
  version when that release is available. The user has agreed to stop, so the stop must not end
  because the question about the new one waits. The new stop is still a new entry: the window names
  it, and the user may reject it.
- Rule 6: a user who is away cannot answer, while their node answers take requests on its own. A
  security advisory tells everyone that there is a risk. The user decides in advance whether their node pauses
  until they are back or follows or ignores the security advisory. The default lets no decision be made without
  the user.
- Rule 18: a pause costs the user trades, so an entry pauses only the trades which its problem can
  harm. The mediator and the refund agent of a trade are selected at its start and decide about its
  funds.
- Rule 18, nodes: an accepted seed node or Bitcoin node is avoided only from the next start, so a
  pause until the answer would not avoid it.
- Rule 18, price relay nodes: a wrong price concerns every offer with a market-based price, so a
  pause would cost many trades. The accepted risk is that such an offer is taken at a wrong price
  while the entry waits. The maker accepts a price of the taker which differs by up to 1 percent
  from its own, so this harms a user whose own node got the wrong price. A trigger price of the
  offer limits it only if the price of the node itself passes the trigger.
- Rule 6, storage: a stored automatic answer would look like one which the user has given, and would
  stay when the user changes the choice.
- Rule 7: nobody sees a question of a node without the desktop application, so its operator decides
  before the node can trade. As the option is set at each start, the API does not change this
  choice.
- Rule 8: the default keeps the protection which the network filter gave so far. The user can reject
  it, but the support of the maintainers may then be reduced.
- Rule 11: a security advisory can arrive at any time, also during a trade of a user who has no open offers. So
  every user makes the choice before the first security advisory.
- Rule 12: a preselected answer would let users accept or reject without reading the question.
- Rule 13: one answer for all entries of a security advisory keeps the friction low, as the security advisories exist mainly
  to make the decision one of the user. The newest security advisory is the most relevant one. An older security advisory
  of another type still needs an answer, as its entries otherwise keep new trades paused (rule 6).
  With the public key, a user can check who stands behind the security advisory. The window shows its whole
  fingerprint, as anyone can create a key whose fingerprint ends with given characters, and on one line, as a
  fingerprint which is broken into two lines is hard to compare.
- Rule 14: details about the traders and the reasons for their bans would publish data about other
  users. The user decides about the kind of violation, not about a person.
- Rule 16: a user can answer by mistake, or learn later that a security advisory was signed with a stolen key.
- Rule 16, active security advisories: after an answer no window shows the security advisory again, so
  the user could not check what their node follows and why.
- Rule 17, the ID: a newer security advisory can arrive between the request of the operator and the answer, or
  another client can withdraw the answers, so that more entries of the same security advisory wait.
  The operator must not answer entries which they have not seen. The date of a security advisory is not enough,
  as two security advisories can have the same date.
