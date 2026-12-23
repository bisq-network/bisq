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

package bisq.core.notice;

import bisq.common.app.Version;
import bisq.common.encoding.canonical.CanonicalSchema;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Features which have a security problem. An empty version means that no version is stopped.
 */
public record SoftwareNotice(String disableTradeBelowVersion,
                             String disableDaoBelowVersion,
                             boolean disableDao,
                             boolean disableBsqSwap,
                             boolean disableApi,
                             boolean disableAutoConf) implements NoticeContent {
    private static final Pattern VERSION = Pattern.compile("[0-9]{1,3}\\.[0-9]{1,3}\\.[0-9]{1,3}");

    // Its fields in schema version 1 of the notice
    static final CanonicalSchema<SoftwareNotice> SCHEMA_V1 = CanonicalSchema.<SoftwareNotice>newBuilder()
            .string(1, SoftwareNotice::disableTradeBelowVersion)
            .string(2, SoftwareNotice::disableDaoBelowVersion)
            .bool(3, SoftwareNotice::disableDao)
            .bool(4, SoftwareNotice::disableBsqSwap)
            .bool(5, SoftwareNotice::disableApi)
            .bool(6, SoftwareNotice::disableAutoConf)
            .build();

    static SoftwareNotice fromProto(protobuf.SoftwareNotice proto) {
        return new SoftwareNotice(proto.getDisableTradeBelowVersion(),
                proto.getDisableDaoBelowVersion(),
                proto.getDisableDao(),
                proto.getDisableBsqSwap(),
                proto.getDisableApi(),
                proto.getDisableAutoConf());
    }

    @Override
    public NoticeType getType() {
        return NoticeType.SOFTWARE;
    }

    @Override
    public boolean isValid() {
        return isValidVersion(disableTradeBelowVersion) && isValidVersion(disableDaoBelowVersion);
    }

    private static boolean isValidVersion(String version) {
        return version.isEmpty() || VERSION.matcher(version).matches();
    }

    // A stop below a version which this version reaches does not concern the user
    @Override
    public List<NoticeEntry> getEntries() {
        List<NoticeEntry> entries = new ArrayList<>();
        if (isBelow(disableTradeBelowVersion)) {
            entries.add(new NoticeEntry(NoticeEntry.Kind.TRADE_BELOW_VERSION, disableTradeBelowVersion));
        }
        if (isBelow(disableDaoBelowVersion)) {
            entries.add(new NoticeEntry(NoticeEntry.Kind.DAO_BELOW_VERSION, disableDaoBelowVersion));
        }
        addIf(entries, disableDao, NoticeEntry.Kind.DAO);
        addIf(entries, disableBsqSwap, NoticeEntry.Kind.BSQ_SWAP);
        addIf(entries, disableApi, NoticeEntry.Kind.API);
        addIf(entries, disableAutoConf, NoticeEntry.Kind.AUTO_CONF);
        return entries;
    }

    private static boolean isBelow(String version) {
        return !version.isEmpty() && Version.isNewVersion(version);
    }

    private static void addIf(List<NoticeEntry> entries, boolean disabled, NoticeEntry.Kind kind) {
        if (disabled) {
            entries.add(new NoticeEntry(kind, ""));
        }
    }

    @Override
    public void addToProto(protobuf.Notice.Builder builder) {
        builder.setSoftwareNotice(protobuf.SoftwareNotice.newBuilder()
                .setDisableTradeBelowVersion(disableTradeBelowVersion)
                .setDisableDaoBelowVersion(disableDaoBelowVersion)
                .setDisableDao(disableDao)
                .setDisableBsqSwap(disableBsqSwap)
                .setDisableApi(disableApi)
                .setDisableAutoConf(disableAutoConf));
    }
}
