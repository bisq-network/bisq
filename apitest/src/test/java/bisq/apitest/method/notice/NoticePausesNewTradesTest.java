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

package bisq.apitest.method.notice;

import bisq.apitest.config.TradeTestClient;

import bisq.proto.grpc.GetNoticesReply;
import bisq.proto.grpc.OfferInfo;
import bisq.proto.grpc.PendingNotice;
import bisq.proto.grpc.PendingNoticeEntry;

import io.grpc.Status;
import io.grpc.StatusRuntimeException;

import java.util.List;

import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;

import static bisq.apitest.config.ApiTestConfig.BTC;
import static bisq.apitest.config.ApiTestConfig.USD;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A signed notice reaches the trading nodes through the P2P network and pauses their new trades until their
 * operators have answered it with the API. The answers are kept over a restart, and the operator can withdraw them.
 * See docs/specifications/application/notice-decisions.md. In the compat run Bob is a release from before the
 * notices, which gets none and whose take a paused maker refuses.
 */
@Tag("freshstack")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
public class NoticePausesNewTradesTest extends NoticeScenario {
    private static String noticeId;

    @Test
    @Order(1)
    public void testNoticePausesNewTradesUntilItIsAnswered() {
        boolean bobKnowsNotices = knowsNotices(bobClient);
        OfferInfo offer = placeAlicesSellOffer();
        chain.confirmTx(aliceClient, offer.getOfferFeePaymentTxId());
        awaitBobSeesOffer(offer.getId(), USD);

        publishTradeNotice();

        PendingNotice alicesNotice = awaitPendingNotice(aliceClient, "alice");
        noticeId = alicesNotice.getId();
        assertEquals("TRADE", alicesNotice.getType());
        assertEquals(noticePublisher.getFingerprint(), alicesNotice.getSignerKey());
        // The operator learns that traders are banned, but not who
        assertEquals(List.of(PendingNoticeEntry.newBuilder().setKind("TRADER").build()),
                alicesNotice.getEntriesList());
        GetNoticesReply alicesNotices = aliceClient.getNotices();
        assertEquals("PAUSE", alicesNotices.getArrivalChoice());
        assertEquals(List.of("BSQ_SWAP", "XMR", "OTHER"), alicesNotices.getPausedTradesList());
        assertOfferRefusedByPause();

        // An answer is for the entries which the operator has read, so it names them. The node refuses an answer
        // which names another state of the notice, and the entries wait on.
        StatusRuntimeException staleAnswer = assertThrows(StatusRuntimeException.class,
                () -> aliceClient.answerNotice(alicesNotice.getType(), "0".repeat(64), false));
        assertEquals(Status.Code.FAILED_PRECONDITION, staleAnswer.getStatus().getCode(), staleAnswer.getMessage());
        assertEquals(noticeId, awaitPendingNotice(aliceClient, "alice").getId());
        assertEquals(List.of("BSQ_SWAP", "XMR", "OTHER"), aliceClient.getNotices().getPausedTradesList());

        if (bobKnowsNotices) {
            assertEquals(noticeId, awaitPendingNotice(bobClient, "bob").getId());
            String reason = assertRefused(() -> takeOffer(offer));
            assertTrue(reason.contains("NEW_TRADES_PAUSED"), reason);
            answerNotice(bobClient, "bob", true);
            assertEquals(List.of(), bobClient.getNotices().getPausedTradesList());
        }

        // Alice has not answered, so her node tells the taker that it starts no trades. A release from before the
        // notices does not know that answer and gives up the take as well.
        String reason = assertRefused(() -> takeOffer(offer));
        if (bobKnowsNotices) {
            assertTrue(reason.contains("the maker does not start new trades at the moment"), reason);
        }
        assertEquals(List.of(), bobClient.getOpenTrades());
        assertEquals(List.of(), aliceClient.getOpenTrades());

        // The trade passes whatever the two operators have answered
        answerNotice(aliceClient, "alice", false);
        assertEquals(List.of(), aliceClient.getNotices().getPausedTradesList());
        runV1Trade(offer, true, bobsF2F.getId(), USD, AMOUNT);
    }

    @Test
    @Order(2)
    public void testAnswersAreKeptOverRestartUntilWithdrawn() {
        restart(ALICE_CONTAINER, aliceClient);
        assertEquals(List.of(), aliceClient.getNotices().getPendingNoticesList());
        assertEquals(List.of(), aliceClient.getNotices().getPausedTradesList());

        // The node holds the notice still, so its entries wait again once the answers are withdrawn
        aliceClient.withdrawNoticeAnswers();
        assertEquals(noticeId, awaitPendingNotice(aliceClient, "alice").getId());
        assertOfferRefusedByPause();

        answerNotice(aliceClient, "alice", true);
        assertEquals(List.of(), aliceClient.getNotices().getPausedTradesList());
    }

    @Test
    @Order(3)
    public void testBanListChoiceIsKeptOverRestart() {
        assertFalse(aliceClient.getNotices().hasBanListAccepted());

        aliceClient.setBanListChoice(false);
        restart(ALICE_CONTAINER, aliceClient);

        GetNoticesReply alicesNotices = aliceClient.getNotices();
        assertTrue(alicesNotices.hasBanListAccepted());
        assertFalse(alicesNotices.getBanListAccepted());
    }

    private static void assertOfferRefusedByPause() {
        String reason = assertRefused(NoticeScenario::createAlicesSellOffer);
        assertTrue(reason.contains("paused until you respond to the pending security advisories"), reason);
    }

    private static void takeOffer(OfferInfo offer) {
        TradeTestClient.takeOfferAsBob(bobClient, offer, bobsF2F.getId(), BTC, AMOUNT);
    }
}
