# API call rate limits

## Scope

How often the gRPC API of the Bisq v1 daemon runs a method for its callers, and what the daemon does with
a call above the limit. Who can reach the API is covered by [`daemon-api-access.md`](daemon-api-access.md).

## Rules

1. The daemon limits how often it runs a method of the API: a number of calls within a time window, for
   example one `takeoffer` call per minute. Not every method has a limit. Which methods have a limit by
   default is not specified here.
2. The limit of a method counts the calls of all clients together. A call is within the limit if fewer
   calls of the method than the limit allows were within the limit in the time window which ends with
   the call. A call within the limit counts whatever its method answers, for example also a `takeoffer`
   call which the node refuses.
3. The daemon answers a call above the limit with the status `PERMISSION_DENIED`. It does not run the
   method for that call, and it does not count the call. The text of the answer is the same in every
   locale of the node.
4. The daemon checks the API password of a call before the limit. A call without the right password is
   refused as [`daemon-api-access.md`](daemon-api-access.md) says. It does not reach the limit and is not
   counted.
5. A file `ratemeters.json` in the data directory of the application replaces the default limits of the
   services of the API which it names: only the limits of the file apply to the methods of such a service.
   The daemon reads the file when it starts. The `stop` method has no limit, and the file cannot give it
   one.
6. Takes are made with the method `TakeOfferByHash`, which replaces `TakeOffer`, see
   [`../offer/offer-book-offer-id.md`](../offer/offer-book-offer-id.md). If the file limits `TakeOffer`
   and not `TakeOfferByHash`, the limit of `TakeOffer` applies to `TakeOfferByHash` as well. The two
   methods count their calls separately.

## Reasons

- Rule 3: a client which is told that its call was refused relies on that, for example when it decides
  whether it repeats a `takeoffer` or a `sendbtc` call.
- Rule 3, the text: a client shows it to its user, and the locale of the machine of the daemon is not
  that of the user. The wording of the text is no rule. A client tells the case by the status.
- Rule 4: a caller without the password cannot use up the limit of a method.
- Rule 6: a file which limits takes was written for `TakeOffer`. By rule 5 it replaces the default
  limits of the service, so without rule 6 takes would have no limit after the upgrade.

## Open decisions

- `ratemeter-status-code-convention`: which status the daemon gives a call above the limit. The
  documentation of gRPC names `RESOURCE_EXHAUSTED` for a limit which is used up and says that
  `PERMISSION_DENIED` must not be used for it. The daemon has answered with `PERMISSION_DENIED` since it
  has limits, and it uses that status for nothing else, so a client can tell the case by the status. With
  `RESOURCE_EXHAUSTED` it could not, as the gRPC library answers with that status itself for a message
  which is too large. Another status changes what a client gets which reads the status. Until it is
  decided, rule 3 states the status which the daemon uses.
