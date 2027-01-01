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

import bisq.seednode.SeedNodeMain;

import bisq.core.dao.governance.blindvote.BlindVoteListService;
import bisq.core.dao.state.DaoStateService;
import bisq.core.dao.state.model.blockchain.TxType;
import bisq.core.dao.state.model.governance.DaoPhase;
import bisq.core.securityadvisory.SecurityAdvisoryService;
import bisq.core.securityadvisory.SignedSecurityAdvisory;

import bisq.common.UserThread;

import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * The seed node of the Docker test stack. It shows its blind votes, taken on its DAO parsing thread, and publishes a
 * security advisory which a test sends, as the desktop application of a signer does.
 */
public class RegtestSeedNode extends SeedNodeMain {
    public static void main(String[] args) {
        new RegtestSeedNode().execute(args);
    }

    @Override
    protected void startApplication() {
        super.startApplication();
        var dao = injector.getInstance(DaoStateService.class);
        var votes = injector.getInstance(BlindVoteListService.class);
        try {
            var server = HttpServer.create(new InetSocketAddress(5124), 0);
            server.createContext("/blind-votes", exchange -> {
                try (exchange) {
                    String counts = CompletableFuture.supplyAsync(() -> snapshot(dao, votes), UserThread::execute)
                            .completeOnTimeout(null, 1, TimeUnit.SECONDS).join();
                    if (counts == null) {
                        exchange.sendResponseHeaders(503, -1);
                        return;
                    }
                    byte[] body = counts.getBytes(StandardCharsets.US_ASCII);
                    exchange.sendResponseHeaders(200, body.length);
                    exchange.getResponseBody().write(body);
                }
            });
            server.createContext("/publish-notice", exchange -> {
                try (exchange) {
                    byte[] request = exchange.getRequestBody().readAllBytes();
                    String error = CompletableFuture.supplyAsync(() -> publish(request), UserThread::execute)
                            .completeOnTimeout("The seed node did not publish the notice in time", 10, TimeUnit.SECONDS)
                            .join();
                    byte[] body = error.getBytes(StandardCharsets.UTF_8);
                    exchange.sendResponseHeaders(error.isEmpty() ? 200 : 500, body.length == 0 ? -1 : body.length);
                    exchange.getResponseBody().write(body);
                }
            });
            server.start();
        } catch (IOException e) {
            throw new UncheckedIOException("Could not start the HTTP server of the test seed", e);
        }
    }

    // Returns the reason why the security advisory was not published, or an empty text
    private String publish(byte[] serializedSignedSecurityAdvisory) {
        try {
            SignedSecurityAdvisory signedSecurityAdvisory = SignedSecurityAdvisory.fromProto(protobuf.SignedSecurityAdvisory.parseFrom(serializedSignedSecurityAdvisory));
            SecurityAdvisoryService securityAdvisoryService = injector.getInstance(SecurityAdvisoryService.class);
            securityAdvisoryService.publish(signedSecurityAdvisory, securityAdvisoryService.getSecurityAdvisoryId(signedSecurityAdvisory.getSecurityAdvisory().getType()));
            return "";
        } catch (Exception e) {
            return e.toString();
        }
    }

    private static String snapshot(DaoStateService dao, BlindVoteListService votes) {
        var cycle = dao.getCurrentCycle();
        if (!dao.isParseBlockChainComplete() || cycle == null) return null;

        long expected = dao.getUnorderedTxStream()
                .filter(tx -> tx.getTxType() == TxType.BLIND_VOTE)
                .filter(tx -> cycle.isInPhase(tx.getBlockHeight(), DaoPhase.Phase.BLIND_VOTE))
                .count();
        int received = votes.getBlindVotesInPhaseAndCycle().size();
        return dao.getChainHeight() + " " + expected + " " + received;
    }
}
