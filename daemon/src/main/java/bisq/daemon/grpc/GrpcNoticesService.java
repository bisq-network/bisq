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
import bisq.core.api.model.NoticeStatus;

import bisq.proto.grpc.AnswerNoticeReply;
import bisq.proto.grpc.AnswerNoticeRequest;
import bisq.proto.grpc.GetNoticesReply;
import bisq.proto.grpc.GetNoticesRequest;
import bisq.proto.grpc.PendingNotice;
import bisq.proto.grpc.PendingNoticeEntry;
import bisq.proto.grpc.SetNoticeChoicesReply;
import bisq.proto.grpc.SetNoticeChoicesRequest;
import bisq.proto.grpc.WithdrawNoticeAnswersReply;
import bisq.proto.grpc.WithdrawNoticeAnswersRequest;

import io.grpc.ServerInterceptor;
import io.grpc.stub.StreamObserver;

import javax.inject.Inject;

import java.util.HashMap;
import java.util.Optional;

import lombok.extern.slf4j.Slf4j;

import static bisq.daemon.grpc.interceptor.GrpcServiceRateMeteringConfig.getCustomRateMeteringInterceptor;
import static bisq.proto.grpc.NoticesGrpc.NoticesImplBase;
import static bisq.proto.grpc.NoticesGrpc.getAnswerNoticeMethod;
import static bisq.proto.grpc.NoticesGrpc.getGetNoticesMethod;
import static bisq.proto.grpc.NoticesGrpc.getSetNoticeChoicesMethod;
import static bisq.proto.grpc.NoticesGrpc.getWithdrawNoticeAnswersMethod;
import static com.google.common.base.Preconditions.checkArgument;
import static java.util.concurrent.TimeUnit.SECONDS;



import bisq.daemon.grpc.interceptor.CallRateMeteringInterceptor;
import bisq.daemon.grpc.interceptor.GrpcCallRateMeter;

@Slf4j
class GrpcNoticesService extends NoticesImplBase {
    private final CoreApi coreApi;
    private final GrpcExceptionHandler exceptionHandler;

    @Inject
    public GrpcNoticesService(CoreApi coreApi, GrpcExceptionHandler exceptionHandler) {
        this.coreApi = coreApi;
        this.exceptionHandler = exceptionHandler;
    }

    @Override
    public void getNotices(GetNoticesRequest req, StreamObserver<GetNoticesReply> responseObserver) {
        try {
            responseObserver.onNext(toReply(coreApi.getNoticeStatus()));
            responseObserver.onCompleted();
        } catch (Throwable cause) {
            exceptionHandler.handleException(log, cause, responseObserver);
        }
    }

    @Override
    public void answerNotice(AnswerNoticeRequest req, StreamObserver<AnswerNoticeReply> responseObserver) {
        try {
            // An absent value would otherwise count as a rejection
            checkArgument(req.hasAccept(), "the answer does not say whether the entries are accepted");
            coreApi.answerNotice(req.getType(), req.getId(), req.getAccept());
            responseObserver.onNext(AnswerNoticeReply.newBuilder().build());
            responseObserver.onCompleted();
        } catch (Throwable cause) {
            exceptionHandler.handleException(log, cause, responseObserver);
        }
    }

    @Override
    public void withdrawNoticeAnswers(WithdrawNoticeAnswersRequest req,
                                      StreamObserver<WithdrawNoticeAnswersReply> responseObserver) {
        try {
            coreApi.withdrawNoticeAnswers();
            responseObserver.onNext(WithdrawNoticeAnswersReply.newBuilder().build());
            responseObserver.onCompleted();
        } catch (Throwable cause) {
            exceptionHandler.handleException(log, cause, responseObserver);
        }
    }

    @Override
    public void setNoticeChoices(SetNoticeChoicesRequest req, StreamObserver<SetNoticeChoicesReply> responseObserver) {
        try {
            coreApi.setNoticeChoices(req.hasBanListAccepted() ? req.getBanListAccepted() : null,
                    req.hasHaltAccepted() ? req.getHaltAccepted() : null,
                    req.getAwayChoice());
            responseObserver.onNext(SetNoticeChoicesReply.newBuilder().build());
            responseObserver.onCompleted();
        } catch (Throwable cause) {
            exceptionHandler.handleException(log, cause, responseObserver);
        }
    }

    static GetNoticesReply toReply(NoticeStatus status) {
        GetNoticesReply.Builder builder = GetNoticesReply.newBuilder()
                .setAwayChoice(status.awayChoice().map(Enum::name).orElse(""))
                .setAwayChoiceSetByOption(status.awayChoiceSetByOption())
                .setNewTradesPaused(status.newTradesPaused());
        status.banListAccepted().ifPresent(builder::setBanListAccepted);
        status.haltAccepted().ifPresent(builder::setHaltAccepted);
        status.pendingNotices().forEach(notice -> builder.addPendingNotices(PendingNotice.newBuilder()
                .setType(notice.type().name())
                .setId(notice.id())
                .setDate(notice.date())
                .setSignerKey(notice.signer().getId())
                .addAllEntries(notice.entries().stream()
                        .map(entry -> PendingNoticeEntry.newBuilder()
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
                            put(getGetNoticesMethod().getFullMethodName(), new GrpcCallRateMeter(1, SECONDS));
                            put(getAnswerNoticeMethod().getFullMethodName(), new GrpcCallRateMeter(1, SECONDS));
                            put(getWithdrawNoticeAnswersMethod().getFullMethodName(), new GrpcCallRateMeter(1, SECONDS));
                            put(getSetNoticeChoicesMethod().getFullMethodName(), new GrpcCallRateMeter(1, SECONDS));
                        }}
                )));
    }
}
