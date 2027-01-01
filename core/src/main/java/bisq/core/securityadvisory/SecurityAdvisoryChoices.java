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

package bisq.core.securityadvisory;

import java.util.Arrays;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import lombok.Getter;
import lombok.Setter;

import javax.annotation.Nullable;

/**
 * What the user has decided about security advisories. A choice which is null is not made yet.
 */
@Getter
@Setter
public class SecurityAdvisoryChoices {
    private static final String ACCEPT = "ACCEPT";
    private static final String REJECT = "REJECT";

    @Nullable
    private ArrivalChoice arrivalChoice;
    // Whether the node refuses trades with the traders, offers and payment accounts of the ban list of the release
    @Nullable
    private Boolean banListAccepted;
    @Setter(lombok.AccessLevel.NONE)
    private final Map<String, Boolean> answerByEntry = new TreeMap<>();
    // The entries with an automatic answer about which the user was informed
    @Setter(lombok.AccessLevel.NONE)
    private final Set<String> informedEntries = new TreeSet<>();

    void setAll(SecurityAdvisoryChoices choices) {
        arrivalChoice = choices.arrivalChoice;
        banListAccepted = choices.banListAccepted;
        answerByEntry.clear();
        answerByEntry.putAll(choices.answerByEntry);
        informedEntries.clear();
        informedEntries.addAll(choices.informedEntries);
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // PROTO BUFFER
    ///////////////////////////////////////////////////////////////////////////////////////////

    protobuf.SecurityAdvisoryChoices toProtoMessage() {
        protobuf.SecurityAdvisoryChoices.Builder builder = protobuf.SecurityAdvisoryChoices.newBuilder()
                .setArrivalChoice(arrivalChoice != null ? arrivalChoice.name() : "")
                .setBanListChoice(toProto(banListAccepted))
                .addAllInformedEntries(informedEntries);
        answerByEntry.forEach((entry, accepted) -> {
            if (accepted) {
                builder.addAcceptedEntries(entry);
            } else {
                builder.addRejectedEntries(entry);
            }
        });
        return builder.build();
    }

    // A value which this version does not know counts as a choice which is not made yet
    static SecurityAdvisoryChoices fromProto(protobuf.SecurityAdvisoryChoices proto) {
        SecurityAdvisoryChoices choices = new SecurityAdvisoryChoices();
        choices.arrivalChoice = Arrays.stream(ArrivalChoice.values())
                .filter(choice -> choice.name().equals(proto.getArrivalChoice()))
                .findAny()
                .orElse(null);
        choices.banListAccepted = fromProto(proto.getBanListChoice()).orElse(null);
        proto.getRejectedEntriesList().forEach(entry -> choices.answerByEntry.put(entry, false));
        // An acceptance only keeps a protection, so it wins over a rejection of the same entry
        proto.getAcceptedEntriesList().forEach(entry -> choices.answerByEntry.put(entry, true));
        choices.informedEntries.addAll(proto.getInformedEntriesList());
        return choices;
    }

    private static String toProto(@Nullable Boolean accepted) {
        return accepted == null ? "" : accepted ? ACCEPT : REJECT;
    }

    private static Optional<Boolean> fromProto(String choice) {
        return switch (choice) {
            case ACCEPT -> Optional.of(true);
            case REJECT -> Optional.of(false);
            default -> Optional.empty();
        };
    }
}
