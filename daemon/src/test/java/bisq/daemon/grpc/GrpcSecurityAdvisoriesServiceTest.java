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

package bisq.daemon.grpc;

import bisq.core.api.CoreApi;
import bisq.core.api.model.SecurityAdvisoryStatus;
import bisq.core.securityadvisory.ArrivalChoice;
import bisq.core.securityadvisory.SecurityAdvisoryEntry;
import bisq.core.securityadvisory.SecurityAdvisorySigners;
import bisq.core.securityadvisory.SecurityAdvisoryType;
import bisq.core.securityadvisory.PendingSecurityAdvisory;
import bisq.core.offer.TradeKind;

import bisq.common.config.Config;

import bisq.proto.grpc.AnswerSecurityAdvisoryReply;
import bisq.proto.grpc.AnswerSecurityAdvisoryRequest;
import bisq.proto.grpc.GetSecurityAdvisoriesReply;
import bisq.proto.grpc.SetBanListChoiceReply;
import bisq.proto.grpc.SetBanListChoiceRequest;
import bisq.proto.grpc.WithdrawSecurityAdvisoryAnswersReply;
import bisq.proto.grpc.WithdrawSecurityAdvisoryAnswersRequest;

import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.StreamObserver;

import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

class GrpcSecurityAdvisoriesServiceTest {
    @Test
    void theReplyLeavesOutTheChoicesWhichAreNotMade() {
        SecurityAdvisoryEntry daoStop = new SecurityAdvisoryEntry(SecurityAdvisoryEntry.Kind.DAO_BELOW_VERSION, "9.9.9");
        GetSecurityAdvisoriesReply reply = GrpcSecurityAdvisoriesService.toReply(new SecurityAdvisoryStatus(
                List.of(new PendingSecurityAdvisory(SecurityAdvisoryType.SOFTWARE, "notice-id", 7,
                        new SecurityAdvisorySigners(new Config()).getSigners(SecurityAdvisoryType.SOFTWARE).get(0),
                        List.of(new SecurityAdvisoryEntry(SecurityAdvisoryEntry.Kind.TRADE_BELOW_VERSION, "9.9.9"), daoStop))),
                List.of(daoStop),
                Optional.empty(),
                Optional.empty(),
                EnumSet.of(TradeKind.XMR, TradeKind.BSQ_SWAP)));

        assertFalse(reply.hasBanListAccepted());
        assertEquals("", reply.getArrivalChoice());
        assertEquals(List.of("BSQ_SWAP", "XMR"), reply.getPausedTradesList());
        assertEquals("SOFTWARE", reply.getPendingSecurityAdvisories(0).getType());
        assertEquals("notice-id", reply.getPendingSecurityAdvisories(0).getId());
        assertEquals(7, reply.getPendingSecurityAdvisories(0).getDate());
        assertEquals("B8A5D214ADFAA387A14C8BCF02AA2BAE387C8307", reply.getPendingSecurityAdvisories(0).getSignerKey());
        assertEquals("TRADE_BELOW_VERSION", reply.getPendingSecurityAdvisories(0).getEntries(0).getKind());
        assertEquals("9.9.9", reply.getPendingSecurityAdvisories(0).getEntries(0).getValue());
        assertFalse(reply.getPendingSecurityAdvisories(0).getEntries(0).getStopGoesOn());
        assertEquals("DAO_BELOW_VERSION", reply.getPendingSecurityAdvisories(0).getEntries(1).getKind());
        assertTrue(reply.getPendingSecurityAdvisories(0).getEntries(1).getStopGoesOn());

        assertEquals("PAUSE", GrpcSecurityAdvisoriesService.toReply(new SecurityAdvisoryStatus(List.of(), List.of(), Optional.of(true),
                Optional.of(ArrivalChoice.PAUSE), Set.of())).getArrivalChoice());
    }

    // An absent value must not count as a rejection
    @Test
    void anAnswerWhichDoesNotSayWhetherTheEntriesAreAcceptedIsRefused() {
        CoreApi coreApi = mock(CoreApi.class);
        GrpcSecurityAdvisoriesService service = new GrpcSecurityAdvisoriesService(coreApi, new GrpcExceptionHandler());
        @SuppressWarnings("unchecked")
        StreamObserver<AnswerSecurityAdvisoryReply> responseObserver = mock(StreamObserver.class);
        AnswerSecurityAdvisoryRequest.Builder request = AnswerSecurityAdvisoryRequest.newBuilder().setType("SOFTWARE").setId("notice-id");

        StatusRuntimeException error = assertThrows(StatusRuntimeException.class,
                () -> service.answerSecurityAdvisory(request.build(), responseObserver));

        assertEquals(Status.Code.INVALID_ARGUMENT, error.getStatus().getCode());
        verify(coreApi, never()).answerSecurityAdvisory(any(), any(), anyBoolean());

        service.answerSecurityAdvisory(request.setAccept(false).build(), responseObserver);

        verify(coreApi).answerSecurityAdvisory("SOFTWARE", "notice-id", false);
    }

    @Test
    void theAnswersCanBeWithdrawn() {
        CoreApi coreApi = mock(CoreApi.class);
        @SuppressWarnings("unchecked")
        StreamObserver<WithdrawSecurityAdvisoryAnswersReply> responseObserver = mock(StreamObserver.class);

        new GrpcSecurityAdvisoriesService(coreApi, new GrpcExceptionHandler())
                .withdrawSecurityAdvisoryAnswers(WithdrawSecurityAdvisoryAnswersRequest.getDefaultInstance(), responseObserver);

        verify(coreApi).withdrawSecurityAdvisoryAnswers();
        verify(responseObserver).onCompleted();
    }

    // An absent value must not turn the ban list off
    @Test
    void aBanListChoiceWithoutAValueIsRefused() {
        CoreApi coreApi = mock(CoreApi.class);
        GrpcSecurityAdvisoriesService service = new GrpcSecurityAdvisoriesService(coreApi, new GrpcExceptionHandler());
        @SuppressWarnings("unchecked")
        StreamObserver<SetBanListChoiceReply> responseObserver = mock(StreamObserver.class);

        assertThrows(StatusRuntimeException.class, () -> service.setBanListChoice(
                SetBanListChoiceRequest.getDefaultInstance(), responseObserver));
        verify(coreApi, never()).setBanListChoice(anyBoolean());

        service.setBanListChoice(SetBanListChoiceRequest.newBuilder().setAccept(false).build(), responseObserver);
        verify(coreApi).setBanListChoice(false);
    }
}
