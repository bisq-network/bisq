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

package bisq.cli.request;

import bisq.proto.grpc.AnswerNoticeRequest;
import bisq.proto.grpc.GetNoticesReply;
import bisq.proto.grpc.GetNoticesRequest;
import bisq.proto.grpc.SetBanListChoiceRequest;
import bisq.proto.grpc.WithdrawNoticeAnswersRequest;



import bisq.cli.GrpcStubs;

public class NoticesServiceRequest {

    private final GrpcStubs grpcStubs;

    public NoticesServiceRequest(GrpcStubs grpcStubs) {
        this.grpcStubs = grpcStubs;
    }

    public GetNoticesReply getNotices() {
        return grpcStubs.noticesService.getNotices(GetNoticesRequest.newBuilder().build());
    }

    public void answerNotice(String type, String id, boolean accept) {
        var request = AnswerNoticeRequest.newBuilder()
                .setType(type)
                .setId(id)
                .setAccept(accept)
                .build();
        //noinspection ResultOfMethodCallIgnored
        grpcStubs.noticesService.answerNotice(request);
    }

    public void withdrawNoticeAnswers() {
        //noinspection ResultOfMethodCallIgnored
        grpcStubs.noticesService.withdrawNoticeAnswers(WithdrawNoticeAnswersRequest.newBuilder().build());
    }

    public void setBanListChoice(boolean accept) {
        //noinspection ResultOfMethodCallIgnored
        grpcStubs.noticesService.setBanListChoice(SetBanListChoiceRequest.newBuilder().setAccept(accept).build());
    }
}
