package bisq.cli.opts;

import bisq.proto.grpc.GetTradesRequest;

import java.util.List;
import java.util.Locale;

import org.junit.jupiter.api.Test;

import static bisq.cli.Method.*;
import static bisq.cli.opts.OptLabel.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;


public class OptionParsersTest {

    private static final String PASSWORD_OPT = "--" + OPT_PASSWORD + "=" + "xyz";

    // canceloffer opt parser tests

    @Test
    public void testCancelOfferWithMissingOfferIdOptShouldThrowException() {
        String[] args = new String[]{
                PASSWORD_OPT,
                canceloffer.name()
        };
        Throwable exception = assertThrows(RuntimeException.class, () ->
                new CancelOfferOptionParser(args).parse());
        assertEquals("no offer id specified", exception.getMessage());
    }

    @Test
    public void testCancelOfferWithEmptyOfferIdOptShouldThrowException() {
        String[] args = new String[]{
                PASSWORD_OPT,
                canceloffer.name(),
                "--" + OPT_OFFER_ID + "=" // missing opt value
        };
        Throwable exception = assertThrows(RuntimeException.class, () ->
                new CancelOfferOptionParser(args).parse());
        assertEquals("no offer id specified", exception.getMessage());
    }

    @Test
    public void testCancelOfferWithMissingOfferIdValueShouldThrowException() {
        String[] args = new String[]{
                PASSWORD_OPT,
                canceloffer.name(),
                "--" + OPT_OFFER_ID // missing equals sign & opt value
        };
        Throwable exception = assertThrows(RuntimeException.class, () ->
                new CancelOfferOptionParser(args).parse());
        assertEquals("offer-id requires an argument", exception.getMessage());
    }

    @Test
    public void testValidCancelOfferOpts() {
        String[] args = new String[]{
                PASSWORD_OPT,
                canceloffer.name(),
                "--" + OPT_OFFER_ID + "=" + "ABC-OFFER-ID"
        };
        new CancelOfferOptionParser(args).parse();
    }

    // createoffer (v1) opt parser tests

    @Test
    public void testCreateOfferWithMissingPaymentAccountIdOptShouldThrowException() {
        String[] args = new String[]{
                PASSWORD_OPT,
                createoffer.name(),
                "--" + OPT_DIRECTION + "=" + "SELL",
                "--" + OPT_CURRENCY_CODE + "=" + "JPY",
                "--" + OPT_AMOUNT + "=" + "0.1"
        };
        Throwable exception = assertThrows(RuntimeException.class, () ->
                new CreateOfferOptionParser(args).parse());
        assertEquals("no payment account id specified", exception.getMessage());
    }

    @Test
    public void testCreateOfferWithEmptyPaymentAccountIdOptShouldThrowException() {
        String[] args = new String[]{
                PASSWORD_OPT,
                createoffer.name(),
                "--" + OPT_PAYMENT_ACCOUNT_ID
        };
        Throwable exception = assertThrows(RuntimeException.class, () ->
                new CreateOfferOptionParser(args).parse());
        assertEquals("payment-account-id requires an argument", exception.getMessage());
    }

    @Test
    public void testCreateOfferWithMissingDirectionOptShouldThrowException() {
        String[] args = new String[]{
                PASSWORD_OPT,
                createoffer.name(),
                "--" + OPT_PAYMENT_ACCOUNT_ID + "=" + "abc-payment-acct-id-123"
        };
        Throwable exception = assertThrows(RuntimeException.class, () ->
                new CreateOfferOptionParser(args).parse());
        assertEquals("no direction (buy|sell) specified", exception.getMessage());
    }


    @Test
    public void testCreateOfferWithMissingDirectionOptValueShouldThrowException() {
        String[] args = new String[]{
                PASSWORD_OPT,
                createoffer.name(),
                "--" + OPT_PAYMENT_ACCOUNT_ID + "=" + "abc-payment-acct-id-123",
                "--" + OPT_DIRECTION + "=" + ""
        };
        Throwable exception = assertThrows(RuntimeException.class, () ->
                new CreateOfferOptionParser(args).parse());
        assertEquals("no direction (buy|sell) specified", exception.getMessage());
    }

    @Test
    public void testValidCreateOfferOpts() {
        String[] args = new String[]{
                PASSWORD_OPT,
                createoffer.name(),
                "--" + OPT_PAYMENT_ACCOUNT_ID + "=" + "abc-payment-acct-id-123",
                "--" + OPT_DIRECTION + "=" + "BUY",
                "--" + OPT_CURRENCY_CODE + "=" + "EUR",
                "--" + OPT_AMOUNT + "=" + "0.125",
                "--" + OPT_MKT_PRICE_MARGIN + "=" + "3.15",
                "--" + OPT_SECURITY_DEPOSIT + "=" + "25.0"
        };
        CreateOfferOptionParser parser = new CreateOfferOptionParser(args).parse();
        assertEquals("abc-payment-acct-id-123", parser.getPaymentAccountId());
        assertEquals("BUY", parser.getDirection());
        assertEquals("EUR", parser.getCurrencyCode());
        assertEquals("0.125", parser.getAmount());
        assertEquals(3.15d, parser.getMktPriceMarginPct());
        assertEquals(25.0, parser.getSecurityDepositPct());
    }

    // createoffer (bsq swap) opt parser tests

    @Test
    public void testCreateBsqSwapOfferWithPaymentAcctIdOptShouldThrowException() {
        String[] args = new String[]{
                PASSWORD_OPT,
                createoffer.name(),
                "--" + OPT_SWAP + "=" + "true",
                "--" + OPT_PAYMENT_ACCOUNT_ID + "=" + "abc",
                "--" + OPT_DIRECTION + "=" + "buy",
                "--" + OPT_CURRENCY_CODE + "=" + "bsq",
                "--" + OPT_AMOUNT + "=" + "0.125"
        };
        Throwable exception = assertThrows(RuntimeException.class, () ->
                new CreateOfferOptionParser(args).parse());
        assertEquals("cannot use a payment account id in bsq swap offer", exception.getMessage());
    }

    @Test
    public void testCreateBsqSwapOfferWithMktMarginPriceOptShouldThrowException() {
        String[] args = new String[]{
                PASSWORD_OPT,
                createoffer.name(),
                "--" + OPT_SWAP + "=" + "true",
                "--" + OPT_DIRECTION + "=" + "buy",
                "--" + OPT_CURRENCY_CODE + "=" + "bsq",
                "--" + OPT_AMOUNT + "=" + "0.125",
                "--" + OPT_MKT_PRICE_MARGIN + "=" + "0.0"
        };
        Throwable exception = assertThrows(RuntimeException.class, () ->
                new CreateOfferOptionParser(args).parse());
        assertEquals("cannot use a market price margin in bsq swap offer", exception.getMessage());
    }

    @Test
    public void testCreateBsqSwapOfferWithSecurityDepositOptShouldThrowException() {
        String[] args = new String[]{
                PASSWORD_OPT,
                createoffer.name(),
                "--" + OPT_SWAP + "=" + "true",
                "--" + OPT_DIRECTION + "=" + "buy",
                "--" + OPT_CURRENCY_CODE + "=" + "bsq",
                "--" + OPT_AMOUNT + "=" + "0.125",
                "--" + OPT_SECURITY_DEPOSIT + "=" + "25.0"
        };
        Throwable exception = assertThrows(RuntimeException.class, () ->
                new CreateOfferOptionParser(args).parse());
        assertEquals("cannot use a security deposit in bsq swap offer", exception.getMessage());
    }

    @Test
    public void testCreateBsqSwapOfferWithMissingFixedPriceOptShouldThrowException() {
        String[] args = new String[]{
                PASSWORD_OPT,
                createoffer.name(),
                "--" + OPT_SWAP + "=" + "true",
                "--" + OPT_DIRECTION + "=" + "sell",
                "--" + OPT_CURRENCY_CODE + "=" + "bsq",
                "--" + OPT_MIN_AMOUNT + "=" + "0.075",
                "--" + OPT_AMOUNT + "=" + "0.125"
        };
        Throwable exception = assertThrows(RuntimeException.class, () ->
                new CreateOfferOptionParser(args).parse());
        assertEquals("no fixed price specified", exception.getMessage());
    }

    @Test
    public void testCreateBsqSwapOfferWithIncorrectCurrencyCodeOptShouldThrowException() {
        String[] args = new String[]{
                PASSWORD_OPT,
                createoffer.name(),
                "--" + OPT_SWAP + "=" + "true",
                "--" + OPT_DIRECTION + "=" + "sell",
                "--" + OPT_CURRENCY_CODE + "=" + "xmr",
                "--" + OPT_MIN_AMOUNT + "=" + "0.075",
                "--" + OPT_AMOUNT + "=" + "0.125",
                "--" + OPT_FIXED_PRICE + "=" + "0.00005555"
        };
        Throwable exception = assertThrows(RuntimeException.class, () ->
                new CreateOfferOptionParser(args).parse());
        assertEquals("only bsq swaps are currently supported", exception.getMessage());
    }

    @Test
    public void testValidCreateBsqSwapOfferOpts() {
        String[] args = new String[]{
                PASSWORD_OPT,
                createoffer.name(),
                "--" + OPT_SWAP + "=" + "true",
                "--" + OPT_DIRECTION + "=" + "sell",
                "--" + OPT_CURRENCY_CODE + "=" + "bsq",
                "--" + OPT_MIN_AMOUNT + "=" + "0.075",
                "--" + OPT_AMOUNT + "=" + "0.125",
                "--" + OPT_FIXED_PRICE + "=" + "0.00005555"
        };
        CreateOfferOptionParser parser = new CreateOfferOptionParser(args).parse();
        assertTrue(parser.getIsSwap());
        assertEquals("sell", parser.getDirection());
        assertEquals("bsq", parser.getCurrencyCode());
        assertEquals("0.075", parser.getMinAmount());
        assertEquals("0.125", parser.getAmount());
        assertEquals("0.00005555", parser.getFixedPrice());
    }

    // createpaymentacct opt parser tests

    @Test
    public void testCreatePaymentAcctWithMissingPaymentFormOptShouldThrowException() {
        String[] args = new String[]{
                PASSWORD_OPT,
                createpaymentacct.name()
                // OPT_PAYMENT_ACCOUNT_FORM
        };
        Throwable exception = assertThrows(RuntimeException.class, () ->
                new CreatePaymentAcctOptionParser(args).parse());
        assertEquals("no path to json payment account form specified", exception.getMessage());
    }

    @Test
    public void testCreatePaymentAcctWithMissingPaymentFormOptValueShouldThrowException() {
        String[] args = new String[]{
                PASSWORD_OPT,
                createpaymentacct.name(),
                "--" + OPT_PAYMENT_ACCOUNT_FORM + "="
        };
        Throwable exception = assertThrows(RuntimeException.class, () ->
                new CreatePaymentAcctOptionParser(args).parse());
        assertEquals("no path to json payment account form specified", exception.getMessage());
    }

    @Test
    public void testCreatePaymentAcctWithInvalidPaymentFormOptValueShouldThrowException() {
        String[] args = new String[]{
                PASSWORD_OPT,
                createpaymentacct.name(),
                "--" + OPT_PAYMENT_ACCOUNT_FORM + "=" + "/tmp/milkyway/solarsystem/mars"
        };
        Throwable exception = assertThrows(RuntimeException.class, () ->
                new CreatePaymentAcctOptionParser(args).parse());
        if (System.getProperty("os.name").toLowerCase().indexOf("win") >= 0)
            assertEquals("json payment account form '\\tmp\\milkyway\\solarsystem\\mars' could not be found",
                    exception.getMessage());
        else
            assertEquals("json payment account form '/tmp/milkyway/solarsystem/mars' could not be found",
                    exception.getMessage());
    }

    // createcryptopaymentacct parser tests

    @Test
    public void testCreateCryptoCurrencyPaymentAcctWithMissingAcctNameOptShouldThrowException() {
        String[] args = new String[]{
                PASSWORD_OPT,
                createcryptopaymentacct.name()
        };
        Throwable exception = assertThrows(RuntimeException.class, () ->
                new CreateCryptoCurrencyPaymentAcctOptionParser(args).parse());
        assertEquals("no payment account name specified", exception.getMessage());
    }

    @Test
    public void testCreateCryptoCurrencyPaymentAcctWithEmptyAcctNameOptShouldThrowException() {
        String[] args = new String[]{
                PASSWORD_OPT,
                createcryptopaymentacct.name(),
                "--" + OPT_ACCOUNT_NAME
        };
        Throwable exception = assertThrows(RuntimeException.class, () ->
                new CreateCryptoCurrencyPaymentAcctOptionParser(args).parse());
        assertEquals("account-name requires an argument", exception.getMessage());
    }

    @Test
    public void testCreateCryptoCurrencyPaymentAcctWithMissingCurrencyCodeOptShouldThrowException() {
        String[] args = new String[]{
                PASSWORD_OPT,
                createcryptopaymentacct.name(),
                "--" + OPT_ACCOUNT_NAME + "=" + "bsq payment account"
        };
        Throwable exception = assertThrows(RuntimeException.class, () ->
                new CreateCryptoCurrencyPaymentAcctOptionParser(args).parse());
        assertEquals("no currency code specified", exception.getMessage());
    }

    @Test
    public void testCreateCryptoCurrencyPaymentAcctWithInvalidCurrencyCodeOptShouldThrowException() {
        String[] args = new String[]{
                PASSWORD_OPT,
                createcryptopaymentacct.name(),
                "--" + OPT_ACCOUNT_NAME + "=" + "bch payment account",
                "--" + OPT_CURRENCY_CODE + "=" + "bch"
        };
        Throwable exception = assertThrows(RuntimeException.class, () ->
                new CreateCryptoCurrencyPaymentAcctOptionParser(args).parse());
        assertEquals("api does not support bch payment accounts", exception.getMessage());
    }

    @Test
    public void testCreateCryptoCurrencyPaymentAcctWithMissingAddressOptShouldThrowException() {
        String[] args = new String[]{
                PASSWORD_OPT,
                createcryptopaymentacct.name(),
                "--" + OPT_ACCOUNT_NAME + "=" + "bsq payment account",
                "--" + OPT_CURRENCY_CODE + "=" + "bsq"
        };
        Throwable exception = assertThrows(RuntimeException.class, () ->
                new CreateCryptoCurrencyPaymentAcctOptionParser(args).parse());
        assertEquals("no bsq address specified", exception.getMessage());
    }

    @Test
    public void testCreateV1BsqPaymentAcct() {
        var acctName = "bsq payment account";
        var currencyCode = "bsq";
        var address = "B1nXyZ"; // address is validated on server
        String[] args = new String[]{
                PASSWORD_OPT,
                createcryptopaymentacct.name(),
                "--" + OPT_ACCOUNT_NAME + "=" + acctName,
                "--" + OPT_CURRENCY_CODE + "=" + currencyCode,
                "--" + OPT_ADDRESS + "=" + address
        };
        var parser = new CreateCryptoCurrencyPaymentAcctOptionParser(args).parse();
        assertEquals(acctName, parser.getAccountName());
        assertEquals(currencyCode, parser.getCurrencyCode());
        assertEquals(address, parser.getAddress());
    }

    @Test
    public void testCreateV1XmrPaymentAcct() {
        var acctName = "xmr payment account";
        var currencyCode = "xmr";
        var address = "B1nXyZ46XXX"; // address is validated on server
        String[] args = new String[]{
                PASSWORD_OPT,
                createcryptopaymentacct.name(),
                "--" + OPT_ACCOUNT_NAME + "=" + acctName,
                "--" + OPT_CURRENCY_CODE + "=" + currencyCode,
                "--" + OPT_ADDRESS + "=" + address
        };
        var parser = new CreateCryptoCurrencyPaymentAcctOptionParser(args).parse();
        assertEquals(acctName, parser.getAccountName());
        assertEquals(currencyCode, parser.getCurrencyCode());
        assertEquals(address, parser.getAddress());
    }


    // takeoffer opt parser tests

    private static final String OFFER_HASH = "0123456789abcdef".repeat(4);

    // The maker chooses the ID of an offer, so several offers can have it. A take names the offer by its ID and the
    // payload hash from its listing.
    @Test
    public void testTakeOfferWithoutOfferHash() {
        String[] args = new String[]{
                PASSWORD_OPT,
                takeoffer.name(),
                "--" + OPT_OFFER_ID + "=" + "ABC-OFFER-ID",
                "--" + OPT_PAYMENT_ACCOUNT_ID + "=" + "ABC-ACCT-ID"
        };
        for (OfferIdOptionParser parser : List.of(new TakeOfferSelectionOptionParser(args),
                new TakeOfferOptionParser(args),
                new TakeBsqSwapOfferOptionParser(args))) {
            Throwable exception = assertThrows(RuntimeException.class, parser::parse);
            assertEquals("no offer hash specified: take the hash from the listing of the offer", exception.getMessage());
        }
    }

    @Test
    public void testTakeOfferWithInvalidOfferHash() {
        for (String offerHash : new String[]{"", OFFER_HASH.substring(1), OFFER_HASH + "0", "g" + OFFER_HASH.substring(1)}) {
            String[] args = new String[]{
                    PASSWORD_OPT,
                    takeoffer.name(),
                    "--" + OPT_OFFER_ID + "=" + "ABC-OFFER-ID",
                    "--" + OPT_OFFER_HASH + "=" + offerHash
            };
            Throwable exception = assertThrows(RuntimeException.class, () ->
                    new TakeOfferSelectionOptionParser(args).parse());
            assertTrue(exception.getMessage().startsWith(offerHash.isEmpty()
                    ? "no offer hash specified"
                    : "invalid offer hash: '" + offerHash + "'"), exception.getMessage());
        }
    }

    // getoffer names the offer by its ID, and by its payload hash if given
    @Test
    public void testGetOfferWithAndWithoutOfferHash() {
        String[] withoutHash = new String[]{
                PASSWORD_OPT,
                getoffer.name(),
                "--" + OPT_OFFER_ID + "=" + "ABC-OFFER-ID"
        };
        var parser = new GetOfferOptionParser(withoutHash).parse();
        assertEquals("ABC-OFFER-ID", parser.getOfferId());
        assertTrue(parser.getOfferHash().isEmpty());

        String upperCaseOfferHash = OFFER_HASH.toUpperCase(Locale.ROOT);
        String[] withHash = new String[]{
                PASSWORD_OPT,
                getoffer.name(),
                "--" + OPT_OFFER_ID + "=" + "ABC-OFFER-ID",
                "--" + OPT_OFFER_HASH + "=" + upperCaseOfferHash
        };
        assertEquals(upperCaseOfferHash, new GetOfferOptionParser(withHash).parse().getOfferHash().orElseThrow());
    }

    @Test
    public void testGetOfferWithInvalidOfferHash() {
        for (String offerHash : new String[]{"", OFFER_HASH.substring(1), OFFER_HASH + "0",
                "g" + OFFER_HASH.substring(1)}) {
            String[] args = new String[]{
                    PASSWORD_OPT,
                    getoffer.name(),
                    "--" + OPT_OFFER_ID + "=" + "ABC-OFFER-ID",
                    "--" + OPT_OFFER_HASH + "=" + offerHash
            };
            Throwable exception = assertThrows(RuntimeException.class, () -> new GetOfferOptionParser(args).parse());
            assertEquals("invalid offer hash: '" + offerHash + "' is not a hash of 64 hex digits",
                    exception.getMessage());
        }
    }

    @Test
    public void testTakeOfferSelection() {
        String upperCaseOfferHash = OFFER_HASH.toUpperCase(Locale.ROOT);
        String[] args = new String[]{
                PASSWORD_OPT,
                takeoffer.name(),
                "--" + OPT_OFFER_ID + "=" + "ABC-OFFER-ID",
                "--" + OPT_OFFER_HASH + "=" + upperCaseOfferHash,
                "--" + OPT_PAYMENT_ACCOUNT_ID + "=" + "ABC-ACCT-ID"
        };
        var parser = new TakeOfferSelectionOptionParser(args).parse();
        assertEquals("ABC-OFFER-ID", parser.getOfferId());
        assertEquals(upperCaseOfferHash, parser.getOfferHash());
        assertEquals(upperCaseOfferHash, new TakeOfferOptionParser(args).parse().getOfferHash());
    }

    @Test
    public void testTakeOfferForDefaultAmount() {
        var offerId = "ABC-OFFER-ID";
        var paymentAccountId = "ABC-ACCT-ID";
        var takerFeeCurrencyCode = "BSQ";
        var defaultAmount = "0";
        String[] args = new String[]{
                PASSWORD_OPT,
                takeoffer.name(),
                "--" + OPT_OFFER_ID + "=" + offerId,
                "--" + OPT_OFFER_HASH + "=" + OFFER_HASH,
                "--" + OPT_PAYMENT_ACCOUNT_ID + "=" + paymentAccountId,
                "--" + OPT_FEE_CURRENCY + "=" + takerFeeCurrencyCode
        };
        var parser = new TakeOfferOptionParser(args).parse();
        assertEquals(offerId, parser.getOfferId());
        assertEquals(paymentAccountId, parser.getPaymentAccountId());
        assertEquals(takerFeeCurrencyCode, parser.getTakerFeeCurrencyCode());
        assertEquals(defaultAmount, parser.getAmount());
    }

    @Test
    public void testTakeOfferForNegativeAmount() {
        var offerId = "ABC-OFFER-ID";
        var paymentAccountId = "ABC-ACCT-ID";
        var takerFeeCurrencyCode = "BSQ";
        var amount = "-0.05";
        String[] args = new String[]{
                PASSWORD_OPT,
                takeoffer.name(),
                "--" + OPT_OFFER_ID + "=" + offerId,
                "--" + OPT_OFFER_HASH + "=" + OFFER_HASH,
                "--" + OPT_PAYMENT_ACCOUNT_ID + "=" + paymentAccountId,
                "--" + OPT_FEE_CURRENCY + "=" + takerFeeCurrencyCode,
                "--" + OPT_AMOUNT + "=" + amount
        };
        Throwable exception = assertThrows(RuntimeException.class, () ->
                new TakeOfferOptionParser(args).parse());
        assertEquals("invalid amount: '-0.05' is not a positive number", exception.getMessage());
    }

    // An amount of 0 in the request means the amount of the offer. Only an omitted option stands for that.
    @Test
    public void testTakeOfferForAmountWhichWouldBecomeTheAmountOfTheOffer() {
        String[][] amountAndMessage = new String[][]{
                {"0", "invalid amount: '0' is not a positive number"},
                {"0.00000000", "invalid amount: '0.00000000' is not a positive number"},
                {"0.000000005", "invalid amount: '0.000000005' has more than 8 decimal places"},
                {"184467440737.09551616", "invalid amount: '184467440737.09551616' is too large"}
        };
        for (String[] entry : amountAndMessage) {
            String[] args = new String[]{
                    PASSWORD_OPT,
                    takeoffer.name(),
                    "--" + OPT_OFFER_ID + "=" + "ABC-OFFER-ID",
                    "--" + OPT_OFFER_HASH + "=" + OFFER_HASH,
                    "--" + OPT_PAYMENT_ACCOUNT_ID + "=" + "ABC-ACCT-ID",
                    "--" + OPT_AMOUNT + "=" + entry[0]
            };
            Throwable exception = assertThrows(RuntimeException.class, () ->
                    new TakeOfferOptionParser(args).parse());
            assertEquals(entry[1], exception.getMessage());

            String[] swapArgs = new String[]{
                    PASSWORD_OPT,
                    takeoffer.name(),
                    "--" + OPT_OFFER_ID + "=" + "ABC-OFFER-ID",
                    "--" + OPT_OFFER_HASH + "=" + OFFER_HASH,
                    "--" + OPT_AMOUNT + "=" + entry[0]
            };
            exception = assertThrows(RuntimeException.class, () ->
                    new TakeBsqSwapOfferOptionParser(swapArgs).parse());
            assertEquals(entry[1], exception.getMessage());
        }
    }

    @Test
    public void testTakeBsqSwapOfferForDefaultAmount() {
        String[] args = new String[]{
                PASSWORD_OPT,
                takeoffer.name(),
                "--" + OPT_OFFER_ID + "=" + "ABC-OFFER-ID",
                "--" + OPT_OFFER_HASH + "=" + OFFER_HASH
        };
        var parser = new TakeBsqSwapOfferOptionParser(args).parse();
        assertEquals("0", parser.getAmount());
    }

    @Test
    public void testTakeOffer() {
        var offerId = "ABC-OFFER-ID";
        var paymentAccountId = "ABC-ACCT-ID";
        var takerFeeCurrencyCode = "BSQ";
        var amount = "0.05";
        String[] args = new String[]{
                PASSWORD_OPT,
                takeoffer.name(),
                "--" + OPT_OFFER_ID + "=" + offerId,
                "--" + OPT_OFFER_HASH + "=" + OFFER_HASH,
                "--" + OPT_PAYMENT_ACCOUNT_ID + "=" + paymentAccountId,
                "--" + OPT_FEE_CURRENCY + "=" + takerFeeCurrencyCode,
                "--" + OPT_AMOUNT + "=" + amount
        };
        var parser = new TakeOfferOptionParser(args).parse();
        assertEquals(offerId, parser.getOfferId());
        assertEquals(paymentAccountId, parser.getPaymentAccountId());
        assertEquals(takerFeeCurrencyCode, parser.getTakerFeeCurrencyCode());
        assertEquals(amount, parser.getAmount());
    }

    @Test
    public void testTakeBsqSwapOfferWithInvalidFeeCurrencyParam() {
        var offerId = "ABC-OFFER-ID";
        var takerFeeCurrencyCode = "BSQ";
        var amount = "0.05";
        String[] args = new String[]{
                PASSWORD_OPT,
                takeoffer.name(),
                "--" + OPT_OFFER_ID + "=" + offerId,
                "--" + OPT_OFFER_HASH + "=" + OFFER_HASH,
                "--" + OPT_FEE_CURRENCY + "=" + takerFeeCurrencyCode,
                "--" + OPT_AMOUNT + "=" + amount
        };
        Throwable exception = assertThrows(RuntimeException.class, () ->
                new TakeBsqSwapOfferOptionParser(args).parse());
        assertEquals("the fee-currency param is not used for swaps; fees are always paid in bsq", exception.getMessage());
    }

    @Test
    public void testTakeBsqSwapOfferWithInvalidPaymentAccountIdParam() {
        var offerId = "ABC-OFFER-ID";
        var paymentAccountId = "ABC-ACCT-ID";
        var amount = "0.05";
        String[] args = new String[]{
                PASSWORD_OPT,
                takeoffer.name(),
                "--" + OPT_OFFER_ID + "=" + offerId,
                "--" + OPT_OFFER_HASH + "=" + OFFER_HASH,
                "--" + OPT_PAYMENT_ACCOUNT_ID + "=" + paymentAccountId,
                "--" + OPT_AMOUNT + "=" + amount
        };
        Throwable exception = assertThrows(RuntimeException.class, () ->
                new TakeBsqSwapOfferOptionParser(args).parse());
        assertEquals("the payment-account-id param is not used for swaps; the internal default swap account is always used",
                exception.getMessage());
    }

    @Test
    public void testTakeBsqSwapOffer() {
        var offerId = "ABC-OFFER-ID";
        var amount = "0.05";
        String[] args = new String[]{
                PASSWORD_OPT,
                takeoffer.name(),
                "--" + OPT_OFFER_ID + "=" + offerId,
                "--" + OPT_OFFER_HASH + "=" + OFFER_HASH,
                "--" + OPT_AMOUNT + "=" + amount
        };
        var parser = new TakeBsqSwapOfferOptionParser(args).parse();
        assertEquals(offerId, parser.getOfferId());
        assertEquals(amount, parser.getAmount());
    }

    // gettrades opt parser tests

    @Test
    public void testGetTradesCategoryWithUnicodeCaseVariants() {
        for (String category : new String[]{"failed", "FAILED", "FaIlEd", "FA\u0130LED", "FA\u0131LED"}) {
            String[] args = new String[]{
                    PASSWORD_OPT,
                    gettrades.name(),
                    "--" + OPT_CATEGORY + "=" + category
            };
            var parser = new GetTradesOptionParser(args).parse();
            assertEquals(GetTradesRequest.Category.FAILED, parser.getCategory(), category);
        }
    }

    @Test
    public void testGetTradesCategoryInUpperCaseInATurkishDefaultLocale() {
        Locale defaultLocale = Locale.getDefault();
        try {
            // In Turkish, the I of FAILED becomes a dotless i when it is lower-cased
            Locale.setDefault(Locale.forLanguageTag("tr-TR"));
            String[] args = new String[]{
                    PASSWORD_OPT,
                    gettrades.name(),
                    "--" + OPT_CATEGORY + "=" + "FAILED"
            };
            var parser = new GetTradesOptionParser(args).parse();
            assertEquals(GetTradesRequest.Category.FAILED, parser.getCategory());
        } finally {
            Locale.setDefault(defaultLocale);
        }
    }
}
