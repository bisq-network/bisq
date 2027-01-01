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

package bisq.core.app;

import bisq.core.filter.FilterManager;
import bisq.core.filter.NodeBanService;
import bisq.core.securityadvisory.SecurityAdvisoryDecisionService;
import bisq.core.securityadvisory.SecurityAdvisoryService;
import bisq.core.offer.OpenOfferManager;
import bisq.core.offer.bsq_swap.OpenBsqSwapOfferService;
import bisq.core.support.dispute.mediation.MediationManager;
import bisq.core.trade.TradeManager;
import bisq.core.trade.txproof.xmr.XmrTxProofService;

import bisq.common.persistence.PersistenceManager;

import java.lang.reflect.Constructor;

import java.util.Arrays;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.mockito.Answers;
import org.mockito.InOrder;
import org.mockito.MockedStatic;

import org.junit.jupiter.api.Test;

import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;

class DomainInitialisationTest {
    // TradeManager, XmrTxProofService and OpenOfferManager act at once if the node has its initial P2P data,
    // which can contain security advisories or a filter
    @Test
    void theSecurityAdvisoriesAndTheFilterApplyBeforeTradesResumeAndOffersArePublished() throws Exception {
        Constructor<?> constructor = DomainInitialisation.class.getDeclaredConstructors()[0];
        Map<Class<?>, Object> services = Arrays.stream(constructor.getParameterTypes())
                .collect(Collectors.toMap(Function.identity(), type -> mock(type, Answers.RETURNS_DEEP_STUBS)));
        DomainInitialisation domainInitialisation = (DomainInitialisation) constructor.newInstance(
                Arrays.stream(constructor.getParameterTypes()).map(services::get).toArray());

        // It would let the managers of later tests write to the disk
        try (MockedStatic<PersistenceManager> persistenceManager = mockStatic(PersistenceManager.class)) {
            domainInitialisation.initDomainServices(null, null, null, null, null, null, null, null, null, null, null);
            persistenceManager.verify(PersistenceManager::onAllServicesInitialized);
        }

        SecurityAdvisoryService securityAdvisoryService = (SecurityAdvisoryService) services.get(SecurityAdvisoryService.class);
        SecurityAdvisoryDecisionService securityAdvisoryDecisionService =
                (SecurityAdvisoryDecisionService) services.get(SecurityAdvisoryDecisionService.class);
        NodeBanService nodeBanService = (NodeBanService) services.get(NodeBanService.class);
        FilterManager filterManager = (FilterManager) services.get(FilterManager.class);
        TradeManager tradeManager = (TradeManager) services.get(TradeManager.class);
        MediationManager mediationManager = (MediationManager) services.get(MediationManager.class);
        XmrTxProofService xmrTxProofService = (XmrTxProofService) services.get(XmrTxProofService.class);
        OpenOfferManager openOfferManager = (OpenOfferManager) services.get(OpenOfferManager.class);
        OpenBsqSwapOfferService openBsqSwapOfferService =
                (OpenBsqSwapOfferService) services.get(OpenBsqSwapOfferService.class);
        InOrder order = inOrder(securityAdvisoryService, securityAdvisoryDecisionService, nodeBanService, filterManager, tradeManager,
                mediationManager, xmrTxProofService, openOfferManager, openBsqSwapOfferService);
        order.verify(securityAdvisoryService).onAllServicesInitialized();
        order.verify(securityAdvisoryDecisionService).onAllServicesInitialized();
        order.verify(nodeBanService).onAllServicesInitialized();
        order.verify(filterManager).onAllServicesInitialized();
        order.verify(tradeManager).onAllServicesInitialized();
        order.verify(mediationManager).onAllServicesInitialized();
        order.verify(xmrTxProofService).onAllServicesInitialized();
        order.verify(openOfferManager).onAllServicesInitialized();
        order.verify(openBsqSwapOfferService).onAllServicesInitialized();
    }
}
