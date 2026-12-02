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

package bisq.core.dao.governance.blindvote;

import bisq.core.dao.governance.ConsensusCritical;

import bisq.common.encoding.canonical.Canonical;
import bisq.common.encoding.canonical.CanonicalEncoder;
import bisq.common.encoding.canonical.CanonicalSchema;
import bisq.common.encoding.canonical.TreeMapIterator;
import bisq.common.proto.network.NetworkPayload;
import bisq.common.proto.persistable.PersistablePayload;
import bisq.common.util.CollectionUtils;
import bisq.common.util.ExtraDataMapValidator;
import bisq.common.util.Utilities;

import com.google.protobuf.ByteString;

import java.util.Collections;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

import lombok.Value;
import lombok.extern.slf4j.Slf4j;

import org.jetbrains.annotations.NotNull;

import javax.annotation.Nullable;
import javax.annotation.concurrent.Immutable;

/**
 * Holds encryptedVotes, encryptedMeritList, txId of blindVote tx and stake.
 * A encryptedVotes for 1 proposal is 304 bytes
 */
@Immutable
@Slf4j
@Value
public final class BlindVote implements PersistablePayload, NetworkPayload, ConsensusCritical, Canonical {
    private final byte[] encryptedVotes; // created from voteWithProposalTxIdList
    private final String txId;
    // Stake is revealed in the BSQ tx anyway as output value so no reason to encrypt it here.
    private final long stake;
    private byte[] encryptedMeritList;
    // The P2P storage key includes this date, and before the blind-vote payload commitment activation the reveal
    // list hash does too. The blind-vote transaction does not commit to it, so the date cannot establish when the
    // payload was published.
    private final long date;
    // This hash map allows addition of data in future versions without breaking consensus
    @Nullable
    private final TreeMap<String, String> extraDataMap;

    public BlindVote(byte[] encryptedVotes,
                     String txId,
                     long stake,
                     byte[] encryptedMeritList,
                     long date) {
        this(encryptedVotes,
                txId,
                stake,
                encryptedMeritList,
                date,
                null);
    }

    public BlindVote(byte[] encryptedVotes,
                     String txId,
                     long stake,
                     byte[] encryptedMeritList,
                     long date,
                     @Nullable TreeMap<String, String> extraDataMap) {
        this.encryptedVotes = encryptedVotes;
        this.txId = txId;
        this.stake = stake;
        this.encryptedMeritList = encryptedMeritList;
        this.date = date;

        Map<String, String> validatedExtraDataMap = ExtraDataMapValidator.getValidatedExtraDataMap(extraDataMap);
        this.extraDataMap = validatedExtraDataMap == null || validatedExtraDataMap.isEmpty()
                ? null
                : new TreeMap<>(validatedExtraDataMap);
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // PROTO BUFFER
    ///////////////////////////////////////////////////////////////////////////////////////////

    // Used for sending over the network
    @Override
    public protobuf.BlindVote toProtoMessage() {
        return getBuilder().build();
    }

    @NotNull
    public protobuf.BlindVote.Builder getBuilder() {
        protobuf.BlindVote.Builder builder = protobuf.BlindVote.newBuilder();
        builder.setEncryptedVotes(ByteString.copyFrom(encryptedVotes))
                .setTxId(txId)
                .setStake(stake)
                .setEncryptedMeritList(ByteString.copyFrom(encryptedMeritList))
                .setDate(date);
        Optional.ofNullable(extraDataMap).ifPresent(builder::putAllExtraData);
        return builder;
    }

    public static BlindVote fromProto(protobuf.BlindVote proto) {
        return new BlindVote(proto.getEncryptedVotes().toByteArray(),
                proto.getTxId(),
                proto.getStake(),
                proto.getEncryptedMeritList().toByteArray(),
                proto.getDate(),
                CollectionUtils.isEmpty(proto.getExtraDataMap()) ?
                        null : new TreeMap<>(proto.getExtraDataMap()));
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // Canonical
    ///////////////////////////////////////////////////////////////////////////////////////////

    public static final CanonicalSchema<BlindVote> SCHEMA = CanonicalSchema.<BlindVote>newBuilder()
            .bytes(1, BlindVote::getEncryptedVotes)
            .string(2, BlindVote::getTxId)
            .int64(3, BlindVote::getStake)
            .bytes(4, BlindVote::getEncryptedMeritList)
            .int64(5, BlindVote::getDate)
            .mapStringToString(6,
                    BlindVote::getExtraDataMapForCanonical,
                    TreeMapIterator.naturalOrder())
            .build();

    @Override
    public byte[] encodeCanonical(CanonicalEncoder canonicalEncoder) {
        return canonicalEncoder.encode(this, SCHEMA);
    }

    private Map<String, String> getExtraDataMapForCanonical() {
        return extraDataMap == null ? Collections.emptyMap() : extraDataMap;
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // API
    ///////////////////////////////////////////////////////////////////////////////////////////

    public String toString() {
        return "BlindVotePayload{" +
                "\n     encryptedVotes=" + Utilities.bytesAsHexString(encryptedVotes) +
                ",\n     txId='" + txId + '\'' +
                ",\n     stake=" + stake +
                ",\n     encryptedMeritList=" + Utilities.bytesAsHexString(encryptedMeritList) +
                ",\n     date=" + date +
                ",\n     extraDataMap=" + extraDataMap +
                "\n}";
    }
}
