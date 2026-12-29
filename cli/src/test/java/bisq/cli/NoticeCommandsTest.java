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

import bisq.proto.grpc.AnswerNoticeReply;
import bisq.proto.grpc.AnswerNoticeRequest;
import bisq.proto.grpc.GetNoticesReply;
import bisq.proto.grpc.GetNoticesRequest;
import bisq.proto.grpc.NoticesGrpc;
import bisq.proto.grpc.PendingNotice;
import bisq.proto.grpc.PendingNoticeEntry;
import bisq.proto.grpc.SetBanListChoiceReply;
import bisq.proto.grpc.SetBanListChoiceRequest;
import bisq.proto.grpc.WithdrawNoticeAnswersReply;
import bisq.proto.grpc.WithdrawNoticeAnswersRequest;

import io.grpc.Server;
import io.grpc.netty.shaded.io.grpc.netty.NettyServerBuilder;
import io.grpc.stub.StreamObserver;

import com.google.protobuf.Message;

import java.net.InetAddress;
import java.net.InetSocketAddress;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class NoticeCommandsTest {
    private final List<Message> requests = new ArrayList<>();
    private GetNoticesReply notices = GetNoticesReply.getDefaultInstance();
    private Server server;

    @BeforeEach
    void setUp() throws Exception {
        server = NettyServerBuilder.forAddress(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0))
                .addService(new NoticesGrpc.NoticesImplBase() {
                    @Override
                    public void getNotices(GetNoticesRequest request, StreamObserver<GetNoticesReply> observer) {
                        reply(request, notices, observer);
                    }

                    @Override
                    public void answerNotice(AnswerNoticeRequest request, StreamObserver<AnswerNoticeReply> observer) {
                        reply(request, AnswerNoticeReply.getDefaultInstance(), observer);
                    }

                    @Override
                    public void withdrawNoticeAnswers(WithdrawNoticeAnswersRequest request,
                                                      StreamObserver<WithdrawNoticeAnswersReply> observer) {
                        reply(request, WithdrawNoticeAnswersReply.getDefaultInstance(), observer);
                    }

                    @Override
                    public void setBanListChoice(SetBanListChoiceRequest request,
                                                 StreamObserver<SetBanListChoiceReply> observer) {
                        reply(request, SetBanListChoiceReply.getDefaultInstance(), observer);
                    }
                })
                .build()
                .start();
    }

    @AfterEach
    void tearDown() {
        server.shutdownNow();
    }

    @Test
    void showsTheWaitingNoticesAndTheChoices() {
        notices = GetNoticesReply.newBuilder()
                .setArrivalChoice("PAUSE")
                .setBanListAccepted(false)
                .addPausedTrades("BSQ_SWAP")
                .addPausedTrades("XMR")
                .addPendingNotices(PendingNotice.newBuilder()
                        .setType("SOFTWARE")
                        .setId("notice-id")
                        .setDate(0)
                        .setSignerKey("ABCD")
                        .addEntries(PendingNoticeEntry.newBuilder()
                                .setKind("TRADE_BELOW_VERSION")
                                .setValue("1.10.14")
                                .setStopGoesOn(true))
                        .addEntries(PendingNoticeEntry.newBuilder().setKind("BSQ_SWAP")))
                .addPendingNotices(PendingNotice.newBuilder()
                        .setType("NODE")
                        .setId("other-id")
                        .setDate(0)
                        .setSignerKey("ABCD")
                        .addEntries(PendingNoticeEntry.newBuilder().setKind("SEED_NODE").setValue("a.onion:8000")))
                .build();

        assertEquals("""
                New Security Advisories: PAUSE
                Trading exclusion list:  disabled
                Paused trades:           BSQ_SWAP, XMR

                Advisory type: SOFTWARE
                Advisory ID:   notice-id
                Issued:        1970-01-01T00:00:00Z
                Signing key:   ABCD
                Entries:
                  TRADE_BELOW_VERSION 1.10.14 (This restriction stays in effect until you decide. Declining lifts it.)
                  BSQ_SWAP

                Advisory type: NODE
                Advisory ID:   other-id
                Issued:        1970-01-01T00:00:00Z
                Signing key:   ABCD
                Entries:
                  SEED_NODE a.onion:8000 (restart after accepting to exclude this default node)
                """, run("getnotices"));
    }

    // The ban list applies until the operator has chosen, which is not the same as a rejection
    @Test
    void saysThatTheBanListIsNotChosenYet() {
        notices = GetNoticesReply.newBuilder().setArrivalChoice("ACCEPT").build();

        assertEquals("""
                New Security Advisories: ACCEPT
                Trading exclusion list:  enabled until you decide
                Paused trades:           none

                No Security Advisories need a response.
                """, run("getnotices"));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void answersOneNotice(boolean accept) {
        assertEquals(accept ? "Security Advisory accepted\n" : "Security Advisory declined\n",
                run("answernotice", "--notice-type=trade", "--notice-id=notice-id", "--accept=" + accept));

        assertEquals(List.of(AnswerNoticeRequest.newBuilder()
                .setType("TRADE")
                .setId("notice-id")
                .setAccept(accept)
                .build()), requests);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void setsTheBanListChoice(boolean accept) {
        assertEquals(accept ? "trading exclusion list enabled\n" : "trading exclusion list disabled\n",
                run("setbanlistchoice", "--accept=" + accept));

        assertEquals(List.of(SetBanListChoiceRequest.newBuilder().setAccept(accept).build()), requests);
    }

    @Test
    void withdrawsTheAnswers() {
        assertEquals("Security Advisory responses reset\n", run("withdrawnoticeanswers"));

        assertEquals(List.of(WithdrawNoticeAnswersRequest.getDefaultInstance()), requests);
    }

    // A typing error must not count as a rejection
    @Test
    void anUnclearChoiceIsNotSent() {
        assertRefused("--accept must be true or false, not 'yes'", "setbanlistchoice", "--accept=yes");
        assertRefused("no choice specified, use --accept=<true|false>", "setbanlistchoice");
        assertRefused("no choice specified, use --accept=<true|false>",
                "answernotice", "--notice-type=trade", "--notice-id=notice-id");
        assertRefused("missing Security Advisory type, use --notice-type", "answernotice", "--notice-id=notice-id", "--accept=true");
        assertRefused("missing Security Advisory ID, use --notice-id", "answernotice", "--notice-type=trade", "--accept=true");
    }

    private void assertRefused(String message, String... command) {
        assertEquals(message, assertThrows(RuntimeException.class, () -> run(command)).getMessage());
        assertEquals(List.of(), requests);
    }

    private String run(String... command) {
        List<String> args = new ArrayList<>(List.of("--password=xyz", "--port=" + server.getPort()));
        args.addAll(List.of(command));
        PrintStream stdout = System.out;
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        System.setOut(new PrintStream(output, true, UTF_8));
        try {
            CliMain.run(args.toArray(new String[0]));
        } finally {
            System.setOut(stdout);
        }
        return output.toString(UTF_8).replace("\r\n", "\n");
    }

    private <T> void reply(Message request, T reply, StreamObserver<T> observer) {
        requests.add(request);
        observer.onNext(reply);
        observer.onCompleted();
    }
}
