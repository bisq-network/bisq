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

import bisq.proto.grpc.AnswerSecurityAdvisoryRequest;
import bisq.proto.grpc.GetSecurityAdvisoriesReply;
import bisq.proto.grpc.GetSecurityAdvisoriesRequest;
import bisq.proto.grpc.SetBanListChoiceRequest;
import bisq.proto.grpc.WithdrawSecurityAdvisoryAnswersRequest;



import bisq.cli.GrpcStubs;

public class SecurityAdvisoriesServiceRequest {

    private final GrpcStubs grpcStubs;

    public SecurityAdvisoriesServiceRequest(GrpcStubs grpcStubs) {
        this.grpcStubs = grpcStubs;
    }

    public GetSecurityAdvisoriesReply getSecurityAdvisories() {
        return grpcStubs.securityAdvisoriesService.getSecurityAdvisories(GetSecurityAdvisoriesRequest.newBuilder().build());
    }

    public void answerSecurityAdvisory(String type, String id, boolean accept) {
        var request = AnswerSecurityAdvisoryRequest.newBuilder()
                .setType(type)
                .setId(id)
                .setAccept(accept)
                .build();
        //noinspection ResultOfMethodCallIgnored
        grpcStubs.securityAdvisoriesService.answerSecurityAdvisory(request);
    }

    public void withdrawSecurityAdvisoryAnswers() {
        //noinspection ResultOfMethodCallIgnored
        grpcStubs.securityAdvisoriesService.withdrawSecurityAdvisoryAnswers(WithdrawSecurityAdvisoryAnswersRequest.newBuilder().build());
    }

    public void setBanListChoice(boolean accept) {
        //noinspection ResultOfMethodCallIgnored
        grpcStubs.securityAdvisoriesService.setBanListChoice(SetBanListChoiceRequest.newBuilder().setAccept(accept).build());
    }
}
