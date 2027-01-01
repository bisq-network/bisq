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

import bisq.common.proto.persistable.PersistableEnvelope;

import com.google.protobuf.Message;

import java.util.ArrayList;
import java.util.List;

import lombok.Getter;
import lombok.extern.slf4j.Slf4j;

/**
 * The newest valid security advisory of each type and what the user has decided about security advisories. A security advisory stays until a newer one
 * replaces it, also if it has left the P2P network.
 */
@Slf4j
public class SecurityAdvisoryStore implements PersistableEnvelope {
    @Getter
    private final List<SignedSecurityAdvisory> signedSecurityAdvisories = new ArrayList<>();
    @Getter
    private final SecurityAdvisoryChoices choices = new SecurityAdvisoryChoices();

    void setAll(List<SignedSecurityAdvisory> signedSecurityAdvisories) {
        this.signedSecurityAdvisories.clear();
        this.signedSecurityAdvisories.addAll(signedSecurityAdvisories);
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // PROTO BUFFER
    ///////////////////////////////////////////////////////////////////////////////////////////

    @Override
    public Message toProtoMessage() {
        return protobuf.PersistableEnvelope.newBuilder()
                .setSecurityAdvisoryStore(protobuf.SecurityAdvisoryStore.newBuilder()
                        .addAllSignedSecurityAdvisories(signedSecurityAdvisories.stream().map(SignedSecurityAdvisory::toProtoMessage).toList())
                        .setChoices(choices.toProtoMessage()))
                .build();
    }

    public static SecurityAdvisoryStore fromProto(protobuf.SecurityAdvisoryStore proto) {
        SecurityAdvisoryStore securityAdvisoryStore = new SecurityAdvisoryStore();
        List<SignedSecurityAdvisory> validSecurityAdvisories = new ArrayList<>();
        for (protobuf.SignedSecurityAdvisory signedSecurityAdvisoryProto : proto.getSignedSecurityAdvisoriesList()) {
            try {
                validSecurityAdvisories.add(SignedSecurityAdvisory.fromProto(signedSecurityAdvisoryProto));
            } catch (IllegalArgumentException e) {
                log.warn("Discarding an unreadable Security Advisory: {}", e.getMessage());
            }
        }
        securityAdvisoryStore.setAll(validSecurityAdvisories);
        securityAdvisoryStore.choices.setAll(SecurityAdvisoryChoices.fromProto(proto.getChoices()));
        return securityAdvisoryStore;
    }
}
