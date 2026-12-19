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
