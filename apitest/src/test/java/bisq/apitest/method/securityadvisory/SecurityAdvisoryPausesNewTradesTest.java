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

package bisq.apitest.method.securityadvisory;

import bisq.apitest.config.TradeTestClient;

import bisq.proto.grpc.GetSecurityAdvisoriesReply;
import bisq.proto.grpc.OfferInfo;
import bisq.proto.grpc.PendingSecurityAdvisory;
import bisq.proto.grpc.PendingSecurityAdvisoryEntry;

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
 * A security advisory reaches the trading nodes through the P2P network and pauses their new trades until their
 * operators have answered it with the API. The answers are kept over a restart, and the operator can withdraw them.
 * See docs/specifications/application/security-advisory-decisions.md. In the compat run Bob is a release from before the
 * security advisories, which gets none and whose take a paused maker refuses.
 */
@Tag("freshstack")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
public class SecurityAdvisoryPausesNewTradesTest extends SecurityAdvisoryScenario {
    private static String securityAdvisoryId;

    @Test
    @Order(1)
    public void testSecurityAdvisoryPausesNewTradesUntilItIsAnswered() {
        boolean bobKnowsSecurityAdvisories = knowsSecurityAdvisories(bobClient);
        OfferInfo offer = placeAlicesSellOffer();
        chain.confirmTx(aliceClient, offer.getOfferFeePaymentTxId());
        awaitBobSeesOffer(offer.getId(), USD);

        publishTradeSecurityAdvisory();

        PendingSecurityAdvisory alicesSecurityAdvisory = awaitPendingSecurityAdvisory(aliceClient, "alice");
        securityAdvisoryId = alicesSecurityAdvisory.getId();
        assertEquals("TRADE", alicesSecurityAdvisory.getType());
        assertEquals(securityAdvisoryPublisher.getFingerprint(), alicesSecurityAdvisory.getSignerKey());
        // The operator learns that traders are banned, but not who
        assertEquals(List.of(PendingSecurityAdvisoryEntry.newBuilder().setKind("TRADER").build()),
                alicesSecurityAdvisory.getEntriesList());
        GetSecurityAdvisoriesReply alicesSecurityAdvisories = aliceClient.getSecurityAdvisories();
        assertEquals("PAUSE", alicesSecurityAdvisories.getArrivalChoice());
        assertEquals(List.of("BSQ_SWAP", "XMR", "OTHER"), alicesSecurityAdvisories.getPausedTradesList());
        assertOfferRefusedByPause();

        // An answer is for the entries which the operator has read, so it names them. The node refuses an answer
        // which names another state of the security advisory, and the entries wait on.
        StatusRuntimeException staleAnswer = assertThrows(StatusRuntimeException.class,
                () -> aliceClient.answerSecurityAdvisory(alicesSecurityAdvisory.getType(), "0".repeat(64), false));
        assertEquals(Status.Code.FAILED_PRECONDITION, staleAnswer.getStatus().getCode(), staleAnswer.getMessage());
        assertEquals(securityAdvisoryId, awaitPendingSecurityAdvisory(aliceClient, "alice").getId());
        assertEquals(List.of("BSQ_SWAP", "XMR", "OTHER"), aliceClient.getSecurityAdvisories().getPausedTradesList());

        if (bobKnowsSecurityAdvisories) {
            assertEquals(securityAdvisoryId, awaitPendingSecurityAdvisory(bobClient, "bob").getId());
            String reason = assertRefused(() -> takeOffer(offer));
            assertTrue(reason.contains("NEW_TRADES_PAUSED"), reason);
            answerSecurityAdvisory(bobClient, "bob", true);
            assertEquals(List.of(), bobClient.getSecurityAdvisories().getPausedTradesList());
        }

        // Alice has not answered, so her node tells the taker that it starts no trades. A release from before the
        // security advisories does not know that answer and gives up the take as well.
        String reason = assertRefused(() -> takeOffer(offer));
        if (bobKnowsSecurityAdvisories) {
            assertTrue(reason.contains("the maker does not start new trades at the moment"), reason);
        }
        assertEquals(List.of(), bobClient.getOpenTrades());
        assertEquals(List.of(), aliceClient.getOpenTrades());

        // The trade passes whatever the two operators have answered
        answerSecurityAdvisory(aliceClient, "alice", false);
        assertEquals(List.of(), aliceClient.getSecurityAdvisories().getPausedTradesList());
        runV1Trade(offer, true, bobsF2F.getId(), USD, AMOUNT);
    }

    @Test
    @Order(2)
    public void testAnswersAreKeptOverRestartUntilWithdrawn() {
        restart(ALICE_CONTAINER, aliceClient);
        assertEquals(List.of(), aliceClient.getSecurityAdvisories().getPendingSecurityAdvisoriesList());
        assertEquals(List.of(), aliceClient.getSecurityAdvisories().getPausedTradesList());

        // The node holds the security advisory still, so its entries wait again once the answers are withdrawn
        aliceClient.withdrawSecurityAdvisoryAnswers();
        assertEquals(securityAdvisoryId, awaitPendingSecurityAdvisory(aliceClient, "alice").getId());
        assertOfferRefusedByPause();

        answerSecurityAdvisory(aliceClient, "alice", true);
        assertEquals(List.of(), aliceClient.getSecurityAdvisories().getPausedTradesList());
    }

    @Test
    @Order(3)
    public void testBanListChoiceIsKeptOverRestart() {
        assertFalse(aliceClient.getSecurityAdvisories().hasBanListAccepted());

        aliceClient.setBanListChoice(false);
        restart(ALICE_CONTAINER, aliceClient);

        GetSecurityAdvisoriesReply alicesSecurityAdvisories = aliceClient.getSecurityAdvisories();
        assertTrue(alicesSecurityAdvisories.hasBanListAccepted());
        assertFalse(alicesSecurityAdvisories.getBanListAccepted());
    }

    private static void assertOfferRefusedByPause() {
        String reason = assertRefused(SecurityAdvisoryScenario::createAlicesSellOffer);
        assertTrue(reason.contains("paused until you respond to the pending security advisories"), reason);
    }

    private static void takeOffer(OfferInfo offer) {
        TradeTestClient.takeOfferAsBob(bobClient, offer, bobsF2F.getId(), BTC, AMOUNT);
    }
}
