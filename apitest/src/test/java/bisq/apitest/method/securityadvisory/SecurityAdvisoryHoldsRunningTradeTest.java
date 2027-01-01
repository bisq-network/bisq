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

import bisq.proto.grpc.OfferInfo;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static bisq.apitest.config.ApiTestConfig.USD;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * A security advisory which arrives during a trade holds the trade at each trader until the operator of the node has answered
 * it. The node finds the hold again after a restart, and it takes the messages of the peer during the hold. See
 * docs/specifications/trade/trade-holds.md. In the compat run Bob is a release from before the security advisories, whose trade
 * goes on while Alice holds hers.
 */
@Tag("freshstack")
public class SecurityAdvisoryHoldsRunningTradeTest extends SecurityAdvisoryScenario {

    @Test
    public void testSecurityAdvisoryHoldsTradeUntilEachTraderHasAnswered() {
        boolean bobKnowsSecurityAdvisories = knowsSecurityAdvisories(bobClient);
        OfferInfo offer = placeAlicesSellOffer();
        String tradeId = takeOfferAndConfirmDeposit(offer, bobsF2F.getId(), USD, AMOUNT).getTradeId();
        awaitCond(() -> aliceClient.getTrade(tradeId).getIsDepositConfirmed(), "alice sees deposit confirmed");

        publishTradeSecurityAdvisory();
        awaitCond(() -> isOnHold(aliceClient, tradeId), "alice holds the trade");

        if (bobKnowsSecurityAdvisories) {
            awaitCond(() -> isOnHold(bobClient, tradeId), "bob holds the trade");
            assertRefusedByHold(bobClient, tradeId, () -> bobClient.confirmPaymentStarted(tradeId));

            restart(BOB_CONTAINER, bobClient);
            awaitCond(() -> isOnHold(bobClient, tradeId), "bob holds the trade after the restart");
            assertRefusedByHold(bobClient, tradeId, () -> bobClient.confirmPaymentStarted(tradeId));

            answerSecurityAdvisory(bobClient, "bob", true);
            awaitCond(() -> !isOnHold(bobClient, tradeId), "the hold of bob has ended");
        }

        restart(ALICE_CONTAINER, aliceClient);
        awaitCond(() -> isOnHold(aliceClient, tradeId), "alice holds the trade after the restart");
        bobClient.confirmPaymentStarted(tradeId);

        // Alice takes the message of Bob during her hold, but she does not pay out
        awaitCond(() -> aliceClient.getTrade(tradeId).getIsPaymentStartedMessageSent(),
                "alice sees payment-started during her hold");
        assertRefusedByHold(aliceClient, tradeId, () -> aliceClient.confirmPaymentReceived(tradeId));
        assertEquals("", aliceClient.getTrade(tradeId).getPayoutTxId());

        answerSecurityAdvisory(aliceClient, "alice", false);
        awaitCond(() -> !isOnHold(aliceClient, tradeId), "the hold of alice has ended");
        confirmPaymentReceivedAndClose(tradeId, bobClient, aliceClient);
    }
}
