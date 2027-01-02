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

import bisq.core.securityadvisory.SecurityAdvisory;
import bisq.core.securityadvisory.SecurityAdvisorySigners;
import bisq.core.securityadvisory.SecurityAdvisoryStore;
import bisq.core.securityadvisory.SoftwareSecurityAdvisory;

import bisq.proto.grpc.OfferInfo;

import java.nio.charset.StandardCharsets;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;

import java.util.Base64;
import java.util.List;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static bisq.apitest.config.ApiTestConfig.USD;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * A node keeps a security advisory until a newer one replaces it, also when the security advisory has left the P2P network. So a security advisory
 * which a node has only in its own store holds a running trade from the start of the node on. See
 * docs/specifications/application/security-advisories.md and docs/specifications/trade/trade-holds.md.
 * <p>
 * The security advisory of this test was never published, so only Alice has it. It is a software security advisory with a signature made
 * by GnuPG, while the other security advisory tests publish trade security advisories which they sign themselves. Alice buys BTC here, so
 * she is the trader whom the hold stops from paying.
 */
@Tag("freshstack")
public class StoredSecurityAdvisoryHoldsTradeTest extends SecurityAdvisoryScenario {
    // The store of Alice in her container, see APP_DATA_DIR and APP_NAME in apitest/docker/entrypoint.sh
    private static final String SECURITY_ADVISORY_STORE = "/bisq/data/bisq-BTC_REGTEST_Alice/btc_regtest/db/SecurityAdvisoryStore";

    @Test
    public void testStoredSecurityAdvisoryHoldsTradeFromTheStartOn() throws IOException {
        OfferInfo offer = placeAlicesBuyOffer();
        String tradeId = takeOfferAndConfirmDeposit(offer, bobsF2F.getId(), USD, AMOUNT).getTradeId();
        awaitCond(() -> aliceClient.getTrade(tradeId).getIsDepositConfirmed(), "alice sees deposit confirmed");
        assertFalse(isOnHold(aliceClient, tradeId));

        DaoTestUtils.stopContainer(ALICE_CONTAINER);
        try {
            storeSoftwareSecurityAdvisory();
        } finally {
            DaoTestUtils.startContainer(ALICE_CONTAINER);
        }
        chain.awaitRestartedAtTip(aliceClient, ALICE_CONTAINER);

        // The API answers before the node has initialized its trades
        awaitCond(() -> isOnHold(aliceClient, tradeId), "alice holds the trade after the restart");
        assertEquals("SOFTWARE", awaitPendingSecurityAdvisory(aliceClient, "alice").getType());
        assertRefusedByHold(aliceClient, tradeId, () -> aliceClient.confirmPaymentStarted(tradeId));
        assertFalse(aliceClient.getTrade(tradeId).getIsPaymentStartedMessageSent());

        // Alice does not follow the security advisory, which would stop her API among others
        answerSecurityAdvisory(aliceClient, "alice", false);
        awaitCond(() -> !isOnHold(aliceClient, tradeId), "the hold of alice has ended");
        aliceClient.confirmPaymentStarted(tradeId);
        awaitCond(() -> bobClient.getTrade(tradeId).getIsPaymentStartedMessageSent(), "bob sees payment started");
        confirmPaymentReceivedAndClose(tradeId, aliceClient, bobClient);
    }

    // Writes a store with the security advisory of SecurityAdvisorySignersTest, which the developer key has signed for regtest, into the
    // volume of the stopped node. A stored security advisory applies whatever its age, so the fixed date of the security advisory is fine.
    private static void storeSoftwareSecurityAdvisory() throws IOException {
        SecurityAdvisory securityAdvisory = new SecurityAdvisory("BTC_REGTEST", 1, new SoftwareSecurityAdvisory("99.0.0", "", true, false, true, false, false));
        SecurityAdvisoryStore store = new SecurityAdvisoryStore();
        try (InputStream input = StoredSecurityAdvisoryHoldsTradeTest.class
                .getResourceAsStream("/notices/software-notice-signature.asc")) {
            assertNotNull(input, "signature of the notice");
            String signature = new String(input.readAllBytes(), StandardCharsets.UTF_8);
            store.getSignedSecurityAdvisories().add(SecurityAdvisorySigners.withPgpSignature(securityAdvisory, signature));
        }
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        store.toProtoMessage().writeDelimitedTo(bytes);

        // A throw-away container with the image and the volumes of Alice writes the file as her node would
        String image = DaoTestUtils.runDocker(List.of("inspect", "--format", "{{.Config.Image}}", ALICE_CONTAINER))
                .trim();
        DaoTestUtils.runDocker(List.of("run", "--rm", "--network", "none", "--volumes-from", ALICE_CONTAINER,
                "--entrypoint", "sh", image, "-c", "printf '%s' \"$1\" | base64 -d > \"$2\"", "sh",
                Base64.getEncoder().encodeToString(bytes.toByteArray()), SECURITY_ADVISORY_STORE));
    }
}
