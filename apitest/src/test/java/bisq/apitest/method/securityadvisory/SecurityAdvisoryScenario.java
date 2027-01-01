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

import bisq.apitest.dao.DaoTestUtils;
import bisq.apitest.method.trade.DockerTradeTest;

import bisq.core.securityadvisory.TradeSecurityAdvisory;

import bisq.cli.GrpcClient;

import bisq.proto.grpc.OfferInfo;
import bisq.proto.grpc.PendingSecurityAdvisory;

import io.grpc.Status;
import io.grpc.StatusRuntimeException;

import java.util.List;

import org.junit.jupiter.api.function.Executable;

import static bisq.apitest.config.ApiTestConfig.BTC;
import static bisq.apitest.config.ApiTestConfig.USD;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static protobuf.OfferDirection.BUY;
import static protobuf.OfferDirection.SELL;

/**
 * Base of the tests with a security advisory. A security advisory stays in the P2P network until its expiry, so each such test
 * needs a fresh stack. The nodes of the stack start with the option onNotice=pause, see apitest/docker/entrypoint.sh.
 */
abstract class SecurityAdvisoryScenario extends DockerTradeTest {
    // container_name of the trading nodes in apitest/docker/dao-compose.yml
    protected static final String ALICE_CONTAINER = "alice";
    protected static final String BOB_CONTAINER = "bob";
    protected static final long AMOUNT = 1_250_000L;
    private static final String FIXED_PRICE = "50000";

    protected static final SecurityAdvisoryPublisher securityAdvisoryPublisher = new SecurityAdvisoryPublisher();

    /**
     * A trade security advisory with a banned trader who takes no part in the test. Each node asks its operator about it.
     */
    protected static void publishTradeSecurityAdvisory() {
        securityAdvisoryPublisher.publish(new TradeSecurityAdvisory(List.of("unrelated-trader.onion:9999"), List.of()));
    }

    /**
     * Alice offers to sell BTC for USD, so Bob buys BTC in the trade.
     */
    protected static OfferInfo placeAlicesSellOffer() {
        ensureF2FAccounts("US");
        return DaoTestUtils.placeV1OfferWhenReady(() -> createAlicesSellOffer());
    }

    protected static OfferInfo createAlicesSellOffer() {
        return aliceClient.createFixedPricedOffer(SELL.name(), USD, AMOUNT, AMOUNT, FIXED_PRICE,
                defaultBuyerSecurityDepositPct.get(), alicesF2F.getId(), BTC);
    }

    /**
     * Alice offers to buy BTC for USD, so she is the one who pays in the trade.
     */
    protected static OfferInfo placeAlicesBuyOffer() {
        ensureF2FAccounts("US");
        return DaoTestUtils.placeV1OfferWhenReady(() -> aliceClient.createFixedPricedOffer(BUY.name(), USD, AMOUNT,
                AMOUNT, FIXED_PRICE, defaultBuyerSecurityDepositPct.get(), alicesF2F.getId(), BTC));
    }

    /**
     * @return the entries of the security advisory which wait for the answer of the operator, once the security advisory has arrived
     */
    protected static PendingSecurityAdvisory awaitPendingSecurityAdvisory(GrpcClient client, String label) {
        awaitCond(() -> client.getSecurityAdvisories().getPendingSecurityAdvisoriesCount() == 1, label + " asks about the notice");
        return client.getSecurityAdvisories().getPendingSecurityAdvisories(0);
    }

    protected static void answerSecurityAdvisory(GrpcClient client, String label, boolean accept) {
        PendingSecurityAdvisory pendingSecurityAdvisory = awaitPendingSecurityAdvisory(client, label);
        client.answerSecurityAdvisory(pendingSecurityAdvisory.getType(), pendingSecurityAdvisory.getId(), accept);
        assertEquals(0, client.getSecurityAdvisories().getPendingSecurityAdvisoriesCount(), label + " has answered the notice");
    }

    /**
     * In the compat run Bob runs a release. A release from before the security advisories takes no security advisory from the network and
     * has no API for them.
     */
    protected static boolean knowsSecurityAdvisories(GrpcClient client) {
        try {
            client.getSecurityAdvisories();
            return true;
        } catch (StatusRuntimeException e) {
            if (e.getStatus().getCode() == Status.Code.UNIMPLEMENTED) {
                return false;
            }
            throw e;
        }
    }

    protected static boolean isOnHold(GrpcClient client, String tradeId) {
        return !client.getTrade(tradeId).getHold().isEmpty();
    }

    protected static void restart(String container, GrpcClient client) {
        DaoTestUtils.stopContainer(container);
        DaoTestUtils.startContainer(container);
        chain.awaitRestartedAtTip(client, container);
    }

    /**
     * @return the reason which the node gives for the refusal
     */
    protected static String assertRefused(Executable call) {
        return String.valueOf(assertThrows(RuntimeException.class, call).getMessage());
    }

    // The buyer must not pay during a hold, so the node reports neither a payment nor its receipt. It refuses with
    // the same status for other reasons, so the refusal has to give the hold which the trade names.
    protected static void assertRefusedByHold(GrpcClient client, String tradeId, Executable call) {
        StatusRuntimeException exception = assertThrows(StatusRuntimeException.class, call);
        assertEquals(Status.Code.FAILED_PRECONDITION, exception.getStatus().getCode(), exception.getMessage());
        assertEquals(client.getTrade(tradeId).getHold(), exception.getStatus().getDescription());
    }
}
