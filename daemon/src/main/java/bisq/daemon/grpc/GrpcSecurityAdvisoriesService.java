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

import bisq.proto.grpc.AnswerSecurityAdvisoryReply;
import bisq.proto.grpc.AnswerSecurityAdvisoryRequest;
import bisq.proto.grpc.GetSecurityAdvisoriesReply;
import bisq.proto.grpc.GetSecurityAdvisoriesRequest;
import bisq.proto.grpc.PendingSecurityAdvisory;
import bisq.proto.grpc.PendingSecurityAdvisoryEntry;
import bisq.proto.grpc.SetBanListChoiceReply;
import bisq.proto.grpc.SetBanListChoiceRequest;
import bisq.proto.grpc.WithdrawSecurityAdvisoryAnswersReply;
import bisq.proto.grpc.WithdrawSecurityAdvisoryAnswersRequest;

import io.grpc.ServerInterceptor;
import io.grpc.stub.StreamObserver;

import javax.inject.Inject;

import java.util.HashMap;
import java.util.Optional;

import lombok.extern.slf4j.Slf4j;

import static bisq.daemon.grpc.interceptor.GrpcServiceRateMeteringConfig.getCustomRateMeteringInterceptor;
import static bisq.proto.grpc.SecurityAdvisoriesGrpc.SecurityAdvisoriesImplBase;
import static bisq.proto.grpc.SecurityAdvisoriesGrpc.getAnswerSecurityAdvisoryMethod;
import static bisq.proto.grpc.SecurityAdvisoriesGrpc.getGetSecurityAdvisoriesMethod;
import static bisq.proto.grpc.SecurityAdvisoriesGrpc.getSetBanListChoiceMethod;
import static bisq.proto.grpc.SecurityAdvisoriesGrpc.getWithdrawSecurityAdvisoryAnswersMethod;
import static com.google.common.base.Preconditions.checkArgument;
import static java.util.concurrent.TimeUnit.SECONDS;



import bisq.daemon.grpc.interceptor.CallRateMeteringInterceptor;
import bisq.daemon.grpc.interceptor.GrpcCallRateMeter;

@Slf4j
class GrpcSecurityAdvisoriesService extends SecurityAdvisoriesImplBase {
    private final CoreApi coreApi;
    private final GrpcExceptionHandler exceptionHandler;

    @Inject
    public GrpcSecurityAdvisoriesService(CoreApi coreApi, GrpcExceptionHandler exceptionHandler) {
        this.coreApi = coreApi;
        this.exceptionHandler = exceptionHandler;
    }

    @Override
    public void getSecurityAdvisories(GetSecurityAdvisoriesRequest req, StreamObserver<GetSecurityAdvisoriesReply> responseObserver) {
        try {
            responseObserver.onNext(toReply(coreApi.getSecurityAdvisoryStatus()));
            responseObserver.onCompleted();
        } catch (Throwable cause) {
            exceptionHandler.handleException(log, cause, responseObserver);
        }
    }

    @Override
    public void answerSecurityAdvisory(AnswerSecurityAdvisoryRequest req, StreamObserver<AnswerSecurityAdvisoryReply> responseObserver) {
        try {
            // An absent value would otherwise count as a rejection
            checkArgument(req.hasAccept(), "set accept to true or false for this Security Advisory");
            coreApi.answerSecurityAdvisory(req.getType(), req.getId(), req.getAccept());
            responseObserver.onNext(AnswerSecurityAdvisoryReply.newBuilder().build());
            responseObserver.onCompleted();
        } catch (Throwable cause) {
            exceptionHandler.handleException(log, cause, responseObserver);
        }
    }

    @Override
    public void withdrawSecurityAdvisoryAnswers(WithdrawSecurityAdvisoryAnswersRequest req,
                                      StreamObserver<WithdrawSecurityAdvisoryAnswersReply> responseObserver) {
        try {
            coreApi.withdrawSecurityAdvisoryAnswers();
            responseObserver.onNext(WithdrawSecurityAdvisoryAnswersReply.newBuilder().build());
            responseObserver.onCompleted();
        } catch (Throwable cause) {
            exceptionHandler.handleException(log, cause, responseObserver);
        }
    }

    @Override
    public void setBanListChoice(SetBanListChoiceRequest req, StreamObserver<SetBanListChoiceReply> responseObserver) {
        try {
            checkArgument(req.hasAccept(), "set accept to true or false for the trading exclusion list");
            coreApi.setBanListChoice(req.getAccept());
            responseObserver.onNext(SetBanListChoiceReply.newBuilder().build());
            responseObserver.onCompleted();
        } catch (Throwable cause) {
            exceptionHandler.handleException(log, cause, responseObserver);
        }
    }

    static GetSecurityAdvisoriesReply toReply(SecurityAdvisoryStatus status) {
        GetSecurityAdvisoriesReply.Builder builder = GetSecurityAdvisoriesReply.newBuilder()
                .setArrivalChoice(status.arrivalChoice().map(Enum::name).orElse(""))
                .addAllPausedTrades(status.pausedTrades().stream().sorted().map(Enum::name).toList());
        status.banListAccepted().ifPresent(builder::setBanListAccepted);
        status.pendingSecurityAdvisories().forEach(securityAdvisory -> builder.addPendingSecurityAdvisories(PendingSecurityAdvisory.newBuilder()
                .setType(securityAdvisory.type().name())
                .setId(securityAdvisory.id())
                .setDate(securityAdvisory.date())
                .setSignerKey(securityAdvisory.signer().getId())
                .addAllEntries(securityAdvisory.entries().stream()
                        .map(entry -> PendingSecurityAdvisoryEntry.newBuilder()
                                .setKind(entry.kind().name())
                                .setValue(entry.value())
                                .setStopGoesOn(status.stopsWhichGoOn().contains(entry))
                                .build())
                        .toList())));
        return builder.build();
    }

    final ServerInterceptor[] interceptors() {
        Optional<ServerInterceptor> rateMeteringInterceptor = rateMeteringInterceptor();
        return rateMeteringInterceptor.map(serverInterceptor ->
                new ServerInterceptor[]{serverInterceptor}).orElseGet(() -> new ServerInterceptor[0]);
    }

    final Optional<ServerInterceptor> rateMeteringInterceptor() {
        return getCustomRateMeteringInterceptor(coreApi.getConfig().appDataDir, this.getClass())
                .or(() -> Optional.of(CallRateMeteringInterceptor.valueOf(
                        new HashMap<>() {{
                            put(getGetSecurityAdvisoriesMethod().getFullMethodName(), new GrpcCallRateMeter(1, SECONDS));
                            put(getAnswerSecurityAdvisoryMethod().getFullMethodName(), new GrpcCallRateMeter(1, SECONDS));
                            put(getWithdrawSecurityAdvisoryAnswersMethod().getFullMethodName(), new GrpcCallRateMeter(1, SECONDS));
                            put(getSetBanListChoiceMethod().getFullMethodName(), new GrpcCallRateMeter(1, SECONDS));
                        }}
                )));
    }
}
