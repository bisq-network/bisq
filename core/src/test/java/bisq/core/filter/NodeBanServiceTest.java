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

package bisq.core.filter;

import bisq.core.notice.NoticeEntry;
import bisq.core.provider.PriceFeedNodeAddressProvider;

import bisq.common.config.Config;

import java.nio.file.Files;
import java.nio.file.Path;

import java.io.IOException;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

public class NodeBanServiceTest {
    @TempDir
    Path tmpDir;
    private Path configFile;
    private final TestNoticePolicy noticePolicy = new TestNoticePolicy();
    private final PriceFeedNodeAddressProvider priceFeedNodeAddressProvider = mock(PriceFeedNodeAddressProvider.class);
    private NodeBanService nodeBanService;

    @BeforeEach
    void setUp() throws IOException {
        configFile = tmpDir.resolve("bisq.properties");
        Files.writeString(configFile, "bannedSeedNodes=last-start.onion:8000\notherOption=keep\n");
        Config config = mock(Config.class);
        doReturn(configFile.toFile()).when(config).getConfigFile();
        nodeBanService = new NodeBanService(config, priceFeedNodeAddressProvider, noticePolicy);
    }

    // The bans of the filter of the last start stay until the node knows whether a filter is there
    @Test
    void writesNothingBeforeTheFilterIsKnown() throws IOException {
        noticePolicy.apply(NoticeEntry.Kind.SEED_NODE, "notice-seed.onion:8000");

        assertEquals("bannedSeedNodes=last-start.onion:8000\notherOption=keep\n", Files.readString(configFile));
        verify(priceFeedNodeAddressProvider, never()).applyBannedNodes(any());
    }

    @Test
    void writesTheBansOfTheFilterTogetherWithTheAcceptedNodeNotice() throws IOException {
        noticePolicy.apply(NoticeEntry.Kind.SEED_NODE, "notice-seed.onion:8000", "seed.onion:8000");
        noticePolicy.apply(NoticeEntry.Kind.BTC_NODE, "notice-btc.onion:8333");
        noticePolicy.apply(NoticeEntry.Kind.PRICE_RELAY_NODE, "noticeprice");

        nodeBanService.setFilterBans(List.of("seed.onion:8000"), List.of(), List.of("filterprice"));

        String content = Files.readString(configFile);
        assertEquals(List.of("bannedSeedNodes=seed.onion:8000,notice-seed.onion:8000",
                        "otherOption=keep",
                        "bannedBtcNodes=notice-btc.onion:8333",
                        "bannedPriceRelayNodes=filterprice,noticeprice"),
                content.lines().toList());
        verify(priceFeedNodeAddressProvider).applyBannedNodes(List.of("filterprice", "noticeprice"));
    }

    @Test
    void aNoticeBanStaysWhenTheFilterIsRemoved() throws IOException {
        noticePolicy.apply(NoticeEntry.Kind.SEED_NODE, "seed.onion:8000");
        nodeBanService.setFilterBans(List.of("seed.onion:8000", "other.onion:8000"), List.of(), List.of());

        nodeBanService.clearFilterBans();

        assertEquals(List.of("bannedSeedNodes=seed.onion:8000", "otherOption=keep"),
                Files.readString(configFile).lines().toList());
    }

    @Test
    void aDecisionWritesTheBansAgain() throws IOException {
        nodeBanService.clearFilterBans();
        assertEquals(List.of("otherOption=keep"), Files.readString(configFile).lines().toList());

        noticePolicy.apply(NoticeEntry.Kind.BTC_NODE, "btc.onion:8333");

        assertEquals(List.of("otherOption=keep", "bannedBtcNodes=btc.onion:8333"),
                Files.readString(configFile).lines().toList());
    }

    // Applying the price relay nodes selects another node
    @Test
    void appliesThePriceRelayNodesOnlyWhenTheyChange() {
        nodeBanService.setFilterBans(List.of(), List.of(), List.of("price"));
        nodeBanService.setFilterBans(List.of("seed.onion:8000"), List.of(), List.of("price"));
        noticePolicy.apply(NoticeEntry.Kind.SEED_NODE, "notice-seed.onion:8000");

        verify(priceFeedNodeAddressProvider, times(1)).applyBannedNodes(any());

        nodeBanService.clearFilterBans();
        verify(priceFeedNodeAddressProvider).applyBannedNodes(null);
    }
}
