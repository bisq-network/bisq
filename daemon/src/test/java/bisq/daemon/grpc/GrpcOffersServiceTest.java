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
import bisq.core.api.exception.CannotTakeOfferException;
import bisq.core.offer.Offer;

import bisq.proto.grpc.GetBsqSwapOfferReply;
import bisq.proto.grpc.GetOfferRequest;

import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.StreamObserver;

import org.mockito.ArgumentCaptor;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class GrpcOffersServiceTest {
    // The core api has one lookup for the Bisq v1 offers and one for the BSQ swap offers, and the second one
    // refuses an offer which is no BSQ swap offer. getbsqswapoffer used the first one, so it returned a Bisq v1
    // offer with the requested ID as a BSQ swap offer.
    @Test
    void theLookupOfABsqSwapOfferDoesNotReturnABisqV1Offer() {
        CoreApi coreApi = mock(CoreApi.class);
        when(coreApi.getOffer("offerId")).thenReturn(mock(Offer.class));
        when(coreApi.getBsqSwapOffer("offerId"))
                .thenThrow(new CannotTakeOfferException("You can't take a non-BSQ offer ('%s')", "offerId"));
        @SuppressWarnings("unchecked")
        StreamObserver<GetBsqSwapOfferReply> responseObserver = mock(StreamObserver.class);
        GrpcOffersService service = new GrpcOffersService(coreApi, new GrpcExceptionHandler());

        assertThrows(StatusRuntimeException.class,
                () -> service.getBsqSwapOffer(GetOfferRequest.newBuilder().setId("offerId").build(),
                        responseObserver));

        ArgumentCaptor<Throwable> error = ArgumentCaptor.forClass(Throwable.class);
        verify(responseObserver).onError(error.capture());
        verify(responseObserver, never()).onNext(any());
        Status status = ((StatusRuntimeException) error.getValue()).getStatus();
        assertEquals(Status.Code.UNKNOWN, status.getCode());
        assertEquals("You can't take a non-BSQ offer ('offerId')", status.getDescription());
        verify(coreApi, never()).getOffer(any());
    }
}
