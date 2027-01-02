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

import bisq.common.app.Version;
import bisq.common.encoding.canonical.CanonicalSchema;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Features which have a security problem. An empty version means that no version is stopped. The flags stop a feature
 * on every version, also while there is no version yet which solves the problem.
 */
public record SoftwareSecurityAdvisory(String disableTradeBelowVersion,
                             String disableDaoBelowVersion,
                             boolean disableDao,
                             boolean disableBsqSwap,
                             boolean disableApi,
                             boolean disableAutoConf,
                             boolean disableTrading) implements SecurityAdvisoryContent {
    private static final Pattern VERSION = Pattern.compile("[0-9]{1,3}\\.[0-9]{1,3}\\.[0-9]{1,3}");

    // Its fields in schema version 1 of the security advisory
    static final CanonicalSchema<SoftwareSecurityAdvisory> SCHEMA_V1 = CanonicalSchema.<SoftwareSecurityAdvisory>newBuilder()
            .string(1, SoftwareSecurityAdvisory::disableTradeBelowVersion)
            .string(2, SoftwareSecurityAdvisory::disableDaoBelowVersion)
            .bool(3, SoftwareSecurityAdvisory::disableDao)
            .bool(4, SoftwareSecurityAdvisory::disableBsqSwap)
            .bool(5, SoftwareSecurityAdvisory::disableApi)
            .bool(6, SoftwareSecurityAdvisory::disableAutoConf)
            .bool(7, SoftwareSecurityAdvisory::disableTrading)
            .build();

    static SoftwareSecurityAdvisory fromProto(protobuf.SoftwareSecurityAdvisory proto) {
        return new SoftwareSecurityAdvisory(proto.getDisableTradeBelowVersion(),
                proto.getDisableDaoBelowVersion(),
                proto.getDisableDao(),
                proto.getDisableBsqSwap(),
                proto.getDisableApi(),
                proto.getDisableAutoConf(),
                proto.getDisableTrading());
    }

    @Override
    public SecurityAdvisoryType getType() {
        return SecurityAdvisoryType.SOFTWARE;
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
    public List<SecurityAdvisoryEntry> getEntries() {
        List<SecurityAdvisoryEntry> entries = new ArrayList<>();
        addIf(entries, disableTrading, SecurityAdvisoryEntry.Kind.TRADING);
        if (isBelow(disableTradeBelowVersion)) {
            entries.add(new SecurityAdvisoryEntry(SecurityAdvisoryEntry.Kind.TRADE_BELOW_VERSION, disableTradeBelowVersion));
        }
        if (isBelow(disableDaoBelowVersion)) {
            entries.add(new SecurityAdvisoryEntry(SecurityAdvisoryEntry.Kind.DAO_BELOW_VERSION, disableDaoBelowVersion));
        }
        addIf(entries, disableDao, SecurityAdvisoryEntry.Kind.DAO);
        addIf(entries, disableBsqSwap, SecurityAdvisoryEntry.Kind.BSQ_SWAP);
        addIf(entries, disableApi, SecurityAdvisoryEntry.Kind.API);
        addIf(entries, disableAutoConf, SecurityAdvisoryEntry.Kind.AUTO_CONF);
        return entries;
    }

    private static boolean isBelow(String version) {
        return !version.isEmpty() && Version.isNewVersion(version);
    }

    private static void addIf(List<SecurityAdvisoryEntry> entries, boolean disabled, SecurityAdvisoryEntry.Kind kind) {
        if (disabled) {
            entries.add(new SecurityAdvisoryEntry(kind, ""));
        }
    }

    @Override
    public void addToProto(protobuf.SecurityAdvisory.Builder builder) {
        builder.setSoftwareSecurityAdvisory(protobuf.SoftwareSecurityAdvisory.newBuilder()
                .setDisableTradeBelowVersion(disableTradeBelowVersion)
                .setDisableDaoBelowVersion(disableDaoBelowVersion)
                .setDisableDao(disableDao)
                .setDisableBsqSwap(disableBsqSwap)
                .setDisableApi(disableApi)
                .setDisableAutoConf(disableAutoConf)
                .setDisableTrading(disableTrading));
    }
}
