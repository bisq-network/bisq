## API overview

Starting with v1.9.0 you can use pre-built versions of the Bisq cli (bisq-cli-v1.9.11.zip) and Bisq daemon (
bisq-daemon-v1.9.11.zip) to use Bisq without touching the user interface.

Just download the archives and extract them locally. You have to run the daemon to access the local Bisq daemon API
endpoints.

To run daemon.jar on Mainnet:

`$ java -jar daemon.jar --apiPassword=becareful --onNotice=pause`

The daemon does not start without `--apiPassword` and `--onNotice`. It also does not start before you accepted the terms and
conditions of Bisq: at the first start it prints them and shuts down. Read them, and if you accept them, start once
with

`$ java -jar daemon.jar --apiPassword=becareful --onNotice=pause --acceptTerms=true`

The daemon stores the acceptance, so later starts do not need the option. Do not keep the option in a start script,
or you also accept later versions of the terms without seeing them. The API listens on `127.0.0.1` and `::1` only. `--apiHost` sets another
address, but the API has no TLS, so the password and all calls then cross the network in clear text. To use the API
from another host, prefer an SSH tunnel to the loopback address.

`--onNotice` says what the daemon does when the maintainers publish a security advisory about a security problem or about banned
traders, as nobody sees a question of a daemon:

- `pause`: it pauses trading until you have answered the security advisory.
- `accept`: it follows the security advisory. If the security advisory bans a trader you trade with, your bitcoin in the trade stay locked
  until an arbitrator has decided about the trade.
- `reject`: it does not follow the security advisory. The support of the maintainers may then be reduced for you.

The daemon logs each security advisory. With the Bisq cli, `getnotices` shows the security advisories which wait for an answer and which trades
are paused. `answernotice` accepts or rejects one of them, `withdrawnoticeanswers` withdraws your answers, and
`setbanlistchoice` decides about the ban list of the release (which the output calls the trading exclusion list).

For the rules, see the [specification](specifications/application/security-advisory-decisions.md).

If you just want to control your headless daemon within your terminal you have to run the Bisq cli as well.
Again just download the bisq-cli archive and extract it locally.
To call getversion from cli.jar

`$ java -jar cli.jar --password=becareful getversion`

You can use the Bisq API to access local Bisq daemon API endpoints, which provide a subset of the Bisq Desktop
application's feature set: check balances, transfer BTC and BSQ, create payment accounts, view offers, create and take
offers, and execute trades.

The Bisq API is based on the gRPC framework, and any supported gRPC language binding can be used to call Bisq API
endpoints.

To take an offer, a client names it by its ID and its payload hash, both from the listing of the offer:
`--offer-id` and `--offer-hash` of the CLI, the column "Offer Hash" of its offer tables, or the fields
`offer_id` and `offer_payload_hash` of a request of the gRPC method `Trades.TakeOfferByHash`. The
daemon refuses the older method `Trades.TakeOffer`, which names the offer by its ID only, with
`FAILED_PRECONDITION`. A daemon of an older version answers `Trades.TakeOfferByHash` with `UNIMPLEMENTED`,
so a client and the daemon have to be upgraded together.

You'll find in-depth documentation and examples under following link: https://bisq-network.github.io/slate/#introduction

Bisq gRPC API reference documentation example source code is hosted on GitHub
at https://github.com/bisq-network/bisq-api-reference. Java and Python developers interested in bot development may find
this Intellij project useful for running the existing examples, and writing their own bots.

For additional developer support please join Development - Bisq v1 on Matrix.
