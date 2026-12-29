/*
 * This file is part of Bisq.
 *
 * Bisq is free software: you can redistribute it and/or modify it
 * under the terms of the GNU Affero General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or (at
 * your option) any later version.
 *
 * Bisq is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or
 * FITNESS FOR A PARTICULAR PURPOSE. See the GNU Affero General Public
 * License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with Bisq. If not, see <http://www.gnu.org/licenses/>.
 */

package bisq.cli;

import bisq.proto.grpc.AverageBsqTradePrice;
import bisq.proto.grpc.OfferInfo;
import bisq.proto.grpc.TradeInfo;

import io.grpc.StatusRuntimeException;

import joptsimple.OptionParser;
import joptsimple.OptionSet;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.PrintStream;
import java.io.PrintWriter;

import java.util.Date;
import java.util.List;
import java.util.Locale;

import lombok.extern.slf4j.Slf4j;

import static bisq.cli.CurrencyFormat.formatInternalFiatPrice;
import static bisq.cli.CurrencyFormat.formatTxFeeRateInfo;
import static bisq.cli.CurrencyFormat.toSatoshis;
import static bisq.cli.Method.*;
import static bisq.cli.opts.OptLabel.*;
import static bisq.cli.table.builder.TableType.*;
import static bisq.proto.grpc.GetOfferCategoryReply.OfferCategory.BSQ_SWAP;
import static bisq.proto.grpc.GetTradesRequest.Category.CLOSED;
import static bisq.proto.grpc.GetTradesRequest.Category.OPEN;
import static io.grpc.Status.Code.UNIMPLEMENTED;
import static java.lang.String.format;
import static java.lang.System.err;
import static java.lang.System.exit;
import static java.lang.System.out;



import bisq.cli.opts.AcceptOptionParser;
import bisq.cli.opts.AnswerSecurityAdvisoryOptionParser;
import bisq.cli.opts.ArgumentList;
import bisq.cli.opts.CancelOfferOptionParser;
import bisq.cli.opts.CreateCryptoCurrencyPaymentAcctOptionParser;
import bisq.cli.opts.CreateOfferOptionParser;
import bisq.cli.opts.DaoCommandOptionParser;
import bisq.cli.opts.CreatePaymentAcctOptionParser;
import bisq.cli.opts.EditOfferOptionParser;
import bisq.cli.opts.GetAddressBalanceOptionParser;
import bisq.cli.opts.GetAvgBsqPriceOptionParser;
import bisq.cli.opts.GetBTCMarketPriceOptionParser;
import bisq.cli.opts.GetBalanceOptionParser;
import bisq.cli.opts.GetFundingAddressesOptionParser;
import bisq.cli.opts.GetOfferOptionParser;
import bisq.cli.opts.GetOffersOptionParser;
import bisq.cli.opts.GetPaymentAcctFormOptionParser;
import bisq.cli.opts.GetTradeOptionParser;
import bisq.cli.opts.GetTradesOptionParser;
import bisq.cli.opts.GetTransactionOptionParser;
import bisq.cli.opts.GetTransactionsOptionParser;
import bisq.cli.opts.OfferIdOptionParser;
import bisq.cli.opts.RegisterDisputeAgentOptionParser;
import bisq.cli.opts.RemoveWalletPasswordOptionParser;
import bisq.cli.opts.SendBsqOptionParser;
import bisq.cli.opts.SendBtcOptionParser;
import bisq.cli.opts.SetTxFeeRateOptionParser;
import bisq.cli.opts.SetWalletPasswordOptionParser;
import bisq.cli.opts.SimpleMethodOptionParser;
import bisq.cli.opts.TakeBsqSwapOfferOptionParser;
import bisq.cli.opts.TakeOfferOptionParser;
import bisq.cli.opts.TakeOfferSelectionOptionParser;
import bisq.cli.opts.UnlockWalletOptionParser;
import bisq.cli.opts.VerifyBsqSentToAddressOptionParser;
import bisq.cli.opts.WithdrawFundsOptionParser;
import bisq.cli.table.builder.TableBuilder;

/**
 * A command-line client for the Bisq gRPC API.
 */
@Slf4j
public class CliMain {

    public static void main(String[] args) {
        try {
            run(args);
        } catch (Throwable t) {
            err.println("Error: " + t.getMessage());
            exit(1);
        }
    }

    public static void run(String[] args) {
        var parser = new OptionParser();

        var helpOpt = parser.accepts(OPT_HELP, "Print this help text")
                .forHelp();

        // The daemon listens on 127.0.0.1 by default. The CLI sends the password to whichever process accepts the
        // connection, and the name localhost can resolve to ::1, where another local process can listen.
        var hostOpt = parser.accepts(OPT_HOST, "rpc server hostname or ip")
                .withRequiredArg()
                .defaultsTo("127.0.0.1");

        var portOpt = parser.accepts(OPT_PORT, "rpc server port")
                .withRequiredArg()
                .ofType(Integer.class)
                .defaultsTo(9998);

        var passwordOpt = parser.accepts(OPT_PASSWORD, "rpc server password")
                .withRequiredArg();

        // Parse the CLI opts host, port, password, method name, and help.  The help opt
        // may indicate the user is asking for method level help, and will be excluded
        // from the parsed options if a method opt is present in String[] args.
        OptionSet options = parser.parse(new ArgumentList(args).getCLIArguments());
        @SuppressWarnings("unchecked")
        var nonOptionArgs = (List<String>) options.nonOptionArguments();

        // If neither the help opt nor a method name is present, print CLI level help
        // to stderr and throw an exception.
        if (!options.has(helpOpt) && nonOptionArgs.isEmpty()) {
            printHelp(parser, err);
            throw new IllegalArgumentException("no method specified");
        }

        // If the help opt is present, but not a method name, print CLI level help
        // to stdout.
        if (options.has(helpOpt) && nonOptionArgs.isEmpty()) {
            printHelp(parser, out);
            return;
        }

        var host = options.valueOf(hostOpt);
        var port = options.valueOf(portOpt);
        var password = options.valueOf(passwordOpt);
        if (password == null)
            throw new IllegalArgumentException("missing required 'password' option");

        var methodName = nonOptionArgs.get(0);
        Method method;
        try {
            method = getMethodFromCmd(methodName);
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException(format("'%s' is not a supported method", methodName));
        }

        GrpcClient client = new GrpcClient(host, port, password);
        try {
            switch (method) {
                case getversion: {
                    if (new SimpleMethodOptionParser(args).parse().isForHelp()) {
                        out.println(client.getMethodHelp(method));
                        return;
                    }
                    var version = client.getVersion();
                    out.println(version);
                    return;
                }
                case getnetwork: {
                    if (new SimpleMethodOptionParser(args).parse().isForHelp()) {
                        out.println(client.getMethodHelp(method));
                        return;
                    }
                    var network = client.getNetwork();
                    out.println(network);
                    return;
                }
                case getdaostatus: {
                    if (new SimpleMethodOptionParser(args).parse().isForHelp()) {
                        out.println(client.getMethodHelp(method));
                        return;
                    }
                    out.println(client.getDaoStatus());
                    return;
                }
                case getbalance: {
                    var opts = new GetBalanceOptionParser(args).parse();
                    if (opts.isForHelp()) {
                        out.println(client.getMethodHelp(method));
                        return;
                    }
                    var currencyCode = opts.getCurrencyCode();
                    var balances = client.getBalances(currencyCode);
                    switch (currencyCode.toUpperCase(Locale.ROOT)) {
                        case "BSQ":
                            new TableBuilder(BSQ_BALANCE_TBL, balances.getBsq()).build().print(out);
                            break;
                        case "BTC":
                            new TableBuilder(BTC_BALANCE_TBL, balances.getBtc()).build().print(out);
                            break;
                        case "":
                        default: {
                            out.println("BTC");
                            new TableBuilder(BTC_BALANCE_TBL, balances.getBtc()).build().print(out);
                            out.println("BSQ");
                            new TableBuilder(BSQ_BALANCE_TBL, balances.getBsq()).build().print(out);
                            break;
                        }
                    }
                    return;
                }
                case getaddressbalance: {
                    var opts = new GetAddressBalanceOptionParser(args).parse();
                    if (opts.isForHelp()) {
                        out.println(client.getMethodHelp(method));
                        return;
                    }
                    var address = opts.getAddress();
                    var addressBalance = client.getAddressBalance(address);
                    new TableBuilder(ADDRESS_BALANCE_TBL, addressBalance).build().print(out);
                    return;
                }
                case getavgbsqprice: {
                    var opts = new GetAvgBsqPriceOptionParser(args).parse();
                    if (opts.isForHelp()) {
                        out.println(client.getMethodHelp(method));
                        return;
                    }
                    var days = opts.getDays();
                    AverageBsqTradePrice price = client.getAverageBsqTradePrice(days);
                    out.println(format("avg %d day btc price: %s    avg %d day usd price: %s",
                            days,
                            price.getBtcPrice(),
                            days,
                            price.getUsdPrice()));
                    return;
                }
                case getbtcprice: {
                    var opts = new GetBTCMarketPriceOptionParser(args).parse();
                    if (opts.isForHelp()) {
                        out.println(client.getMethodHelp(method));
                        return;
                    }
                    var currencyCode = opts.getCurrencyCode();
                    var price = client.getBtcPrice(currencyCode);
                    out.println(formatInternalFiatPrice(price));
                    return;
                }
                case getfundingaddresses: {
                    var opts = new GetFundingAddressesOptionParser(args).parse();
                    if (opts.isForHelp()) {
                        out.println(client.getMethodHelp(method));
                        return;
                    }
                    var onlyFunded = opts.getIsOnlyFunded();

                    var fundingAddresses = client.getFundingAddresses(onlyFunded);
                    new TableBuilder(ADDRESS_BALANCE_TBL, fundingAddresses).build().print(out);
                    return;
                }
                case getunusedbsqaddress: {
                    if (new SimpleMethodOptionParser(args).parse().isForHelp()) {
                        out.println(client.getMethodHelp(method));
                        return;
                    }
                    var address = client.getUnusedBsqAddress();
                    out.println(address);
                    return;
                }
                case sendbsq: {
                    var opts = new SendBsqOptionParser(args).parse();
                    if (opts.isForHelp()) {
                        out.println(client.getMethodHelp(method));
                        return;
                    }
                    var address = opts.getAddress();
                    var amount = opts.getAmount();
                    verifyStringIsValidDecimal(OPT_AMOUNT, amount);

                    var txFeeRate = opts.getFeeRate();
                    if (!txFeeRate.isEmpty())
                        verifyStringIsValidLong(OPT_TX_FEE_RATE, txFeeRate);

                    var txInfo = client.sendBsq(address, amount, txFeeRate);
                    out.printf("%s bsq sent to %s in tx %s%n",
                            amount,
                            address,
                            txInfo.getTxId());
                    return;
                }
                case sendbtc: {
                    var opts = new SendBtcOptionParser(args).parse();
                    if (opts.isForHelp()) {
                        out.println(client.getMethodHelp(method));
                        return;
                    }
                    var address = opts.getAddress();
                    var amount = opts.getAmount();
                    verifyStringIsValidDecimal(OPT_AMOUNT, amount);

                    var txFeeRate = opts.getFeeRate();
                    if (!txFeeRate.isEmpty())
                        verifyStringIsValidLong(OPT_TX_FEE_RATE, txFeeRate);

                    var memo = opts.getMemo();

                    var txInfo = client.sendBtc(address, amount, txFeeRate, memo);
                    out.printf("%s btc sent to %s in tx %s%n",
                            amount,
                            address,
                            txInfo.getTxId());
                    return;
                }
                case verifybsqsenttoaddress: {
                    var opts = new VerifyBsqSentToAddressOptionParser(args).parse();
                    if (opts.isForHelp()) {
                        out.println(client.getMethodHelp(method));
                        return;
                    }
                    var address = opts.getAddress();
                    var amount = opts.getAmount();
                    verifyStringIsValidDecimal(OPT_AMOUNT, amount);

                    var bsqWasSent = client.verifyBsqSentToAddress(address, amount);
                    out.printf("%s bsq %s sent to address %s%n",
                            amount,
                            bsqWasSent ? "has been" : "has not been",
                            address);
                    return;
                }
                case gettxfeerate: {
                    if (new SimpleMethodOptionParser(args).parse().isForHelp()) {
                        out.println(client.getMethodHelp(method));
                        return;
                    }
                    var txFeeRate = client.getTxFeeRate();
                    out.println(formatTxFeeRateInfo(txFeeRate));
                    return;
                }
                case settxfeerate: {
                    var opts = new SetTxFeeRateOptionParser(args).parse();
                    if (opts.isForHelp()) {
                        out.println(client.getMethodHelp(method));
                        return;
                    }
                    var txFeeRate = client.setTxFeeRate(toLong(opts.getFeeRate()));
                    out.println(formatTxFeeRateInfo(txFeeRate));
                    return;
                }
                case unsettxfeerate: {
                    if (new SimpleMethodOptionParser(args).parse().isForHelp()) {
                        out.println(client.getMethodHelp(method));
                        return;
                    }
                    var txFeeRate = client.unsetTxFeeRate();
                    out.println(formatTxFeeRateInfo(txFeeRate));
                    return;
                }
                case gettransactions: {
                    var opts = new GetTransactionsOptionParser(args).parse();
                    if (opts.isForHelp()) {
                        out.println(client.getMethodHelp(method));
                        return;
                    }
                    var txs = client.getTransactions();
                    new TableBuilder(TRANSACTION_TBL, txs).build().print(out);
                    return;
                }
                case gettransaction: {
                    var opts = new GetTransactionOptionParser(args).parse();
                    if (opts.isForHelp()) {
                        out.println(client.getMethodHelp(method));
                        return;
                    }
                    var txId = opts.getTxId();
                    var tx = client.getTransaction(txId);
                    new TableBuilder(TRANSACTION_TBL, tx).build().print(out);
                    return;
                }
                case createoffer: {
                    var opts = new CreateOfferOptionParser(args).parse();
                    if (opts.isForHelp()) {
                        out.println(client.getMethodHelp(method));
                        return;
                    }
                    var isSwap = opts.getIsSwap();
                    var paymentAcctId = opts.getPaymentAccountId();
                    var direction = opts.getDirection();
                    var currencyCode = opts.getCurrencyCode();
                    var amount = toSatoshis(opts.getAmount());
                    var minAmount = toSatoshis(opts.getMinAmount());
                    var useMarketBasedPrice = opts.isUsingMktPriceMargin();
                    var fixedPrice = opts.getFixedPrice();
                    var marketPriceMarginPct = opts.getMktPriceMarginPct();
                    var securityDepositPct = isSwap ? 0.00d : opts.getSecurityDepositPct();
                    var makerFeeCurrencyCode = opts.getMakerFeeCurrencyCode();
                    var triggerPrice = "0"; // Cannot be defined until the new offer is added to book.
                    OfferInfo offer;
                    if (isSwap) {
                        offer = client.createBsqSwapOffer(direction,
                                amount,
                                minAmount,
                                fixedPrice);
                    } else {
                        offer = client.createOffer(direction,
                                currencyCode,
                                amount,
                                minAmount,
                                useMarketBasedPrice,
                                fixedPrice,
                                marketPriceMarginPct,
                                securityDepositPct,
                                paymentAcctId,
                                makerFeeCurrencyCode,
                                triggerPrice);
                    }
                    new TableBuilder(OFFER_TBL, offer).build().print(out);
                    return;
                }
                case editoffer: {
                    var offerIdOpt = new OfferIdOptionParser(args, true).parse();
                    if (offerIdOpt.isForHelp()) {
                        out.println(client.getMethodHelp(method));
                        return;
                    }
                    // What kind of offer is being edited? BSQ swaps cannot be edited.
                    var offerId = offerIdOpt.getOfferId();
                    var offerCategory = client.getMyOfferCategory(offerId);
                    if (offerCategory.equals(BSQ_SWAP))
                        throw new IllegalStateException("bsq swap offers cannot be edited,"
                                + " but you may cancel them without forfeiting any funds");

                    var opts = new EditOfferOptionParser(args).parse();
                    var fixedPrice = opts.getFixedPrice();
                    var isUsingMktPriceMargin = opts.isUsingMktPriceMargin();
                    var marketPriceMarginPct = opts.getMktPriceMarginPct();
                    var triggerPrice = opts.getTriggerPrice();
                    var enable = opts.getEnableAsSignedInt();
                    var editOfferType = opts.getOfferEditType();
                    client.editOffer(offerId,
                            fixedPrice,
                            isUsingMktPriceMargin,
                            marketPriceMarginPct,
                            triggerPrice,
                            enable,
                            editOfferType);
                    out.println("offer has been edited");
                    return;
                }
                case canceloffer: {
                    var opts = new CancelOfferOptionParser(args).parse();
                    if (opts.isForHelp()) {
                        out.println(client.getMethodHelp(method));
                        return;
                    }
                    var offerId = opts.getOfferId();
                    client.cancelOffer(offerId);
                    out.println("offer canceled and removed from offer book");
                    return;
                }
                case getoffer: {
                    var opts = new GetOfferOptionParser(args).parse();
                    if (opts.isForHelp()) {
                        out.println(client.getMethodHelp(method));
                        return;
                    }
                    var offerId = opts.getOfferId();
                    var offer = opts.getOfferHash()
                            .map(offerHash -> client.getOffer(offerId, offerHash))
                            .orElseGet(() -> client.getOffer(offerId));
                    new TableBuilder(OFFER_TBL, offer).build().print(out);
                    return;
                }
                case getoffers: {
                    var opts = new GetOffersOptionParser(args).parse();
                    if (opts.isForHelp()) {
                        out.println(client.getMethodHelp(method));
                        return;
                    }
                    var direction = opts.getDirection();
                    var currencyCode = opts.getCurrencyCode();
                    List<OfferInfo> offers = client.getOffers(direction, currencyCode);
                    if (offers.isEmpty())
                        out.printf("no %s %s offers found%n", direction, currencyCode);
                    else
                        new TableBuilder(OFFER_TBL, offers).build().print(out);

                    return;
                }
                case getmyoffers: {
                    var opts = new GetOffersOptionParser(args).parse();
                    if (opts.isForHelp()) {
                        out.println(client.getMethodHelp(method));
                        return;
                    }
                    var direction = opts.getDirection();
                    var currencyCode = opts.getCurrencyCode();
                    List<OfferInfo> offers = client.getMyOffers(direction, currencyCode);
                    if (offers.isEmpty())
                        out.printf("no %s %s offers found%n", direction, currencyCode);
                    else
                        new TableBuilder(OFFER_TBL, offers).build().print(out);

                    return;
                }
                case takeoffer: {
                    var offerSelectionOpts = new TakeOfferSelectionOptionParser(args).parse();
                    if (offerSelectionOpts.isForHelp()) {
                        out.println(client.getMethodHelp(method));
                        return;
                    }
                    var offerId = offerSelectionOpts.getOfferId();
                    var offerHash = offerSelectionOpts.getOfferHash();
                    TradeInfo trade;
                    // A BSQ swap offer is taken with other params than a Bisq v1 offer. Find out what kind of offer
                    // the offer with the ID and the hash is before sending the 'takeoffer' request.
                    if (client.getAvailableOfferCategory(offerId, offerHash).equals(BSQ_SWAP)) {
                        var opts = new TakeBsqSwapOfferOptionParser(args).parse();
                        var amount = toSatoshis(opts.getAmount());
                        trade = client.takeBsqSwapOffer(offerId, offerHash, amount);
                    } else {
                        var opts = new TakeOfferOptionParser(args).parse();
                        var amount = toSatoshis(opts.getAmount());
                        var paymentAccountId = opts.getPaymentAccountId();
                        var takerFeeCurrencyCode = opts.getTakerFeeCurrencyCode();
                        trade = client.takeOffer(offerId, offerHash, paymentAccountId, takerFeeCurrencyCode, amount);
                    }
                    out.printf("trade %s successfully taken%n", trade.getTradeId());
                    return;
                }
                case gettrade: {
                    // TODO make short-id a valid argument?
                    var opts = new GetTradeOptionParser(args).parse();
                    if (opts.isForHelp()) {
                        out.println(client.getMethodHelp(method));
                        return;
                    }
                    var tradeId = opts.getTradeId();
                    var showContract = opts.getShowContract();
                    var trade = client.getTrade(tradeId);
                    if (showContract) {
                        out.println(trade.getContractAsJson());
                        if (!trade.getHold().isEmpty())
                            err.println(trade.getHold());
                    } else {
                        new TableBuilder(TRADE_DETAIL_TBL, trade).build().print(out);
                        if (!trade.getHold().isEmpty())
                            out.println(trade.getHold());
                    }

                    return;
                }
                case gettrades: {
                    var opts = new GetTradesOptionParser(args).parse();
                    if (opts.isForHelp()) {
                        out.println(client.getMethodHelp(method));
                        return;
                    }
                    var category = opts.getCategory();
                    var trades = category.equals(OPEN)
                            ? client.getOpenTrades()
                            : client.getTradeHistory(category);
                    if (trades.isEmpty()) {
                        out.printf("no %s trades found%n", category.name().toLowerCase());
                    } else {
                        var tableType = category.equals(OPEN)
                                ? OPEN_TRADES_TBL
                                : category.equals(CLOSED) ? CLOSED_TRADES_TBL : FAILED_TRADES_TBL;
                        new TableBuilder(tableType, trades).build().print(out);
                    }
                    return;
                }
                case confirmpaymentstarted: {
                    var opts = new GetTradeOptionParser(args).parse();
                    if (opts.isForHelp()) {
                        out.println(client.getMethodHelp(method));
                        return;
                    }
                    var tradeId = opts.getTradeId();
                    client.confirmPaymentStarted(tradeId);
                    out.printf("trade %s payment started message sent%n", tradeId);
                    return;
                }
                case confirmpaymentstartedxmr: {
                    var opts = new GetTradeOptionParser(args).parse();
                    if (opts.isForHelp()) {
                        out.println(client.getMethodHelp(method));
                        return;
                    }
                    var tradeId = opts.getTradeId();
                    var txId = opts.getTxId();
                    var txKey = opts.getTxKey();
                    client.confirmPaymentStartedXmr(tradeId, txId, txKey);
                    out.printf("trade %s payment started message sent%n", tradeId);
                    return;
                }
                case confirmpaymentreceived: {
                    var opts = new GetTradeOptionParser(args).parse();
                    if (opts.isForHelp()) {
                        out.println(client.getMethodHelp(method));
                        return;
                    }
                    var tradeId = opts.getTradeId();
                    client.confirmPaymentReceived(tradeId);
                    out.printf("trade %s payment received message sent%n", tradeId);
                    return;
                }
                case closetrade: {
                    var opts = new GetTradeOptionParser(args).parse();
                    if (opts.isForHelp()) {
                        out.println(client.getMethodHelp(method));
                        return;
                    }
                    var tradeId = opts.getTradeId();
                    client.closeTrade(tradeId);
                    out.printf("trade %s is closed%n", tradeId);
                    return;
                }
                case withdrawfunds: {
                    var opts = new WithdrawFundsOptionParser(args).parse();
                    if (opts.isForHelp()) {
                        out.println(client.getMethodHelp(method));
                        return;
                    }
                    var tradeId = opts.getTradeId();
                    var address = opts.getAddress();
                    // Multi-word memos must be double-quoted.
                    var memo = opts.getMemo();
                    client.withdrawFunds(tradeId, address, memo);
                    out.printf("trade %s funds sent to btc address %s%n", tradeId, address);
                    return;
                }
                case getpaymentmethods: {
                    if (new SimpleMethodOptionParser(args).parse().isForHelp()) {
                        out.println(client.getMethodHelp(method));
                        return;
                    }
                    var paymentMethods = client.getPaymentMethods();
                    paymentMethods.forEach(p -> out.println(p.getId()));
                    return;
                }
                case failtrade: {
                    var opts = new GetTradeOptionParser(args).parse();
                    if (opts.isForHelp()) {
                        out.println(client.getMethodHelp(method));
                        return;
                    }
                    var tradeId = opts.getTradeId();
                    client.failTrade(tradeId);
                    out.printf("open trade %s changed to failed trade%n", tradeId);
                    return;
                }
                case unfailtrade: {
                    var opts = new GetTradeOptionParser(args).parse();
                    if (opts.isForHelp()) {
                        out.println(client.getMethodHelp(method));
                        return;
                    }
                    var tradeId = opts.getTradeId();
                    client.unFailTrade(tradeId);
                    out.printf("failed trade %s changed to open trade%n", tradeId);
                    return;
                }
                case getpaymentacctform: {
                    var opts = new GetPaymentAcctFormOptionParser(args).parse();
                    if (opts.isForHelp()) {
                        out.println(client.getMethodHelp(method));
                        return;
                    }
                    var paymentMethodId = opts.getPaymentMethodId();
                    String jsonString = client.getPaymentAcctFormAsJson(paymentMethodId);
                    File jsonFile = saveFileToDisk(paymentMethodId.toLowerCase(Locale.ROOT),
                            ".json",
                            jsonString);
                    out.printf("payment account form %s%nsaved to %s%n",
                            jsonString, jsonFile.getAbsolutePath());
                    out.println("Edit the file, and use as the argument to a 'createpaymentacct' command.");
                    return;
                }
                case createpaymentacct: {
                    var opts = new CreatePaymentAcctOptionParser(args).parse();
                    if (opts.isForHelp()) {
                        out.println(client.getMethodHelp(method));
                        return;
                    }
                    var paymentAccountForm = opts.getPaymentAcctForm();
                    String jsonString;
                    try {
                        jsonString = new String(Files.readAllBytes(paymentAccountForm));
                    } catch (IOException e) {
                        throw new IllegalStateException(
                                format("could not read %s", paymentAccountForm));
                    }
                    var paymentAccount = client.createPaymentAccount(jsonString);
                    out.println("payment account saved");
                    new TableBuilder(PAYMENT_ACCOUNT_TBL, paymentAccount).build().print(out);
                    return;
                }
                case createcryptopaymentacct: {
                    var opts =
                            new CreateCryptoCurrencyPaymentAcctOptionParser(args).parse();
                    if (opts.isForHelp()) {
                        out.println(client.getMethodHelp(method));
                        return;
                    }
                    var accountName = opts.getAccountName();
                    var currencyCode = opts.getCurrencyCode();
                    var address = opts.getAddress();
                    var isTradeInstant = opts.getIsTradeInstant();
                    var paymentAccount = client.createCryptoCurrencyPaymentAccount(accountName,
                            currencyCode,
                            address,
                            isTradeInstant);
                    out.println("payment account saved");
                    new TableBuilder(PAYMENT_ACCOUNT_TBL, paymentAccount).build().print(out);
                    return;
                }
                case getpaymentaccts: {
                    if (new SimpleMethodOptionParser(args).parse().isForHelp()) {
                        out.println(client.getMethodHelp(method));
                        return;
                    }
                    var paymentAccounts = client.getPaymentAccounts();
                    if (paymentAccounts.size() > 0)
                        new TableBuilder(PAYMENT_ACCOUNT_TBL, paymentAccounts).build().print(out);
                    else
                        out.println("no payment accounts are saved");

                    return;
                }
                case lockwallet: {
                    if (new SimpleMethodOptionParser(args).parse().isForHelp()) {
                        out.println(client.getMethodHelp(method));
                        return;
                    }
                    client.lockWallet();
                    out.println("wallet locked");
                    return;
                }
                case unlockwallet: {
                    var opts = new UnlockWalletOptionParser(args).parse();
                    if (opts.isForHelp()) {
                        out.println(client.getMethodHelp(method));
                        return;
                    }
                    var walletPassword = opts.getPassword();
                    var timeout = opts.getUnlockTimeout();
                    client.unlockWallet(walletPassword, timeout);
                    out.println("wallet unlocked");
                    return;
                }
                case removewalletpassword: {
                    var opts = new RemoveWalletPasswordOptionParser(args).parse();
                    if (opts.isForHelp()) {
                        out.println(client.getMethodHelp(method));
                        return;
                    }
                    var walletPassword = opts.getPassword();
                    client.removeWalletPassword(walletPassword);
                    out.println("wallet decrypted");
                    return;
                }
                case setwalletpassword: {
                    var opts = new SetWalletPasswordOptionParser(args).parse();
                    if (opts.isForHelp()) {
                        out.println(client.getMethodHelp(method));
                        return;
                    }
                    var walletPassword = opts.getPassword();
                    var newWalletPassword = opts.getNewPassword();
                    client.setWalletPassword(walletPassword, newWalletPassword);
                    out.println("wallet encrypted" + (!newWalletPassword.isEmpty() ? " with new password" : ""));
                    return;
                }
                case getnotices: {
                    var opts = new SimpleMethodOptionParser(args).parse();
                    if (opts.isForHelp()) {
                        out.println(client.getMethodHelp(method));
                        return;
                    }
                    out.println(SecurityAdvisoriesFormat.format(client.getSecurityAdvisories()));
                    return;
                }
                case answernotice: {
                    var opts = new AnswerSecurityAdvisoryOptionParser(args).parse();
                    if (opts.isForHelp()) {
                        out.println(client.getMethodHelp(method));
                        return;
                    }
                    client.answerSecurityAdvisory(opts.getSecurityAdvisoryType(), opts.getSecurityAdvisoryId(), opts.getAccept());
                    out.println(opts.getAccept() ? "Security Advisory accepted" : "Security Advisory declined");
                    return;
                }
                case withdrawnoticeanswers: {
                    var opts = new SimpleMethodOptionParser(args).parse();
                    if (opts.isForHelp()) {
                        out.println(client.getMethodHelp(method));
                        return;
                    }
                    client.withdrawSecurityAdvisoryAnswers();
                    out.println("Security Advisory responses reset");
                    return;
                }
                case setbanlistchoice: {
                    var opts = new AcceptOptionParser(args).parse();
                    if (opts.isForHelp()) {
                        out.println(client.getMethodHelp(method));
                        return;
                    }
                    client.setBanListChoice(opts.getAccept());
                    out.println(opts.getAccept() ? "trading exclusion list enabled" : "trading exclusion list disabled");
                    return;
                }
                case registerdisputeagent: {
                    var opts = new RegisterDisputeAgentOptionParser(args).parse();
                    if (opts.isForHelp()) {
                        out.println(client.getMethodHelp(method));
                        return;
                    }
                    var disputeAgentType = opts.getDisputeAgentType();
                    var registrationKey = opts.getRegistrationKey();
                    client.registerDisputeAgent(disputeAgentType, registrationKey);
                    out.println(disputeAgentType + " registered");
                    return;
                }
                case stop: {
                    if (new SimpleMethodOptionParser(args).parse().isForHelp()) {
                        out.println(client.getMethodHelp(method));
                        return;
                    }
                    client.stopServer();
                    out.println("server shutdown signal received");
                    return;
                }
                case getcycleinfo: {
                    if (new SimpleMethodOptionParser(args).parse().isForHelp()) {
                        out.println(client.getMethodHelp(method));
                        return;
                    }
                    var reply = client.getCycleInfo();
                    out.println(reply);
                    return;
                }
                case getcycles: {
                    if (new SimpleMethodOptionParser(args).parse().isForHelp()) {
                        out.println(client.getMethodHelp(method));
                        return;
                    }
                    out.println(client.getCycles());
                    return;
                }
                case getproposals: {
                    var opts = new DaoCommandOptionParser(args).parse();
                    if (opts.isForHelp()) { out.println(client.getMethodHelp(method)); return; }
                    bisq.proto.grpc.GetProposalsRequest.Filter filter;
                    switch (opts.getFilter().toLowerCase(Locale.ROOT)) {
                        case "my":        filter = bisq.proto.grpc.GetProposalsRequest.Filter.MY; break;
                        case "all":       filter = bisq.proto.grpc.GetProposalsRequest.Filter.ALL; break;
                        case "for-cycle": filter = bisq.proto.grpc.GetProposalsRequest.Filter.FOR_CYCLE; break;
                        case "active":    filter = bisq.proto.grpc.GetProposalsRequest.Filter.ACTIVE_OR_MY_UNCONFIRMED; break;
                        default:
                            throw new IllegalArgumentException(
                                    "unknown --filter '" + opts.getFilter()
                                            + "'; expected one of: active, my, all, for-cycle");
                    }
                    out.println(client.getProposals(filter, opts.getCycleIndex()));
                    return;
                }
                case getballots: {
                    if (new SimpleMethodOptionParser(args).parse().isForHelp()) {
                        out.println(client.getMethodHelp(method));
                        return;
                    }
                    out.println(client.getBallots());
                    return;
                }
                case getmyvotes: {
                    if (new SimpleMethodOptionParser(args).parse().isForHelp()) {
                        out.println(client.getMethodHelp(method));
                        return;
                    }
                    out.println(client.getMyVotes());
                    return;
                }
                case getvoteresults: {
                    var opts = new DaoCommandOptionParser(args).parse();
                    if (opts.isForHelp()) { out.println(client.getMethodHelp(method)); return; }
                    out.println(client.getVoteResults(opts.getCycleIndex()));
                    return;
                }
                case getbondedroles: {
                    if (new SimpleMethodOptionParser(args).parse().isForHelp()) {
                        out.println(client.getMethodHelp(method));
                        return;
                    }
                    out.println(client.getBondedRoles());
                    return;
                }
                case getdaoparam: {
                    var opts = new DaoCommandOptionParser(args).parse();
                    if (opts.isForHelp()) { out.println(client.getMethodHelp(method)); return; }
                    out.println(client.getDaoParamValue(opts.getParam()));
                    return;
                }
                case createcompensationproposal: {
                    var opts = new DaoCommandOptionParser(args).parse();
                    if (opts.isForHelp()) { out.println(client.getMethodHelp(method)); return; }
                    var reply = client.createCompensationProposal(opts.getName(), opts.getLink(),
                            opts.getRequestedBsq(), opts.getBurningManReceiver());
                    out.println(reply);
                    return;
                }
                case createreimbursementproposal: {
                    var opts = new DaoCommandOptionParser(args).parse();
                    if (opts.isForHelp()) { out.println(client.getMethodHelp(method)); return; }
                    var reply = client.createReimbursementProposal(opts.getName(), opts.getLink(),
                            opts.getRequestedBsq());
                    out.println(reply);
                    return;
                }
                case createchangeparamproposal: {
                    var opts = new DaoCommandOptionParser(args).parse();
                    if (opts.isForHelp()) { out.println(client.getMethodHelp(method)); return; }
                    var reply = client.createChangeParamProposal(opts.getName(), opts.getLink(),
                            opts.getParam(), opts.getParamValue());
                    out.println(reply);
                    return;
                }
                case createbondedroleproposal: {
                    var opts = new DaoCommandOptionParser(args).parse();
                    if (opts.isForHelp()) { out.println(client.getMethodHelp(method)); return; }
                    var reply = client.createBondedRoleProposal(opts.getBondedRoleType(),
                            opts.getName(), opts.getLink());
                    out.println(reply);
                    return;
                }
                case createconfiscatebondproposal: {
                    var opts = new DaoCommandOptionParser(args).parse();
                    if (opts.isForHelp()) { out.println(client.getMethodHelp(method)); return; }
                    var reply = client.createConfiscateBondProposal(opts.getName(), opts.getLink(),
                            opts.getLockupTxId());
                    out.println(reply);
                    return;
                }
                case creategenericproposal: {
                    var opts = new DaoCommandOptionParser(args).parse();
                    if (opts.isForHelp()) { out.println(client.getMethodHelp(method)); return; }
                    var reply = client.createGenericProposal(opts.getName(), opts.getLink());
                    out.println(reply);
                    return;
                }
                case createremoveassetproposal: {
                    var opts = new DaoCommandOptionParser(args).parse();
                    if (opts.isForHelp()) { out.println(client.getMethodHelp(method)); return; }
                    var reply = client.createRemoveAssetProposal(opts.getName(), opts.getLink(),
                            opts.getAssetCode());
                    out.println(reply);
                    return;
                }
                case setvote: {
                    var opts = new DaoCommandOptionParser(args).parse();
                    if (opts.isForHelp()) { out.println(client.getMethodHelp(method)); return; }
                    client.setVote(opts.getProposalTxId(), opts.getVote());
                    out.println("vote set");
                    return;
                }
                case publishblindvote: {
                    var opts = new DaoCommandOptionParser(args).parse();
                    if (opts.isForHelp()) { out.println(client.getMethodHelp(method)); return; }
                    var txId = client.publishBlindVote(opts.getStake());
                    out.println("blind vote published, txId=" + txId);
                    return;
                }
                default: {
                    throw new RuntimeException(format("unhandled method '%s'", method));
                }
            }
        } catch (StatusRuntimeException ex) {
            // Remove the leading gRPC status code, e.g., INVALID_ARGUMENT,
            // NOT_FOUND, ..., UNKNOWN from the exception message.
            String message = ex.getMessage().replaceFirst("^[A-Z_]+: ", "");
            if (message.equals("io exception"))
                throw new RuntimeException(message + ", server may not be running", ex);
            else if (isMethodUnknownToDaemon(ex))
                throw new RuntimeException(message + ", the daemon may be older than the CLI", ex);
            else
                throw new RuntimeException(message, ex);
        }
    }

    // The gRPC library of the daemon answers so for a method which the daemon does not have. The daemon itself
    // answers UNIMPLEMENTED, with another text, for an operation which it does not support.
    private static boolean isMethodUnknownToDaemon(StatusRuntimeException ex) {
        return ex.getStatus().getCode() == UNIMPLEMENTED
                && String.valueOf(ex.getStatus().getDescription()).startsWith("Method not found: ");
    }

    private static Method getMethodFromCmd(String methodName) {
        // TODO if we use const type for enum we need add some mapping.  Even if we don't
        //  change now it is handy to have flexibility in case we change internal code
        //  and don't want to break user commands.
        return Method.valueOf(methodName.toLowerCase(Locale.ROOT));
    }

    @SuppressWarnings("SameParameterValue")
    private static void verifyStringIsValidDecimal(String optionLabel, String optionValue) {
        try {
            Double.parseDouble(optionValue);
        } catch (NumberFormatException ex) {
            throw new IllegalArgumentException(format("--%s=%s, '%s' is not a number",
                    optionLabel,
                    optionValue,
                    optionValue));
        }
    }

    @SuppressWarnings("SameParameterValue")
    private static void verifyStringIsValidLong(String optionLabel, String optionValue) {
        try {
            Long.parseLong(optionValue);
        } catch (NumberFormatException ex) {
            throw new IllegalArgumentException(format("--%s=%s, '%s' is not a number",
                    optionLabel,
                    optionValue,
                    optionValue));
        }
    }

    private static long toLong(String param) {
        try {
            return Long.parseLong(param);
        } catch (NumberFormatException ex) {
            throw new IllegalArgumentException(format("'%s' is not a number", param));
        }
    }

    private static File saveFileToDisk(String prefix,
                                       @SuppressWarnings("SameParameterValue") String suffix,
                                       String text) {
        String timestamp = Long.toUnsignedString(new Date().getTime());
        String relativeFileName = prefix + "_" + timestamp + suffix;
        try {
            Path path = Paths.get(relativeFileName);
            if (!Files.exists(path)) {
                try (PrintWriter out = new PrintWriter(path.toString())) {
                    out.println(text);
                }
                return path.toAbsolutePath().toFile();
            } else {
                throw new IllegalStateException(format("could not overwrite existing file '%s'", relativeFileName));
            }
        } catch (FileNotFoundException e) {
            throw new IllegalStateException(format("could not create file '%s'", relativeFileName));
        }
    }

    private static void printHelp(OptionParser parser, @SuppressWarnings("SameParameterValue") PrintStream stream) {
        try {
            stream.println("Bisq RPC Client");
            stream.println();
            stream.println("Usage: bisq-cli [options] <method> [params]");
            stream.println();
            parser.printHelpOn(stream);
            stream.println();
            String rowFormat = "%-25s%-52s%s%n";
            stream.format(rowFormat, "Method", "Params", "Description");
            stream.format(rowFormat, "------", "------", "------------");
            stream.format(rowFormat, getversion.name(), "", "Get server version");
            stream.println();
            stream.format(rowFormat, getnetwork.name(), "", "Get BTC network:  mainnet, testnet3, or regtest");
            stream.println();
            stream.format(rowFormat, getdaostatus.name(), "", "Get DAO synchronized status:  true or false");
            stream.println();
            stream.format(rowFormat, getbalance.name(), "[--currency-code=<bsq|btc>]", "Get server wallet balances");
            stream.println();
            stream.format(rowFormat, getaddressbalance.name(), "--address=<btc-address>", "Get server wallet address balance");
            stream.println();
            stream.format(rowFormat, getavgbsqprice.name(), "--days=<days>", "Get volume weighted average bsq trade price");
            stream.println();
            stream.format(rowFormat, getbtcprice.name(), "--currency-code=<currency-code>", "Get current market btc price");
            stream.println();
            stream.format(rowFormat, getfundingaddresses.name(), "", "Get BTC funding addresses");
            stream.format(rowFormat, "", "[--only-funded=<true|false>]", "");
            stream.println();
            stream.format(rowFormat, getunusedbsqaddress.name(), "", "Get unused BSQ address");
            stream.println();
            stream.format(rowFormat, sendbsq.name(), "--address=<bsq-address> --amount=<bsq-amount>  \\", "Send BSQ");
            stream.format(rowFormat, "", "[--tx-fee-rate=<sats/byte>]", "");
            stream.println();
            stream.format(rowFormat, sendbtc.name(), "--address=<btc-address> --amount=<btc-amount> \\", "Send BTC");
            stream.format(rowFormat, "", "[--tx-fee-rate=<sats/byte>]", "");
            stream.format(rowFormat, "", "[--memo=<\"memo\">]", "");
            stream.println();
            stream.format(rowFormat, verifybsqsenttoaddress.name(), "--address=<bsq-address> --amount=<bsq-amount>",
                    "Verify amount was sent to BSQ wallet address");
            stream.println();
            stream.format(rowFormat, gettxfeerate.name(), "", "Get current tx fee rate in sats/byte");
            stream.println();
            stream.format(rowFormat, settxfeerate.name(), "--tx-fee-rate=<sats/byte>", "Set custom tx fee rate in sats/byte");
            stream.println();
            stream.format(rowFormat, unsettxfeerate.name(), "", "Unset custom tx fee rate");
            stream.println();
            stream.format(rowFormat, gettransactions.name(), "", "Get transactions");
            stream.println();
            stream.format(rowFormat, gettransaction.name(), "--transaction-id=<transaction-id>", "Get transaction with id");
            stream.println();
            stream.format(rowFormat, createoffer.name(), "--payment-account-id=<payment-account-id> \\", "Create and place an offer");
            stream.format(rowFormat, "", "--direction=<buy|sell> \\", "");
            stream.format(rowFormat, "", "--currency-code=<currency-code> \\", "");
            stream.format(rowFormat, "", "--amount=<btc-amount> \\", "");
            stream.format(rowFormat, "", "[--min-amount=<min-btc-amount>] \\", "");
            stream.format(rowFormat, "", "--fixed-price=<price> | --market-price-margin=<percent> \\", "");
            stream.format(rowFormat, "", "--security-deposit=<percent> \\", "");
            stream.format(rowFormat, "", "[--fee-currency=<bsq|btc>]", "");
            stream.format(rowFormat, "", "[--trigger-price=<price>]", "");
            stream.format(rowFormat, "", "[--swap=<true|false>]", "");
            stream.println();
            stream.format(rowFormat, editoffer.name(), "--offer-id=<offer-id> \\", "Edit offer with id");
            stream.format(rowFormat, "", "[--fixed-price=<price>] \\", "");
            stream.format(rowFormat, "", "[--market-price-margin=<percent>] \\", "");
            stream.format(rowFormat, "", "[--trigger-price=<price>] \\", "");
            stream.format(rowFormat, "", "[--enabled=<true|false>]", "");
            stream.println();
            stream.format(rowFormat, canceloffer.name(), "--offer-id=<offer-id>", "Cancel offer with id");
            stream.println();
            stream.format(rowFormat, getoffer.name(), "--offer-id=<offer-id> \\", "Get current offer with id");
            stream.format(rowFormat, "", "[--offer-hash=<offer-hash>]", "");
            stream.println();
            stream.format(rowFormat, getoffers.name(), "--direction=<buy|sell> \\", "Get current offers");
            stream.format(rowFormat, "", "--currency-code=<currency-code>", "");
            stream.println();
            stream.format(rowFormat, getmyoffers.name(), "--direction=<buy|sell> \\", "Get my current offers");
            stream.format(rowFormat, "", "--currency-code=<currency-code>", "");
            stream.println();
            stream.format(rowFormat, takeoffer.name(), "--offer-id=<offer-id> \\", "Take offer with id and hash");
            stream.format(rowFormat, "", "--offer-hash=<offer-hash> \\", "");
            stream.format(rowFormat, "", "[--payment-account-id=<payment-account-id>]", "");
            stream.format(rowFormat, "", "[--fee-currency=<btc|bsq>]", "");
            stream.format(rowFormat, "", "[--amount=<min-btc-amount >= amount <= btc-amount>]", "");
            stream.println();
            stream.format(rowFormat, gettrade.name(), "--trade-id=<trade-id> \\", "Get trade summary or full contract");
            stream.format(rowFormat, "", "[--show-contract=<true|false>]", "");
            stream.println();
            stream.format(rowFormat, gettrades.name(), "[--category=<open|closed|failed>]", "Get open (default), closed, or failed trades");
            stream.println();
            stream.format(rowFormat, confirmpaymentstarted.name(), "--trade-id=<trade-id>", "Confirm payment started");
            stream.println();
            stream.format(rowFormat, confirmpaymentreceived.name(), "--trade-id=<trade-id>", "Confirm payment received");
            stream.println();
            stream.format(rowFormat, closetrade.name(), "--trade-id=<trade-id>", "Close completed trade");
            stream.println();
            stream.format(rowFormat, withdrawfunds.name(), "--trade-id=<trade-id> --address=<btc-address> \\",
                    "Withdraw received trade funds to external wallet address");
            stream.format(rowFormat, "", "[--memo=<\"memo\">]", "");
            stream.println();
            stream.format(rowFormat, failtrade.name(), "--trade-id=<trade-id>", "Change open trade to failed trade");
            stream.println();
            stream.format(rowFormat, unfailtrade.name(), "--trade-id=<trade-id>", "Change failed trade to open trade");
            stream.println();
            stream.format(rowFormat, getpaymentmethods.name(), "", "Get list of supported payment account method ids");
            stream.println();
            stream.format(rowFormat, getpaymentacctform.name(), "--payment-method-id=<payment-method-id>", "Get a new payment account form");
            stream.println();
            stream.format(rowFormat, createpaymentacct.name(), "--payment-account-form=<path>", "Create a new payment account");
            stream.println();
            stream.format(rowFormat, createcryptopaymentacct.name(), "--account-name=<name> \\", "Create a new cryptocurrency payment account");
            stream.format(rowFormat, "", "--currency-code=<bsq> \\", "");
            stream.format(rowFormat, "", "--address=<bsq-address>", "");
            stream.format(rowFormat, "", "--trade-instant=<true|false>", "");
            stream.println();
            stream.format(rowFormat, getpaymentaccts.name(), "", "Get user payment accounts");
            stream.println();
            stream.format(rowFormat, lockwallet.name(), "", "Remove wallet password from memory, locking the wallet");
            stream.println();
            stream.format(rowFormat, unlockwallet.name(), "--wallet-password=<password> --timeout=<seconds>",
                    "Store wallet password in memory for timeout seconds");
            stream.println();
            stream.format(rowFormat, setwalletpassword.name(), "--wallet-password=<password> \\",
                    "Encrypt wallet with password, or set new password on encrypted wallet");
            stream.format(rowFormat, "", "[--new-wallet-password=<new-password>]", "");
            stream.println();
            stream.format(rowFormat, getnotices.name(), "", "Show pending Security Advisories and settings");
            stream.println();
            stream.format(rowFormat, answernotice.name(), "--notice-type=<software|trade|node> \\", "Accept or decline a Security Advisory");
            stream.format(rowFormat, "", "--notice-id=<notice-id> \\", "");
            stream.format(rowFormat, "", "--accept=<true|false>", "");
            stream.println();
            stream.format(rowFormat, withdrawnoticeanswers.name(), "", "Reset all Security Advisory responses");
            stream.println();
            stream.format(rowFormat, setbanlistchoice.name(), "--accept=<true|false>", "Enable or disable trading exclusions in this release");
            stream.println();
            stream.format(rowFormat, stop.name(), "", "Shut down the server");
            stream.println();
            stream.format(rowFormat, "DAO governance", "", "");
            stream.format(rowFormat, "--------------", "", "");
            stream.format(rowFormat, getcycleinfo.name(), "", "Get current DAO cycle index, phase, blocks remaining");
            stream.println();
            stream.format(rowFormat, getcycles.name(), "", "List all DAO cycles");
            stream.println();
            stream.format(rowFormat, getproposals.name(), "[--filter=<active|my|all|for-cycle>] \\", "List proposals");
            stream.format(rowFormat, "", "[--cycle-index=<n>]", "");
            stream.println();
            stream.format(rowFormat, getballots.name(), "", "List ballots for current cycle");
            stream.println();
            stream.format(rowFormat, getmyvotes.name(), "", "List my published blind votes");
            stream.println();
            stream.format(rowFormat, getvoteresults.name(), "[--cycle-index=<n>]", "List evaluated proposals (all cycles by default)");
            stream.println();
            stream.format(rowFormat, getbondedroles.name(), "", "List bonded roles");
            stream.println();
            stream.format(rowFormat, getdaoparam.name(), "--param=<name>", "Get current DAO parameter value");
            stream.println();
            stream.format(rowFormat, createcompensationproposal.name(), "--name=<name> --link=<url> --bsq=<sats> \\",
                    "Create a compensation request proposal");
            stream.format(rowFormat, "", "[--burning-man-address=<btc-address>]", "");
            stream.println();
            stream.format(rowFormat, createreimbursementproposal.name(), "--name=<name> --link=<url> --bsq=<sats>",
                    "Create a reimbursement request proposal");
            stream.println();
            stream.format(rowFormat, createchangeparamproposal.name(),
                    "--name=<name> --link=<url> --param=<name> --param-value=<v>",
                    "Create a change-param proposal");
            stream.println();
            stream.format(rowFormat, createbondedroleproposal.name(),
                    "--bonded-role-type=<TYPE> --name=<name> --link=<url>",
                    "Create a bonded-role proposal");
            stream.println();
            stream.format(rowFormat, createconfiscatebondproposal.name(),
                    "--name=<name> --link=<url> --lockup-tx-id=<txid>",
                    "Create a confiscate-bond proposal");
            stream.println();
            stream.format(rowFormat, creategenericproposal.name(), "--name=<name> --link=<url>", "Create a generic proposal");
            stream.println();
            stream.format(rowFormat, createremoveassetproposal.name(),
                    "--name=<name> --link=<url> --asset-code=<code>",
                    "Create a remove-asset proposal");
            stream.println();
            stream.format(rowFormat, setvote.name(),
                    "--proposal-tx-id=<txid> --vote=<accept|reject|ignore>",
                    "Cast a vote on a proposal ballot");
            stream.println();
            stream.format(rowFormat, publishblindvote.name(), "--stake=<bsq-sats>",
                    "Publish blind vote for current cycle's ballots");
            stream.println();
            stream.println("Method Help Usage: bisq-cli [options] <method> --help");
            stream.println();
        } catch (IOException ex) {
            ex.printStackTrace(stream);
        }
    }
}
