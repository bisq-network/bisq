# CLI BTC amounts

## Scope

How the command line client converts a BTC amount of an option into the satoshi amount of an API
request. This covers `--amount` and `--min-amount` of `createoffer` and `--amount` of `takeoffer`. What
the daemon does with the amount of a request is not covered here.

## Rules

1. The client sends the amount which the user wrote. It does not round it and does not cut it off.
2. The client refuses a value, and sends no request with it, if the value
   - is not a decimal number, or is negative;
   - has more than 8 decimal places which are not zero, so that it is not a whole number of satoshis;
   - is 2^63 satoshis or more, which the daemon cannot read as a positive amount.
3. `takeoffer` without `--amount` takes the offer for its amount. The request carries an amount of 0 for
   that. An `--amount` which the user gives has to be above 0.

## Reasons

- The client cut off the decimal places after the eighth and let a value of 2^63 satoshis or more wrap
  around. An amount below one satoshi, such as `0.000000005`, and an amount of 2^64 satoshis became 0, and
  a take offer request with an amount of 0 takes the offer for its full amount. Other values of that size
  became an arbitrary amount.
- Rule 3: an amount of 0 has a meaning of its own in the request, so the user has to ask for it by leaving
  the option out. A zero which is written out is more likely a mistake than a request for the full amount.

## Compatibility

No message and no API definition changes. A program which talks to the API without the client still asks
for the amount of the offer with an amount of 0.

A command with a value which rules 2 and 3 refuse failed or sent another amount before. It now fails in
the client with a message which names the value.
