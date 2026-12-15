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

package bisq.core.dao.burningman;

import bisq.core.util.NetworkProperties;

import javax.inject.Inject;
import javax.inject.Singleton;

import com.google.common.annotations.VisibleForTesting;

import java.util.List;
import java.util.stream.Stream;

import lombok.Getter;

/**
 * Who receives trade fees in BTC besides the Burning Men. The list is part of the release.
 */
@Getter
@Singleton
public class BtcFeeReceiverList {
    // Entries of the form address#fraction
    private final List<String> receivers;
    // Plain addresses. Receive no fees anymore, but the fee tx of an open offer may have paid them
    private final List<String> formerReceivers;

    @Inject
    public BtcFeeReceiverList() {
        this(new NetworkProperties("btcfeereceivers"));
    }

    private BtcFeeReceiverList(NetworkProperties properties) {
        this(properties.getList("receivers"), properties.getList("formerReceivers"));
    }

    @VisibleForTesting
    public BtcFeeReceiverList(List<String> receivers, List<String> formerReceivers) {
        this.receivers = List.copyOf(receivers);
        this.formerReceivers = List.copyOf(formerReceivers);
        this.formerReceivers.forEach(BtcFeeReceiverService::validateAddress);
    }

    public List<String> getKnownAddresses() {
        return Stream.concat(
                        BtcFeeReceiverService.getReceiverAddresses(receivers).stream(),
                        formerReceivers.stream())
                .toList();
    }
}
