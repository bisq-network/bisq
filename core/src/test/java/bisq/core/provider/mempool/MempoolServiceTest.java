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

package bisq.core.provider.mempool;

import bisq.core.dao.DaoFacade;
import bisq.core.dao.burningman.BtcFeeReceiverList;
import bisq.core.dao.burningman.BurningManAddressList;
import bisq.core.dao.burningman.BurningManAddressListService;
import bisq.core.dao.burningman.BurningManPresentationService;
import bisq.core.dao.state.DaoStateService;
import bisq.core.filter.DenyList;
import bisq.core.filter.Filter;
import bisq.core.filter.FilterManager;
import bisq.core.filter.FilterPolicyService;
import bisq.core.offer.bisq_v1.OfferPayload;
import bisq.core.testutil.ManualTimer;
import bisq.core.user.Preferences;

import bisq.network.Socks5ProxyProvider;
import bisq.network.http.HttpException;
import bisq.network.http.UrlSafetyChecker;

import bisq.common.FrameRateTimer;
import bisq.common.UserThread;
import bisq.common.config.Config;

import org.bitcoinj.core.Coin;

import com.google.common.util.concurrent.SettableFuture;

import java.io.IOException;

import java.net.SocketTimeoutException;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MempoolServiceTest {
    private static final int LIST_VERSION = 1;
    private static final int SELECTION_HEIGHT = 767950;
    private static final String DONATION_ADDRESS = "donationAddress";
    private static final String LIST_LEGACY_ADDRESS = "listLegacyAddress";
    private static final String RECEIVER = "1BoatSLRHtKNngkdXEeobR76b53LETtpyT";
    private static final String FORMER_RECEIVER = "1A1zP1eP5QGefi2DMPTfTL5SLmv7DivfNa";
    private static final String TX_ID = "00".repeat(32);
    private static final String STATUS = "\"status\":{\"confirmed\":true,\"block_height\":700000}";

    // The check of a maker fee transaction and the check of a taker fee transaction
    private interface FeeTxCheck {
        void run(MempoolService service,
                 MempoolRequest request,
                 TxValidator txValidator,
                 Consumer<TxValidator> resultHandler);
    }

    private static Stream<FeeTxCheck> feeTxChecks() {
        return Stream.of(MempoolService::validateOfferMakerTx, MempoolService::validateOfferTakerTx);
    }

    @Test
    void getAllBtcFeeReceiversIncludesLatestCurrentNetworkAddressListLegacyAddress() {
        MempoolService service = newService(addressList(Config.baseCurrencyNetwork().name()));

        List<String> receivers = service.getAllBtcFeeReceivers();

        assertTrue(receivers.contains(DONATION_ADDRESS));
        assertTrue(receivers.contains(LIST_LEGACY_ADDRESS));
    }

    @Test
    void getAllBtcFeeReceiversIgnoresNetworkMismatchedAddressListLegacyAddress() {
        MempoolService service = newService(addressList("OTHER_NETWORK"));

        List<String> receivers = service.getAllBtcFeeReceivers();

        assertTrue(receivers.contains(DONATION_ADDRESS));
        assertFalse(receivers.contains(LIST_LEGACY_ADDRESS));
    }

    // The fee tx of an offer which is open for a long time may have paid a receiver of an earlier release
    @Test
    void getAllBtcFeeReceiversIncludesTheReceiversOfTheRelease() {
        MempoolService service = newService(addressList(Config.baseCurrencyNetwork().name()));

        List<String> receivers = service.getAllBtcFeeReceivers();

        assertTrue(receivers.contains(RECEIVER));
        assertTrue(receivers.contains(FORMER_RECEIVER));
    }

    @Test
    void requestTxAsHexRejectsMalformedTxIdWithoutLeakingOutstandingRequest() {
        MempoolService service = requestService("https://mempool.space/api/tx");

        assertFailedRequest(service, service.requestTxAsHex("not-a-transaction-id"), IllegalArgumentException.class);
    }

    @Test
    void requestTxStatusRejectsMalformedTxIdWithoutLeakingOutstandingRequest() {
        MempoolService service = requestService("https://mempool.space/api/tx");

        assertFailedRequest(service, service.requestTxStatus("not-a-transaction-id"), IllegalArgumentException.class);
    }

    @Test
    void requestTxAsHexHandlesSynchronousProviderFailure() {
        MempoolService service = requestService("not-a-url");

        assertFailedRequest(service, service.requestTxAsHex("00".repeat(32)), UrlSafetyChecker.InvalidUrlException.class);
    }

    @Test
    void requestTxStatusHandlesSynchronousProviderFailure() {
        MempoolService service = requestService("not-a-url");

        assertFailedRequest(service, service.requestTxStatus("00".repeat(32)), UrlSafetyChecker.InvalidUrlException.class);
    }

    // The caller of a fee transaction check waits for a result, and the answer of the block explorer is evaluated in
    // a callback, where nothing handles an exception. The tests below cover what must end with a result. The first
    // one shows that the setup reaches the evaluation.
    @ParameterizedTest
    @MethodSource("feeTxChecks")
    void aFeeTxCheckEvaluatesAnAnswerOfTheExpectedShape(FeeTxCheck check) throws Exception {
        MempoolService service = newService(addressList(Config.baseCurrencyNetwork().name()));
        String json = "{\"txid\":\"" + TX_ID + "\"," +
                "\"vin\":[{\"prevout\":{\"value\":10000}}]," +
                "\"vout\":[{\"scriptpubkey_address\":\"noFeeReceiver\",\"value\":5000}," +
                "{\"scriptpubkey_address\":\"anotherAddress\",\"value\":4000}]," + STATUS + "}";

        TxValidator result = resultOf(check, service, requestWhichAnswers(json), btcFeeTxValidator());

        assertEquals(FeeValidationStatus.NACK_UNKNOWN_FEE_RECEIVER, result.getStatus());
        assertEquals(0, service.getOutstandingRequests());
    }

    @ParameterizedTest
    @MethodSource("feeTxChecks")
    void aFeeTxCheckEndsWithAResultForAnAnswerOfAnUnexpectedShape(FeeTxCheck check) throws Exception {
        MempoolService service = newService(addressList(Config.baseCurrencyNetwork().name()));
        // JSON, but the status is no object
        String json = "{\"txid\":\"" + TX_ID + "\",\"status\":\"confirmed\"}";

        TxValidator result = resultOf(check, service, requestWhichAnswers(json), btcFeeTxValidator());

        assertEquals(FeeValidationStatus.NACK_JSON_ERROR, result.getStatus());
        assertEquals(0, service.getOutstandingRequests());
    }

    @ParameterizedTest
    @MethodSource("feeTxChecks")
    void aFeeTxCheckEndsWithAResultIfTheValidationThrows(FeeTxCheck check) throws Exception {
        MempoolService service = newService(addressList(Config.baseCurrencyNetwork().name()));
        DaoStateService daoStateService = mock(DaoStateService.class);
        when(daoStateService.getTx(TX_ID)).thenThrow(new IllegalStateException("test"));
        TxValidator bsqFeeTxValidator = new TxValidator(daoStateService,
                TX_ID,
                Coin.valueOf(1_000_000),
                false,
                700_000);

        TxValidator result = resultOf(check, service, requestWhichAnswers("{}"), bsqFeeTxValidator);

        assertTrue(result.getStatus().fail());
        assertEquals(0, service.getOutstandingRequests());
    }

    // For example a full queue of the executor. Without a result of each attempt the count of the outstanding
    // requests would grow, and at 5 the service makes no check at all.
    @ParameterizedTest
    @MethodSource("feeTxChecks")
    void aFeeTxCheckEndsWithAResultIfNoRequestCanBeDispatched(FeeTxCheck check) throws Exception {
        MempoolService service = newService(addressList(Config.baseCurrencyNetwork().name()));
        MempoolRequest request = mock(MempoolRequest.class);
        doThrow(new RejectedExecutionException("test")).when(request).getTxStatus(any(), eq(TX_ID));
        when(request.switchToAnotherProvider()).thenReturn(true, false);

        TxValidator result = resultOf(check, service, request, btcFeeTxValidator());

        // No block explorer was asked, so nothing is known about the tx
        assertEquals(FeeValidationStatus.NACK_TX_LOOKUP_UNREACHABLE, result.getStatus());
        verify(request, times(2)).getTxStatus(any(), eq(TX_ID));
        assertEquals(0, service.getOutstandingRequests());
    }

    // Only if every block explorer answers that it does not know the tx, the tx does not exist
    @ParameterizedTest
    @MethodSource("feeTxChecks")
    void aFeeTxCheckReportsATxWhichNoBlockExplorerKnowsAsNotFound(FeeTxCheck check) throws Exception {
        MempoolService service = newService(addressList(Config.baseCurrencyNetwork().name()));
        MempoolRequest request = requestWhichFails(txUnknown(), txUnknown());

        TxValidator result = resultOf(check, service, request, btcFeeTxValidator());

        assertEquals(FeeValidationStatus.NACK_BTC_TX_NOT_FOUND, result.getStatus());
        verify(request, times(2)).getTxStatus(any(), eq(TX_ID));
        assertEquals(0, service.getOutstandingRequests());
    }

    // A block explorer which does not answer tells nothing about the tx, also if another one does not know it
    @ParameterizedTest
    @MethodSource("feeTxChecks")
    void aFeeTxCheckWithABlockExplorerWhichDidNotAnswerIsInconclusive(FeeTxCheck check) throws Exception {
        for (MempoolRequest request : List.of(requestWhichFails(timeout(), txUnknown()),
                requestWhichFails(txUnknown(), timeout()),
                requestWhichFails(serverError(), txUnknown()))) {
            MempoolService service = newService(addressList(Config.baseCurrencyNetwork().name()));

            TxValidator result = resultOf(check, service, request, btcFeeTxValidator());

            assertEquals(FeeValidationStatus.NACK_TX_LOOKUP_UNREACHABLE, result.getStatus());
            verify(request, times(2)).getTxStatus(any(), eq(TX_ID));
            assertEquals(0, service.getOutstandingRequests());
        }
    }

    // The filter switch which turned the check off is not read any more
    @Test
    void aFilterDoesNotTurnTheCheckOff() {
        assertTrue(Config.baseCurrencyNetwork().isMainnet(), "The check runs on mainnet only");
        Filter filter = mock(Filter.class);
        when(filter.isDisableMempoolValidation()).thenReturn(true);
        FilterManager filterManager = mock(FilterManager.class);
        when(filterManager.getFilter()).thenReturn(filter);
        DaoStateService daoStateService = mock(DaoStateService.class);
        MempoolService service = new MempoolService(mock(Socks5ProxyProvider.class),
                mock(Config.class),
                mock(Preferences.class),
                new FilterPolicyService(DenyList.empty(), filterManager),
                mock(DaoFacade.class),
                daoStateService,
                mock(BurningManAddressListService.class),
                mock(BtcFeeReceiverList.class),
                mock(BurningManPresentationService.class));
        ManualTimer.clear();
        UserThread.setTimerClass(ManualTimer.class);
        try {
            service.checkTxIsConfirmed("txId", txValidator -> {
            });
        } finally {
            UserThread.setTimerClass(FrameRateTimer.class);
            ManualTimer.clear();
        }

        // The node only skips the check because it has not parsed the DAO blocks, the condition after the switch
        verify(daoStateService).isParseBlockChainComplete();
    }

    @Test
    void theChecksOfOwnOffersLeaveLookupsFreeForOtherChecks() {
        DaoStateService daoStateService = mock(DaoStateService.class);
        when(daoStateService.isParseBlockChainComplete()).thenReturn(true);
        when(daoStateService.getChainHeight()).thenReturn(700_001);
        MempoolService service = new MempoolService(mock(Socks5ProxyProvider.class),
                mock(Config.class),
                mock(Preferences.class),
                mock(FilterPolicyService.class),
                mock(DaoFacade.class),
                daoStateService,
                mock(BurningManAddressListService.class),
                mock(BtcFeeReceiverList.class),
                mock(BurningManPresentationService.class));
        OfferPayload offerPayload = mock(OfferPayload.class);
        when(offerPayload.getBlockHeightAtOfferCreation()).thenReturn(700_000L);
        // A block explorer which does not answer keeps its lookup on its way
        MempoolRequest requestWithoutAnswer = mock(MempoolRequest.class);

        int ownOfferLookups = MempoolService.MAX_OUTSTANDING_REQUESTS -
                MempoolService.REQUESTS_KEPT_FREE_OF_OWN_OFFER_CHECKS;
        for (int i = 0; i < ownOfferLookups; i++) {
            assertTrue(service.canCheckOwnOfferFee(offerPayload));
            service.validateOfferMakerTx(requestWithoutAnswer, btcFeeTxValidator(), result -> {
            });
        }

        assertFalse(service.canCheckOwnOfferFee(offerPayload));
        assertTrue(service.canRequestBeMade());
    }

    private static TxValidator resultOf(FeeTxCheck check,
                                        MempoolService service,
                                        MempoolRequest request,
                                        TxValidator txValidator) throws Exception {
        List<TxValidator> results = new CopyOnWriteArrayList<>();
        CompletableFuture<TxValidator> firstResult = new CompletableFuture<>();
        check.run(service, request, txValidator, result -> {
            results.add(result);
            firstResult.complete(result);
        });
        TxValidator result = firstResult.get(5, TimeUnit.SECONDS);
        assertEquals(List.of(result), results);
        return result;
    }

    private static MempoolRequest requestWhichAnswers(String json) {
        MempoolRequest request = mock(MempoolRequest.class);
        doAnswer(invocation -> {
            SettableFuture<String> future = invocation.getArgument(0);
            future.set(json);
            return null;
        }).when(request).getTxStatus(any(), eq(TX_ID));
        return request;
    }

    // Each attempt fails with the next failure, one attempt per block explorer
    private static MempoolRequest requestWhichFails(Throwable... failures) {
        MempoolRequest request = mock(MempoolRequest.class);
        AtomicInteger attempt = new AtomicInteger();
        doAnswer(invocation -> {
            SettableFuture<String> future = invocation.getArgument(0);
            future.setException(failures[attempt.getAndIncrement()]);
            return null;
        }).when(request).getTxStatus(any(), eq(TX_ID));
        when(request.switchToAnotherProvider()).thenAnswer(invocation -> attempt.get() < failures.length);
        return request;
    }

    // The shape which the http client produces for an answer with HTTP 404
    private static Throwable txUnknown() {
        return new IOException("Request failed", new HttpException("Transaction not found", 404));
    }

    private static Throwable serverError() {
        return new IOException("Request failed", new HttpException("Request failed", 500));
    }

    private static Throwable timeout() {
        return new SocketTimeoutException("Read timed out");
    }

    private static TxValidator btcFeeTxValidator() {
        return new TxValidator(mock(DaoStateService.class),
                TX_ID,
                Coin.valueOf(1_000_000),
                true,
                700_000);
    }

    private static void assertFailedRequest(MempoolService service,
                                            CompletableFuture<?> future,
                                            Class<? extends Throwable> expectedCause) {
        ExecutionException exception = assertThrows(ExecutionException.class,
                () -> future.get(5, TimeUnit.SECONDS));
        assertInstanceOf(expectedCause, exception.getCause());
        assertTrue(future.isCompletedExceptionally());
        assertEquals(0, service.getOutstandingRequests());
    }

    private static MempoolService requestService(String provider) {
        Preferences preferences = mock(Preferences.class);
        when(preferences.getDefaultTxBroadcastServices()).thenReturn(List.of(provider));
        return new MempoolService(mock(Socks5ProxyProvider.class),
                mock(Config.class),
                preferences,
                mock(FilterPolicyService.class),
                mock(DaoFacade.class),
                mock(DaoStateService.class),
                mock(BurningManAddressListService.class),
                mock(BtcFeeReceiverList.class),
                mock(BurningManPresentationService.class));
    }

    private static MempoolService newService(BurningManAddressList addressList) {
        DaoFacade daoFacade = mock(DaoFacade.class);
        when(daoFacade.getAllDonationAddresses()).thenReturn(Set.of(DONATION_ADDRESS));
        BurningManAddressListService burningManAddressListService = mock(BurningManAddressListService.class);
        when(burningManAddressListService.getLatestVersion()).thenReturn(LIST_VERSION);
        when(burningManAddressListService.getAddressList(LIST_VERSION)).thenReturn(addressList);
        BurningManPresentationService burningManPresentationService = mock(BurningManPresentationService.class);
        when(burningManPresentationService.getBurningManCandidatesByName()).thenReturn(Map.of());

        return new MempoolService(mock(Socks5ProxyProvider.class),
                mock(Config.class),
                mock(Preferences.class),
                mock(FilterPolicyService.class),
                daoFacade,
                mock(DaoStateService.class),
                burningManAddressListService,
                new BtcFeeReceiverList(List.of(RECEIVER + "#0.2"), List.of(FORMER_RECEIVER)),
                burningManPresentationService);
    }

    @Test
    void isTxUnknownResponseDetectsWrapped404() {
        // The shape the http client actually produces: HttpException rewrapped into an IOException.
        Throwable wrapped = new IOException("Direct request failed", new HttpException("Transaction not found", 404));

        assertTrue(MempoolService.isTxUnknownResponse(wrapped));
    }

    @Test
    void isTxUnknownResponseDetects404AtAnyDepth() {
        Throwable nested = new RuntimeException("outer",
                new IOException("middle", new HttpException("Transaction not found", 404)));

        assertTrue(MempoolService.isTxUnknownResponse(nested));
    }

    @Test
    void isTxUnknownResponseRejectsTransportFailure() {
        // No HttpException in the chain means we never got an answer, so the tx state stays unknown.
        Throwable connectionFailure = new IOException("Request via SOCKS proxy failed", new SocketTimeoutException());

        assertFalse(MempoolService.isTxUnknownResponse(connectionFailure));
    }

    @Test
    void isTxUnknownResponseRejectsOtherResponseCodes() {
        Throwable serverError = new IOException("Request failed", new HttpException("Request failed", 500));

        assertFalse(MempoolService.isTxUnknownResponse(serverError));
    }

    @Test
    void isTxUnknownResponseHandlesNull() {
        assertFalse(MempoolService.isTxUnknownResponse(null));
    }

    @Test
    void isTxUnknownResponseTerminatesOnCyclicCauseChain() {
        // A cyclic chain must not spin the calling thread, and must not be read as a 404.
        Throwable first = new IOException("first");
        Throwable second = new IOException("second", first);
        first.initCause(second);

        assertFalse(MempoolService.isTxUnknownResponse(first));
    }

    private static BurningManAddressList addressList(String network) {
        return new BurningManAddressList(BurningManAddressList.SCHEMA_VERSION,
                LIST_VERSION,
                network,
                SELECTION_HEIGHT,
                SELECTION_HEIGHT,
                LIST_LEGACY_ADDRESS,
                List.of(new BurningManAddressList.Entry("allowedAddress", 1)));
    }
}
