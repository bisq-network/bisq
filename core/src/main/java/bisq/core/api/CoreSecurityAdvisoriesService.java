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

package bisq.core.api;

import bisq.core.api.exception.FailedPreconditionException;
import bisq.core.api.exception.NotFoundException;
import bisq.core.api.model.SecurityAdvisoryStatus;
import bisq.core.securityadvisory.SecurityAdvisoryDecisionService;
import bisq.core.securityadvisory.SecurityAdvisoryEntry;
import bisq.core.securityadvisory.SecurityAdvisoryService;
import bisq.core.securityadvisory.SecurityAdvisoryType;
import bisq.core.securityadvisory.PendingSecurityAdvisory;

import javax.inject.Inject;
import javax.inject.Singleton;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * Lets the operator of a node without a user interface answer security advisories and decide about the ban list, see
 * docs/specifications/application/security-advisory-decisions.md.
 */
@Singleton
class CoreSecurityAdvisoriesService {
    private final SecurityAdvisoryService securityAdvisoryService;
    private final SecurityAdvisoryDecisionService securityAdvisoryDecisionService;

    @Inject
    CoreSecurityAdvisoriesService(SecurityAdvisoryService securityAdvisoryService, SecurityAdvisoryDecisionService securityAdvisoryDecisionService) {
        this.securityAdvisoryService = securityAdvisoryService;
        this.securityAdvisoryDecisionService = securityAdvisoryDecisionService;
    }

    SecurityAdvisoryStatus getSecurityAdvisoryStatus() {
        List<PendingSecurityAdvisory> pendingSecurityAdvisories = securityAdvisoryDecisionService.getPendingSecurityAdvisories();
        return new SecurityAdvisoryStatus(pendingSecurityAdvisories.stream()
                .map(securityAdvisory -> new PendingSecurityAdvisory(securityAdvisory.type(), securityAdvisory.id(), securityAdvisory.date(), securityAdvisory.signer(),
                        withoutTraders(securityAdvisory.entries())))
                .toList(),
                pendingSecurityAdvisories.stream()
                        .flatMap(securityAdvisory -> securityAdvisoryDecisionService.getStopsWhichGoOn(securityAdvisory.entries()).stream())
                        .toList(),
                securityAdvisoryDecisionService.getBanListAccepted(),
                securityAdvisoryDecisionService.getArrivalChoice(),
                securityAdvisoryDecisionService.getPausedTrades());
    }

    // The answer concerns all entries which wait, as in the desktop application
    void answerSecurityAdvisory(String type, String id, boolean accept) {
        SecurityAdvisoryType securityAdvisoryType = toSecurityAdvisoryType(type);
        if (securityAdvisoryService.getSecurityAdvisory(securityAdvisoryType).isEmpty()) {
            throw new NotFoundException("no %s Security Advisory is available", securityAdvisoryType);
        }
        PendingSecurityAdvisory pendingSecurityAdvisory = securityAdvisoryDecisionService.getPendingSecurityAdvisories().stream()
                .filter(securityAdvisory -> securityAdvisory.type() == securityAdvisoryType)
                .findFirst()
                .orElseThrow(() -> new FailedPreconditionException("the %s Security Advisory has no pending entries",
                        securityAdvisoryType));
        if (!pendingSecurityAdvisory.id().equals(id)) {
            throw new FailedPreconditionException("the %s Security Advisory or its pending entries have changed. " +
                    "Get the latest advisories before responding", securityAdvisoryType);
        }
        if (!securityAdvisoryDecisionService.answer(pendingSecurityAdvisory, accept)) {
            throw new FailedPreconditionException("the %s Security Advisory or its pending entries have changed. " +
                    "Get the latest advisories before responding", securityAdvisoryType);
        }
    }

    void withdrawSecurityAdvisoryAnswers() {
        securityAdvisoryDecisionService.withdrawAnswers();
    }

    void setBanListChoice(boolean accept) {
        securityAdvisoryDecisionService.setBanListAccepted(accept);
    }

    // A trade security advisory names no traders and accounts to the user
    private static List<SecurityAdvisoryEntry> withoutTraders(List<SecurityAdvisoryEntry> entries) {
        return entries.stream()
                .map(entry -> entry.getType() == SecurityAdvisoryType.TRADE ? new SecurityAdvisoryEntry(entry.kind(), "") : entry)
                .toList();
    }

    private static SecurityAdvisoryType toSecurityAdvisoryType(String type) {
        try {
            return SecurityAdvisoryType.valueOf(type.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("unknown Security Advisory type '" + type + "', use one of " +
                    Arrays.toString(SecurityAdvisoryType.values()));
        }
    }
}
