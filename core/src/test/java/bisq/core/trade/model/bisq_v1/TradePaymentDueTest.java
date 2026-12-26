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

package bisq.core.trade.model.bisq_v1;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TradePaymentDueTest {
    @Test
    void thePaymentIsDueOnceTheAccountOfTheSellerIsScreened() {
        Trade trade = TradeHoldPeriodTest.newTrade();
        trade.setState(Trade.State.DEPOSIT_CONFIRMED_IN_BLOCK_CHAIN);
        List<Boolean> changes = new ArrayList<>();
        trade.sellerPaymentAccountScreenedProperty().addListener((observable, oldValue, newValue) -> changes.add(newValue));
        assertFalse(trade.isPaymentDue());

        trade.setSellerPaymentAccountScreened(true);

        assertTrue(trade.isPaymentDue());
        assertEquals(List.of(true), changes);
    }
}
